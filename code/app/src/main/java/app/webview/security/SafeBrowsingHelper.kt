package app.webview.security

import android.util.Log
import android.webkit.WebView

class SafeBrowsingHelper {

    companion object {
        private const val TAG = "SafeBrowsingHelper"
        private const val FEATURE_SAFE_BROWSING = "SafeBrowsing"
    }

    private var isEnabled: Boolean = false
    private var webView: WebView? = null

    fun enable(webView: WebView) {
        try {
            if (isFeatureSupported(FEATURE_SAFE_BROWSING)) {
                this.webView = webView
                isEnabled = true
                Log.d(TAG, "Safe Browsing enabled")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to enable Safe Browsing", e)
        }
    }

    fun disable(wv: WebView) {
        isEnabled = false
        webView = null
    }

    fun isSafeBrowsingHitSupported(): Boolean {
        return isFeatureSupported("SafeBrowsingHit")
    }

    @android.annotation.SuppressLint("PrivateApi")
    private fun isFeatureSupported(feature: String): Boolean {
        return try {
            javaClass.classLoader?.let { cl ->
                cl.loadClass("android.webkit.WebViewFeature")
                    .getDeclaredMethod("isSupported", String::class.java)
                    .invoke(null, feature) as Boolean
            } ?: false
        } catch (e: Exception) {
            false
        }
    }
}
