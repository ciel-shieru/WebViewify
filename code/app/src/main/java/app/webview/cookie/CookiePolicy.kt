package app.webview.cookie

import android.webkit.CookieManager
import android.webkit.WebView
import app.webview.config.getFromAppConfigBoolean

class CookiePolicy(private val webView: WebView) {

    fun applyDefaults() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        // F-11 per ADR-0017: honour the documented config flag instead of
        // hardcoding third-party cookies off. Default is `false` (preserves
        // current posture for all 10 shipping configs). When `true`, the
        // generator requires an explicit `allowThirdPartyCookiesJustification`
        // string in the config (enforced by ConfigValidator).
        val allowThirdParty = getFromAppConfigBoolean("WEBVIEW_ALLOW_THIRD_PARTY_COOKIES", false)
        cookieManager.setAcceptThirdPartyCookies(webView, allowThirdParty)
        cookieManager.flush()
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
        cookieManager.removeAllCookies(null)
        cookieManager.flush()
        android.webkit.WebStorage.getInstance().deleteOrigin(origin)
    }

    fun isThirdPartyCookieAllowed(): Boolean {
        return CookieManager.getInstance().acceptThirdPartyCookies(webView)
    }
}
