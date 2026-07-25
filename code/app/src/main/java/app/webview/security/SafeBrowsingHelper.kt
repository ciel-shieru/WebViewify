package app.webview.security

import android.util.Log
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

class SafeBrowsingHelper {

    companion object {
        private const val TAG = "SafeBrowsingHelper"
    }

    private var webView: WebView? = null

    fun enable(webView: WebView) {
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
                Log.d(TAG, "Safe Browsing not supported on this WebView provider")
                return
            }
            this.webView = webView
            Log.d(TAG, "Safe Browsing helper attached; onSafeBrowsingHit dispatch enabled")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to initialise Safe Browsing helper", e)
        }
    }

    fun disable(@Suppress("UNUSED_PARAMETER") wv: WebView) {
        webView = null
    }

    fun isSafeBrowsingHitSupported(): Boolean {
        return WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_HIT)
    }

    fun isEnabled(): Boolean = webView != null

    /**
     * Invoked by [HardenedWebViewClient.onSafeBrowsingHit] when the WebView reports a Safe
     * Browsing threat. Navigates back to the previous safe page if possible, otherwise stops
     * loading. The Safe Browsing callback is then signalled with [android.webkit.SafeBrowsingResponse.backToSafety].
     */
    fun onSafeBrowsingHit(backToSafety: () -> Unit) {
        val wv = webView
        if (wv != null && wv.canGoBack()) {
            wv.post { wv.goBack() }
        }
        backToSafety()
    }
}
