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
    private val downloadDialogs = java.util.WeakHashMap<WebView, android.app.AlertDialog>()

    fun cancelPendingDownload(webView: WebView) {
        downloadDialogs.remove(webView)?.dismiss()
    }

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
            webView.setDownloadListener(createDownloadListener(webView.context, webView))
        }
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
    }

    // DownloadManager controls redirects and transfer size after enqueue; the declared
    // size check below is not a hard transfer limit.
    private fun createDownloadListener(context: Context, webView: WebView): DownloadListener {
        val allowlist = runCatching { OriginAllowlist.getInstance(context) }.getOrNull()
        return DownloadListener { url, _, contentDisposition, mimetype, contentLength ->
            val activity = context as? android.app.Activity ?: return@DownloadListener
            val source = webView.url ?: return@DownloadListener
            if (allowlist == null || !allowlist.isAllowedForNavigation(url) ||
                !allowlist.isAllowedForNavigation(source) || !webView.isShown || !webView.isAttachedToWindow ||
                activity !is androidx.lifecycle.LifecycleOwner ||
                !activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) ||
                contentLength <= 0L || contentLength > 100L * 1024 * 1024 ||
                mimetype.isNullOrBlank() || mimetype.length > 127 ||
                !mimetype.matches(Regex("[A-Za-z0-9.+_-]+/[A-Za-z0-9.+_-]+")) ||
                (contentDisposition?.length ?: 0) > 1024) return@DownloadListener
            val filename = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimetype)
                .replace(Regex("[^A-Za-z0-9._-]"), "_").take(128).trim('.').ifBlank { "download" }
            cancelPendingDownload(webView)
            val dialog = android.app.AlertDialog.Builder(activity)
                .setTitle("Download file?")
                .setMessage("$filename (${contentLength / 1024} KiB). The download provider may follow redirects and the actual size may differ.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Download") { _, _ ->
                    if (activity.isFinishing || activity.isDestroyed || !webView.isShown || !webView.isAttachedToWindow ||
                        !activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) ||
                        webView.url != source || !allowlist.isAllowedForNavigation(url)) return@setPositiveButton
                    try {
                        val request = DownloadManager.Request(Uri.parse(url))
                        request.setMimeType(mimetype)
                        request.setTitle(filename)
                        request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                        request.setAllowedOverMetered(true)
                        request.setAllowedOverRoaming(false)
                        (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
                    } catch (_: Exception) {
                        Toast.makeText(context, "Download failed", Toast.LENGTH_SHORT).show()
                    }
                }.create()
            downloadDialogs[webView] = dialog
            dialog.setOnDismissListener { if (downloadDialogs[webView] === dialog) downloadDialogs.remove(webView) }
            dialog.show()
            app.webview.security.guardConfirmationTouches(dialog)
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
