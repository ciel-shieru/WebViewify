package app.webview

import android.webkit.WebSettings
import android.webkit.WebView
import app.webview.config.getFromAppConfigBoolean
import app.webview.config.getFromAppConfigString

object WebViewHardening {

    fun applyHardening(webView: WebView) {
        val settings = webView.settings
        settings.javaScriptEnabled = getFromAppConfigBoolean("WEBVIEW_JAVASCRIPT_ENABLED", true)
        settings.domStorageEnabled = getFromAppConfigBoolean("WEBVIEW_DOM_STORAGE_ENABLED", true)
        @Suppress("DEPRECATION")
        settings.databaseEnabled = getFromAppConfigBoolean("WEBVIEW_DATABASE_ENABLED", true)
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mixedContentMode = getMixedContentMode()
        settings.allowFileAccess = getFromAppConfigBoolean("WEBVIEW_ALLOW_FILE_ACCESS", false)
        settings.allowContentAccess = getFromAppConfigBoolean("WEBVIEW_ALLOW_CONTENT_ACCESS", false)
        @Suppress("DEPRECATION")
        settings.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.allowUniversalAccessFromFileURLs = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.mediaPlaybackRequiresUserGesture = getFromAppConfigBoolean("WEBVIEW_MEDIA_PLAYBACK_REQUIRES_USER_GESTURE", true)
        val zoomEnabled = getFromAppConfigBoolean("WEBVIEW_ZOOM_ENABLED", true)
        settings.builtInZoomControls = zoomEnabled
        settings.displayZoomControls = false
        if (!zoomEnabled) {
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
        }
    }

    fun applyDebugSettings(webView: WebView, isDebug: Boolean) {
        WebView.setWebContentsDebuggingEnabled(isDebug)
    }

    @Suppress("DEPRECATION")
    fun disableWebViewForNonWebViewProcess() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            WebView.disableWebView()
        }
    }

    @Suppress("DEPRECATION")
    fun applyDataDirectorySuffix(suffix: String) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            WebView.setDataDirectorySuffix(suffix)
        }
    }

    private fun getMixedContentMode(): Int {
        return when (getFromAppConfigString("WEBVIEW_MIXED_CONTENT_MODE", "never")) {
            "always" -> WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            "compatibility" -> WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            else -> WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
    }
}