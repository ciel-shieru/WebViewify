package app.webview.security

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView

open class UserDataManager(private val context: Context) {

    fun clearAllWebViewData() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies(null)
        cookieManager.flush()
        WebStorage.getInstance().deleteAllData()
        context.deleteDatabase("webview.db")
        context.deleteDatabase("webviewCache.db")
        context.cacheDir.deleteRecursively()
    }

    /**
     * F-09 per ADR-0016: clear all WebView data for the live WebView. Extends
     * [clearAllWebViewData] with WebView-specific operations that require the
     * instance reference (cache flush, history clear). Mirrors the documented
     * ADR-0001 invariant "Provide an explicit user action to clear this app's
     * website data."
     */
    fun clearAllWebViewData(webView: WebView) {
        clearAllWebViewData()
        webView.clearCache(true)
        webView.clearHistory()
    }

    fun clearWebViewDataForOrigin(origin: String) {
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies(null)
        cookieManager.flush()
        WebStorage.getInstance().deleteOrigin(origin)
    }

    fun getWebViewDataPath(): String {
        return context.filesDir.parent.orEmpty()
    }

    fun isDataIsolated(): Boolean {
        return StorageIsolation.verifyIsolation(context)
    }
}
