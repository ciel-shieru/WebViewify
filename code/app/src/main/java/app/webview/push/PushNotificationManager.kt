package app.webview.push

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import app.webview.config.PushNotificationsConfig
import java.net.URL

class PushNotificationManager(
    private val context: Context,
    private val webView: WebView,
    private val config: PushNotificationsConfig
) {

    companion object {
        private const val TAG = "PushNotificationManager"
        private const val NOTIFICATION_PERMISSION_REQUEST_CODE = 1001

        const val PERMISSION_POST_NOTIFICATIONS = Manifest.permission.POST_NOTIFICATIONS
    }

    suspend fun initialize(): Result<Unit> {
        return try {
            if (!config.enabled) {
                Log.d(TAG, "Push notifications disabled in config, skipping initialization")
                return Result.success(Unit)
            }

            val capabilities = probeWebPushCapabilities()
            if (config.provider != "none" && !isNativePushConfigured()) {
                Log.w(TAG, "Native push provider configured but not fully set up")
            }

            if (!isWebPushSupported()) {
                Log.w(TAG, "Web Push capabilities not fully supported on this WebView")
            }

            Result.success(Unit)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to initialize push notifications", e)
            Result.failure(e)
        }
    }

    fun isWebPushSupported(): Boolean {
        if (!config.enabled) return false
        val capabilities = probeWebPushCapabilities()
        return capabilities.isFullySupported
    }

    fun probeWebPushCapabilities(): WebPushCapabilities {
        val script = """
            (function() {
              var r = {};
              r.isSecureContext = typeof window.isSecureContext === 'boolean' ? window.isSecureContext : false;
              r.hasServiceWorker = 'serviceWorker' in navigator;
              r.hasNotifications = 'Notification' in window;
              try { r.hasShowNotification = typeof ServiceWorkerRegistration.prototype.showNotification === 'function'; } catch(e) { r.hasShowNotification = false; }
              try { r.hasPushManager = typeof ServiceWorkerRegistration.prototype.pushManager === 'object'; } catch(e) { r.hasPushManager = false; }
              try { r.canSubscribe = typeof PushManager.prototype.subscribe === 'function'; } catch(e) { r.canSubscribe = false; }
              return JSON.stringify(r);
            })()
        """.trimIndent()

        return try {
            webView.evaluateJavascript(script) { result ->
                parseCapabilities(result)
            }
            WebPushCapabilities(
                isSecureContext = false,
                hasServiceWorker = false,
                hasNotifications = false,
                hasPushManager = false,
                isFullySupported = false
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to probe Web Push capabilities", e)
            WebPushCapabilities(
                isSecureContext = false,
                hasServiceWorker = false,
                hasNotifications = false,
                hasPushManager = false,
                isFullySupported = false
            )
        }
    }

    private fun parseCapabilities(result: String): WebPushCapabilities {
        return try {
            val trimmed = result.trim().trim('"')
            val secure = trimmed.contains("\"isSecureContext\":true")
            val sw = trimmed.contains("\"hasServiceWorker\":true")
            val notif = trimmed.contains("\"hasNotifications\":true")
            val pushMgr = trimmed.contains("\"hasPushManager\":true")

            WebPushCapabilities(
                isSecureContext = secure,
                hasServiceWorker = sw,
                hasNotifications = notif,
                hasPushManager = pushMgr,
                isFullySupported = secure && sw && notif && pushMgr
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse Web Push capabilities result", e)
            WebPushCapabilities(
                isSecureContext = false,
                hasServiceWorker = false,
                hasNotifications = false,
                hasPushManager = false,
                isFullySupported = false
            )
        }
    }

    fun isNativePushConfigured(): Boolean {
        if (!config.enabled) return false
        if (config.provider == "none") return false
        if (config.registrationEndpoint == null) {
            Log.d(TAG, "Native push requires a registration endpoint")
            return false
        }
        return config.provider in listOf("fcm", "unifiedpush")
    }

    fun registerNotificationPermissionRequest(
        origin: String,
        callback: (Boolean) -> Unit
    ) {
        if (!config.enabled) {
            callback(false)
            return
        }

        if (!isAllowedPushOrigin(origin)) {
            Log.w(TAG, "Push notification permission denied for origin: $origin")
            callback(false)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    context,
                    PERMISSION_POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                callback(true)
                return
            }

            val activity = findActivity(context) ?: run {
                Log.w(TAG, "No activity available for permission request")
                callback(false)
                return
            }

            ActivityCompat.requestPermissions(
                activity,
                arrayOf(PERMISSION_POST_NOTIFICATIONS),
                NOTIFICATION_PERMISSION_REQUEST_CODE
            )

            registerPermissionCallback(origin, callback)
        } else {
            callback(true)
        }
    }

    fun isAllowedPushOrigin(origin: String): Boolean {
        if (config.allowedOrigins.isEmpty()) return false

        return try {
            val url = URL("https://$origin")
            val host = url.host.lowercase()

            config.allowedOrigins.any { allowedOrigin ->
                val allowedUrl = URL(allowedOrigin)
                allowedUrl.host?.lowercase() == host
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error validating push origin: $origin", e)
            false
        }
    }

    fun onPermissionResult(
        requestCode: Int,
        grantResults: IntArray,
        origin: String
    ): Boolean {
        if (requestCode != NOTIFICATION_PERMISSION_REQUEST_CODE) return false

        val granted = grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED

        val callback = getAndRemovePermissionCallback(origin)
        callback?.invoke(granted)

        return granted
    }

    private fun findActivity(context: Context): Activity? {
        return if (context is Activity) {
            context
        } else {
            null
        }
    }

    private val permissionCallbacks = mutableMapOf<String, (Boolean) -> Unit>()

    private fun registerPermissionCallback(origin: String, callback: (Boolean) -> Unit) {
        permissionCallbacks[origin] = callback
    }

    private fun getAndRemovePermissionCallback(origin: String): ((Boolean) -> Unit)? {
        return permissionCallbacks.remove(origin)
    }
}

data class WebPushCapabilities(
    val isSecureContext: Boolean,
    val hasServiceWorker: Boolean,
    val hasNotifications: Boolean,
    val hasPushManager: Boolean,
    val isFullySupported: Boolean
)
