package app.webview.security

import android.content.Context
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature

open class UserDataManager(context: Context) {
    private val context = context.applicationContext

    /** False also covers failures and the incomplete legacy provider fallback. */
    fun clearAllWebViewData(onComplete: (Boolean) -> Unit = {}) {
        var finished = false
        fun finish(complete: Boolean) {
            if (finished) return
            finished = true
            onComplete(complete)
        }
        try {
            val cookies = CookieManager.getInstance()
            cookies.removeAllCookies {
                try {
                    cookies.flush()
                    val storage = WebStorage.getInstance()
                    val complete = WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)
                    val done = {
                        try {
                            GeolocationPermissions.getInstance().clearAll()
                            WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword()
                            @Suppress("DEPRECATION")
                            WebViewDatabase.getInstance(context).clearFormData()
                            finish(complete)
                        } catch (_: Exception) { finish(false) }
                    }
                    if (complete) WebStorageCompat.deleteBrowsingData(storage, done)
                    else { storage.deleteAllData(); done() }
                } catch (_: Exception) { finish(false) }
            }
        } catch (_: Exception) { finish(false) }
    }

    fun clearAllWebViewData(webView: WebView, onComplete: (Boolean) -> Unit = {}) {
        webView.stopLoading()
        webView.clearCache(true)
        webView.clearHistory()
        webView.clearFormData()
        webView.clearSslPreferences()
        clearAllWebViewData(onComplete)
    }

    fun getWebViewDataPath(): String = context.filesDir.parent.orEmpty()
    fun isDataIsolated(): Boolean = StorageIsolation.verifyIsolation(context)
}
