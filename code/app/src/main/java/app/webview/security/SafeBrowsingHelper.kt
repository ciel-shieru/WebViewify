package app.webview.security

import android.util.Log
import android.webkit.WebView
import android.webkit.WebViewClient

class SafeBrowsingHelper {

    companion object {
        private const val TAG = "SafeBrowsingHelper"
    }

    private var isEnabled: Boolean = false
    private var webView: WebView? = null

    fun enable(webView: WebView) {
        try {
            if (android.webkit.WebViewFeature.isSupported(
                    android.webkit.WebViewFeature.SAFE_BROWSING_ENABLED
                )
            ) {
                webView = webView
                isEnabled = true
                Log.d(TAG, "Safe Browsing enabled")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to enable Safe Browsing", e)
        }
    }

    fun disable(webView: WebView) {
        isEnabled = false
        webView = null
    }

    fun handleSafeBrowsingHit(
        webView: WebView,
        detail: android.webkit.SafeBrowsingHitDetails
    ) {
        Log.e(TAG, "Safe Browsing hit: ${detail.threatType}")
        webView.goBack()
    }

    fun isSafeBrowsingHitSupported(): Boolean {
        return android.webkit.WebViewFeature.isSupported(
            android.webkit.WebViewFeature.SAFE_BROWSING_HIT
        )
    }
}
