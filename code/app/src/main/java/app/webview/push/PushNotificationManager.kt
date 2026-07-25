package app.webview.push

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import app.webview.config.getFromAppConfigBoolean
import app.webview.config.getFromAppConfigList
import app.webview.config.getFromAppConfigString
import app.webview.config.getFromAppConfigStringNullable

class PushNotificationManager(
    private val context: Context,
    private val webView: WebView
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

    fun registerNotificationPermissionRequest(
        origin: String,
        callback: (Boolean) -> Unit
    ) {
        if (!isEnabled) { callback(false); return }
        if (!isAllowedPushOrigin(origin)) { callback(false); return }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            ) { callback(true); return }
        }

        callback(requestNotificationPermission(origin))
    }

    private fun requestNotificationPermission(origin: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        permissionCallbacks[origin] = null
        return false
    }

    fun onRequestPermissionsResult(origin: String, granted: Boolean): ((Boolean) -> Unit)? {
        permissionCallbacks.remove(origin)?.invoke(granted)
        return null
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

    private val permissionCallbacks = mutableMapOf<String, ((Boolean) -> Unit)?>()
}

data class WebPushCapabilities(
    val isSecureContext: Boolean,
    val hasServiceWorker: Boolean,
    val hasNotifications: Boolean,
    val hasPushManager: Boolean,
    val isFullySupported: Boolean
)