package app.webview.cookie

import android.webkit.CookieManager
import android.webkit.WebView

class CookiePolicy(private val webView: WebView) {

    fun applyDefaults() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, false)
    }

    fun clearAllData() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies(null)
        cookieManager.flush()
        android.webkit.WebStorage.getInstance().deleteAllData()
        webView.clearCache(true)
        webView.clearFormData()
        webView.clearHistory()
    }

    fun clearForOrigin(origin: String) {
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeCookie(origin, null)
        cookieManager.flush()
        android.webkit.WebStorage.getInstance().deleteOrigin(origin)
    }

    fun isThirdPartyCookieAllowed(): Boolean {
        return CookieManager.getInstance().acceptThirdPartyCookies(webView)
    }
}
