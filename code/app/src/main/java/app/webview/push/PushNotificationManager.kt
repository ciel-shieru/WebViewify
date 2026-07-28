package app.webview.push

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.webkit.WebView
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import app.webview.config.getFromAppConfigBoolean
import app.webview.config.getFromAppConfigList
import app.webview.config.getFromAppConfigString
import app.webview.config.getFromAppConfigStringNullable
import java.util.concurrent.ConcurrentHashMap

open class PushNotificationManager(
    private val context: Context,
    private val webView: WebView,
    private val permissionLauncher: ActivityResultLauncher<String>? = null
) {

    companion object {
        private const val TAG = "PushNotificationManager"
        private const val REQUEST_CODE_NOTIFICATIONS = 1001
    }

    private val isEnabled: Boolean
        get() = getFromAppConfigBoolean("PUSH_NOTIFICATIONS_ENABLED", false)

    suspend fun initialize(): Result<Unit> {
        return try {
            if (!isEnabled) return Result.success(Unit)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun isWebPushSupported(): Boolean = false

    fun probeWebPushCapabilities(): WebPushCapabilities {
        if (!isEnabled) {
            return WebPushCapabilities(false, false, false, false, false)
        }

        val script = """
            (function() {
              var r = {};
              r.sec = typeof window.isSecureContext === 'boolean' ? window.isSecureContext : false;
              r.sw = 'serviceWorker' in navigator;
              r.notif = 'Notification' in window;
              try { r.showNotif = typeof ServiceWorkerRegistration.prototype.showNotification === 'function'; } catch(e) { r.showNotif = false; }
              try { r.pm = typeof ServiceWorkerRegistration.prototype.pushManager === 'object'; } catch(e) { r.pm = false; }
              try { r.sub = typeof PushManager.prototype.subscribe === 'function'; } catch(e) { r.sub = false; }
              return '[' + r.sec + ',' + r.sw + ',' + r.notif + ',' + r.showNotif + ',' + r.pm + ',' + r.sub + ']';
            })()
        """.trimIndent()

        try {
            webView.evaluateJavascript(script) { result ->
                val trimmed = result.replace("^[\"\\s]+|[\"\\s]+$".toRegex(), "")
                val parts = trimmed.split(",").map { it.trim() }.toMutableList()
                while (parts.size < 6) parts.add("false")

                synchronized(this) {
                    webPushCapabilities = WebPushCapabilities(
                        isSecureContext = parts[0] == "true",
                        hasServiceWorker = parts[1] == "true",
                        hasNotifications = parts[2] == "true",
                        hasPushManager = parts[4] == "true",
                        isFullySupported = parts[0] == "true" && parts[1] == "true" &&
                                parts[2] == "true" && parts[4] == "true"
                    )
                }
            }
        } catch (e: Exception) {
        }

        return webPushCapabilities
    }

    @get:Synchronized
    private var webPushCapabilities: WebPushCapabilities = WebPushCapabilities(
        isSecureContext = false,
        hasServiceWorker = false,
        hasNotifications = false,
        hasPushManager = false,
        isFullySupported = false
    )

    fun isNativePushConfigured(): Boolean {
        val provider = getFromAppConfigString("PUSH_NOTIFICATIONS_NATIVE_PROVIDER", "none")
        val endpoint = getFromAppConfigStringNullable("PUSH_NOTIFICATIONS_REGISTRATION_ENDPOINT")
        return isEnabled && provider != "none" && endpoint != null
    }

    /**
     * F-17 per ADR-0017: requests the POST_NOTIFICATIONS runtime permission via
     * the injected ActivityResultLauncher and stores the callback so the result
     * can be routed back to the caller.
     *
     * Pre-ADR-0017, the callback was stored as `null` and `?.invoke(granted)`
     * was a no-op, so the grant path was dead. The map is now a
     * ConcurrentHashMap (also closes F-25).
     */
    fun requestNotificationPermission(origin: String, onResult: (Boolean) -> Unit): Boolean {
        if (!isEnabled) { onResult(false); return false }
        if (!isAllowedPushOrigin(origin)) { onResult(false); return false }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            onResult(true)
            return true
        }

        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            onResult(true)
            return true
        }

        // Store the actual callback (F-17 fix), not `null`.
        permissionCallbacks[origin] = onResult
        val launcher = permissionLauncher
        if (launcher == null) {
            Log.w(TAG, "No permission launcher available; cannot request POST_NOTIFICATIONS")
            onResult(false)
            return false
        }
        return try {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to launch permission request", e)
            permissionCallbacks.remove(origin)
            onResult(false)
            false
        }
    }

    /**
     * F-17 per ADR-0017: invoked by MainActivity's permission launcher callback
     * with the actual grant result. The callback stored at request time is
     * invoked and removed from the map.
     */
    fun onRequestPermissionsResult(origin: String, granted: Boolean) {
        permissionCallbacks.remove(origin)?.invoke(granted)
    }

    fun isAllowedPushOrigin(origin: String): Boolean {
        val origins = getFromAppConfigList("PUSH_NOTIFICATIONS_ALLOWED_ORIGINS")
        if (origins.isNullOrEmpty()) return false

        return try {
            val uri = "https://$origin".toUri()
            val host = uri.host?.lowercase()
            origins.any { allowed ->
                val aUri = allowed.toUri()
                aUri.host?.lowercase() == host
            }
        } catch (e: Exception) {
            false
        }
    }

    // ConcurrentHashMap (F-25) + non-nullable value type (F-17).
    private val permissionCallbacks = ConcurrentHashMap<String, (Boolean) -> Unit>()
}

data class WebPushCapabilities(
    val isSecureContext: Boolean,
    val hasServiceWorker: Boolean,
    val hasNotifications: Boolean,
    val hasPushManager: Boolean,
    val isFullySupported: Boolean
)