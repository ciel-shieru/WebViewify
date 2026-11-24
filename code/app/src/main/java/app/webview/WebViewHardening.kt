package app.webview

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.view.View
import android.webkit.DownloadListener
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import app.webview.config.getFromAppConfigBoolean
import app.webview.config.getFromAppConfigString
import app.webview.security.OriginAllowlist

object WebViewHardening {

    fun applyHardening(webView: WebView) {
        val settings = webView.settings
        settings.javaScriptEnabled = getFromAppConfigBoolean("WEBVIEW_JAVASCRIPT_ENABLED", true)
        settings.domStorageEnabled = getFromAppConfigBoolean("WEBVIEW_DOM_STORAGE_ENABLED", true)
        @Suppress("DEPRECATION")
        settings.databaseEnabled = getFromAppConfigBoolean("WEBVIEW_DATABASE_ENABLED", false)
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
                getFromAppConfigBoolean("WEBVIEW_SAFE_BROWSING", false)
            )
        }
        // F-10 per ADR-0017: register a DownloadListener iff the config opts in.
        // When `false` (the default and the posture for all 10 current configs),
        // no listener is registered, so any download attempt is silently blocked.
        if (getFromAppConfigBoolean("WEBVIEW_ENABLE_DOWNLOADS", false)) {
            webView.setDownloadListener(createDownloadListener(webView.context))
        }
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
    }

    private fun createDownloadListener(context: Context): DownloadListener {
        val allowlist = runCatching { OriginAllowlist.getInstance(context) }.getOrNull()
        return DownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
            // Defence in depth: the request already passed shouldInterceptRequest's
            // origin check, but the download MIME-sniffing path can diverge, so we
            // re-validate against the allowlist before dispatching to DownloadManager.
            if (allowlist != null && !allowlist.isAllowedOrigin(url)) {
                android.util.Log.w("WebViewHardening", "Blocked download from non-allowlisted URL")
                return@DownloadListener
            }
            try {
                val request = DownloadManager.Request(Uri.parse(url))
                request.setMimeType(mimetype)
                request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                request.setAllowedOverMetered(true)
                request.setAllowedOverRoaming(false)
                if (!contentDisposition.isNullOrEmpty()) {
                    request.setTitle(contentDisposition)
                }
                val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(request)
            } catch (e: Exception) {
                android.util.Log.w("WebViewHardening", "Failed to enqueue download")
                runCatching {
                    Toast.makeText(context, "Download failed", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun applyDebugSettings(webView: WebView, isDebug: Boolean) {
        WebView.setWebContentsDebuggingEnabled(isDebug)
    }

    /**
     * F-12 per ADR-0018: future-safety helper for a non-WebView process.
     *
     * Call from `Application.onCreate` in a process that is not the
     * WebView process (e.g. a future background `Service` or work-manager
     * `WorkRequest`). The current app is single-process per
     * ADR-0001's "No `sharedUserId` — Each app is single-process"
     * invariant, so this helper is **not** invoked today. Do **not**
     * call it from the WebView process's `Application.onCreate` —
     * calling `WebView.disableWebView()` there would break the WebView
     * entirely.
     */
    fun disableWebViewForNonWebViewProcess() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            WebView.disableWebView()
        }
    }

    /**
     * F-12 per ADR-0018: future-safety helper for a non-WebView process.
     *
     * Call from `Application.onCreate` (or before any `android.webkit`
     * use) in a process that is not the WebView process, to give that
     * process its own isolated WebView data directory. The current
     * app is single-process per ADR-0001, so this helper is **not**
     * invoked today. See [disableWebViewForNonWebViewProcess] for the
     * paired disable call.
     */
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
