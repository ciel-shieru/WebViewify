package app.webview

import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import app.webview.config.getFromAppConfigBoolean
import app.webview.config.getFromAppConfigString

object WebViewHardening {

    fun applyHardening(webView: WebView) {
        val settings = webView.settings
        settings.javaScriptEnabled = getFromAppConfigBoolean("WEBVIEW_JAVASCRIPT_ENABLED", true)
        settings.domStorageEnabled = getFromAppConfigBoolean("WEBVIEW_DOM_STORAGE_ENABLED", true)
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mixedContentMode = getMixedContentMode()
        settings.allowFileAccess = getFromAppConfigBoolean("WEBVIEW_ALLOW_FILE_ACCESS", false)
        settings.allowContentAccess = getFromAppConfigBoolean("WEBVIEW_ALLOW_CONTENT_ACCESS", false)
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
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
            WebSettingsCompat.setSafeBrowsingEnabled(
                settings,
                getFromAppConfigBoolean("WEBVIEW_SAFE_BROWSING", true)
            )
        }
    }

    fun applyDebugSettings(webView: WebView, isDebug: Boolean) {
        WebView.setWebContentsDebuggingEnabled(isDebug)
    }

    fun disableWebViewForNonWebViewProcess() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            WebView.disableWebView()
        }
    }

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
