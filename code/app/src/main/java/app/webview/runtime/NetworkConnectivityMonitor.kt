package app.webview.runtime

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper

/**
 * F-22 per ADR-0018: encapsulates the `ConnectivityManager.NetworkCallback`
 * wiring so the offline-state machine is testable in isolation (the
 * `MainActivity` glue that hooks Compose state to the callback is too
 * heavyweight for a pure JVM test, but the callback behaviour — when
 * does `isOnline` flip? — is the part that matters for the audit).
 *
 * Usage from `MainActivity`:
 * ```
 * private val connectivityMonitor = NetworkConnectivityMonitor(
 *     connectivityManager = getSystemService(ConnectivityManager::class.java),
 *     onConnectivityRestored = { loadStartUrl() },
 * )
 * ```
 *
 * Initial `isOnline` value is read synchronously from
 * `connectivityManager.activeNetwork != null` so the offline screen
 * renders correctly on cold launch when the device is already
 * disconnected (GrapheneOS Network toggle off, airplane mode on, etc.).
 *
 * The callback fires on the binder thread; the `Handler` is supplied
 * so the test can inject a synchronous executor and avoid `Looper`
 * dependencies in pure JVM unit tests.
 */
class NetworkConnectivityMonitor(
    private val connectivityManager: ConnectivityManager?,
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
    private val onConnectivityRestored: () -> Unit = {},
    private val onConnectivityChanged: (Boolean) -> Unit = {},
) {

    @Volatile
    var isOnline: Boolean = true
        private set

    private var callback: ConnectivityManager.NetworkCallback? = null

    fun start() {
        val cm = connectivityManager ?: return
        var currentDefault = cm.activeNetwork
        isOnline = currentDefault != null
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                mainHandler.post {
                    currentDefault = network
                    isOnline = true
                    onConnectivityChanged(true)
                    onConnectivityRestored()
                }
            }
            override fun onLost(network: Network) {
                mainHandler.post {
                    if (currentDefault == network) {
                        currentDefault = null
                        isOnline = false
                        onConnectivityChanged(false)
                    }
                }
            }
            override fun onUnavailable() {
                mainHandler.post {
                    if (currentDefault == null) {
                        isOnline = false
                        onConnectivityChanged(false)
                    }
                }
            }
        }
        callback = cb
        cm.registerDefaultNetworkCallback(cb)
    }

    fun stop() {
        val cb = callback ?: return
        connectivityManager?.unregisterNetworkCallback(cb)
        callback = null
    }

    /**
     * F-22 per ADR-0018: force the offline state. Called from
     * `MainActivity.onNetworkErrorDetected` when the WebView receives
     * a `WebResourceError` with a network-unavailable code. Idempotent:
     * subsequent calls are no-ops.
     */
    fun forceOffline() {
        isOnline = false
    }
}
