package app.webview

import android.webkit.WebSettings
import android.webkit.WebView
import app.webview.config.WebViewConfig

object WebViewHardening {

    fun applyHardening(webView: WebView, config: WebViewConfig) {
        val settings = webView.settings
        settings.javaScriptEnabled = config.webView.javaScriptEnabled ?: true
        settings.domStorageEnabled = config.webView.domStorageEnabled ?: true
        settings.databaseEnabled = config.webView.databaseEnabled ?: true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.allowFileAccess = config.webView.allowFileAccess ?: false
        settings.allowContentAccess = config.webView.allowContentAccess ?: false
        settings.allowFileAccessFromFileURLs = false
        settings.allowUniversalAccessFromFileURLs = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.mediaPlaybackRequiresUserGesture = config.webView.mediaPlaybackRequiresUserGesture ?: true
    }

    fun applyDebugSettings(webView: WebView, isDebug: Boolean) {
        WebView.setWebContentsDebuggingEnabled(isDebug)
    }

    fun disableWebViewForNonWebViewProcess() {
        WebView.disableWebView()
    }

    fun applyDataDirectorySuffix(suffix: String) {
        WebView.setDataDirectorySuffix(suffix)
    }
}
