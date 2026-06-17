package app.webview.security

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage

class UserDataManager(private val context: Context) {

    fun clearAllWebViewData() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies(null)
        cookieManager.flush()
        WebStorage.getInstance().deleteAllData()
        context.deleteDatabase("webview.db")
        context.deleteDatabase("webviewCache.db")
        context.cacheDir.deleteRecursively()
    }

    fun clearWebViewDataForOrigin(origin: String) {
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeCookie(origin, null)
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
