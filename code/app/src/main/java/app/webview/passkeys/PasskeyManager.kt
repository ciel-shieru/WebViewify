package app.webview.passkeys

import android.util.Log
import android.webkit.WebView
import androidx.annotation.VisibleForTesting
import androidx.webkit.WebSettingsCompat as XWebSettingsCompat
import androidx.webkit.WebViewFeature
import app.webview.config.getFromAppConfigBoolean
import app.webview.config.getFromAppConfigStringNullable

open class PasskeyManager(private val webView: WebView) {

    companion object {
        private const val TAG = "PasskeyManager"
    }

    suspend fun initialize(): Result<Unit> {
        return try {
            if (!isConfigured()) {
                Log.d(TAG, "Passkeys not enabled in config, skipping initialization")
                return Result.success(Unit)
            }

            if (!isSupported()) {
                Log.w(TAG, "Web authentication not supported on this WebView build")
                return Result.failure(SupportException("WEB_AUTHENTICATION feature not supported"))
            }

            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
                XWebSettingsCompat.setWebAuthenticationSupport(
                    webView.settings,
                    XWebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP
                )
            }
            Log.d(TAG, "Web authentication support enabled for app")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to initialize passkey support", e)
            Result.failure(e)
        }
    }

    fun isSupported(): Boolean {
        return WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)
    }

    fun setupWebView(webView: WebView) {
        if (!isConfigured()) return
        if (!isSupported()) {
            Log.w(TAG, "Web authentication not supported; website will fall back to normal auth")
            return
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
            XWebSettingsCompat.setWebAuthenticationSupport(
                webView.settings,
                XWebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP
            )
        }
    }

    @VisibleForTesting
    open internal fun isConfigured(): Boolean {
        return getFromAppConfigBoolean("PASSKEYS_ENABLED", false) &&
                getFromAppConfigStringNullable("PASSKEYS_RELYING_PARTY_ID") != null
    }

    class SupportException(message: String) : Exception(message)
}
