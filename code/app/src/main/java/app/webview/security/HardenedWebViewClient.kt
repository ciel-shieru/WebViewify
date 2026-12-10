package app.webview.security

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.webkit.SafeBrowsingResponse
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.material3.SnackbarHostState
import androidx.core.net.toUri
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

internal fun extractScheme(url: String): String? {
    val colonIndex = url.indexOf(':')
    val schemePart = if (colonIndex > 0) url.substring(0, colonIndex) else return null
    return if (schemePart.firstOrNull()?.isLetter() == true && schemePart.all { it.isLetterOrDigit() || it in "+-." }) {
        schemePart
    } else {
        null
    }
}

private val DANGEROUS_SUBRESOURCE_SCHEMES: Set<String> = setOf(
    "file",
    "content",
    "data",
    "javascript",
    "intent",
    "http",
)

open class HardenedWebViewClient(
    private val originAllowlist: OriginAllowlist,
    private val context: Context,
    private val safeBrowsingHelper: SafeBrowsingHelper? = null,
) : WebViewClient() {

    companion object {
        private const val TAG = "HardenedWebViewClient"
    }

    private var currentUrl: String? = null
    private var mainFrameFailed = false
    @Volatile private var webView: WebView? = null
    val snackbarHostState = SnackbarHostState()
    private var onLoadingStateChangedListener: ((Boolean, String?) -> Unit)? = null
    private var onRefreshStateChangedListener: ((Boolean) -> Unit)? = null
    private var onNetworkErrorCallback: (() -> Unit)? = null
    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val snackbarMessages = _snackbarMessages.asSharedFlow()

    fun getCurrentUrl(): String? = webView?.url ?: currentUrl
    fun getLastObservedUrl(): String? = currentUrl

    // ADR-0021: one-shot callback invoked once after the next successful page load.
    // Used by MainActivity's process-death recovery to apply saved scroll Y.
    var pageLoadCompleteCallback: (() -> Unit)? = null
    var pageLoadExpectedUrl: String? = null
    var onRecoveryCancelled: (() -> Unit)? = null

    private fun cancelPendingRecovery() {
        if (pageLoadExpectedUrl == null) return
        pageLoadExpectedUrl = null
        pageLoadCompleteCallback = null
        val cancelled = onRecoveryCancelled
        onRecoveryCancelled = null
        cancelled?.invoke()
    }
    var onNavigationStarted: (() -> Unit)? = null
    var onRendererGone: ((WebView) -> Unit)? = null

    fun detachWebView(view: WebView) {
        if (webView !== view) return
        cancelPendingRecovery()
        navigationReady = false
        readyView = null
        pageLoadCompleteCallback = null
        pageLoadExpectedUrl = null
        onRecoveryCancelled = null
        webView = null
    }

    // ADR-0022 / ADR-0023: callback invoked after each page load for system bar
    // color sampling. The callback receives the WebView for pixel sampling.
    // Invoked after onPageFinished and onPageCommitVisible
    // (ADR-0023: covers SPA/PWA in-page navigations).
    var onPageLoadCompleteForSampling: ((WebView) -> Unit)? = null

    // ADR-0024: guard that suppresses scroll-triggered sampling until the first
    // onPageFinished fires. Prevents captures on blank or partially-rendered pages.
    // Once set to true, never resets — subsequent navigations use page-load sampling.
    private var isFirstPageLoaded = false

    // ADR-0024: callback invoked on scroll events for system bar color sampling.
    // The caller-side 300ms debounce limits sampling frequency.
    var onScrollForSampling: ((WebView, Int) -> Unit)? = null

    fun setWebView(webView: WebView) {
        if (this.webView !== webView) {
            cancelPendingRecovery()
            navigationReady = false
            readyView = null
        }
        this.webView = webView
        // ADR-0024: wire scroll listener for system bar color sampling.
        // OnScrollChangeListener is available at API 23+; minSdk is 26, so no guard needed.
        webView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (isFirstPageLoaded) {
                onScrollForSampling?.invoke(webView, scrollY)
            }
        }
    }

    fun showSnackbar(message: String) {
        Log.d(TAG, "showSnackbar: $message")
        _snackbarMessages.tryEmit(message)
    }

    fun setOnLoadingStateChanged(listener: (Boolean, String?) -> Unit) {
        this.onLoadingStateChangedListener = listener
    }

    fun setOnLoadingStateChanged(loading: Boolean, error: String?) {
        onLoadingStateChangedListener?.invoke(loading, error)
    }

    fun setOnRefreshStateChanged(listener: (Boolean) -> Unit) {
        this.onRefreshStateChangedListener = listener
    }

    /**
     * F-22 per ADR-0018: callback hook invoked when a `WebResourceError`
     * indicates a network-unavailable class (HOST_LOOKUP, CONNECT, IO,
     * TIMEOUT). MainActivity registers this to flip its `isOnline` state
     * so the offline screen renders. The callback is optional — if unset,
     * network errors are still reported via the existing loading-state
     * listener (which surfaces a snackbar) but the offline screen is not
     * shown.
     */
    fun setOnNetworkErrorCallback(callback: () -> Unit) {
        this.onNetworkErrorCallback = callback
    }

    @Volatile var navigationReady = false
    @Volatile private var readyView: WebView? = null

    fun setNavigationReady(view: WebView, ready: Boolean) {
        if (webView === view) { readyView = if (ready) view else null; navigationReady = ready }
    }

    fun reload() {
        val view = webView ?: return
        if (navigationReady && view.url?.let(originAllowlist::isAllowedForNavigation) == true) view.reload()
    }

    fun handleBackNavigation(): Boolean {
        val view = webView ?: return false
        if (!navigationReady || !view.canGoBack()) return false
        val history = view.copyBackForwardList()
        val previous = history.getItemAtIndex(history.currentIndex - 1) ?: return false
        val url = previous.url ?: return false
        val original = previous.originalUrl ?: return false
        if (!originAllowlist.isAllowedForNavigation(url) || !originAllowlist.isAllowedForNavigation(original)) return false
        view.goBack()
        return true
    }

    fun getWebView(): WebView? = webView

    fun loadUrl(url: String) {
        if (navigationReady && originAllowlist.isAllowedForNavigation(url)) webView?.loadUrl(url)
    }

    fun saveState(outState: Bundle) {
        webView?.saveState(outState)
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        val scheme = extractScheme(url)?.lowercase() ?: ""
        Log.d(TAG, "Navigation requested (isForMainFrame=${request.isForMainFrame})")

        return when {
            !navigationReady || readyView !== view -> true
            isAlwaysBlockedScheme(scheme) -> {
                Log.w(TAG, "Blocked scheme")
                showBlockedMessage(view, url)
                true
            }
            isIntentScheme(url) -> {
                Log.w(TAG, "Blocked intent URL")
                showBlockedMessage(view, url)
                true
            }
            scheme in listOf("mailto", "tel", "sms") -> {
                if (request.isForMainFrame && request.hasGesture() && originAllowlist.handleExternalScheme(url, context)) {
                    true
                } else {
                    showBlockedMessage(view, url)
                    true
                }
            }
            url == "about:blank" -> {
                false
            }
            originAllowlist.isAllowedForNavigation(url) -> {
                false
            }
            else -> {
                Log.w(TAG, "Untrusted origin in navigation")
                showBlockedMessage(view, url)
                true
            }
        }
    }

    /**
     * F-04: Block dangerous subresource schemes (file://, content://, data:, javascript:,
     * intent://, http://) by returning a synthetic empty 404 response. The previous
     * `onLoadResource` only logged; this implementation actually blocks the load.
     *
     * ADR-0026: Enforce subresource origin allowlist for HTTPS requests when
     * `subresourceOrigins` is configured. Three-state semantics:
     * - null (absent) → pass-through (only dangerous schemes blocked)
     * - empty list → block all HTTPS subresources
     * - non-empty list → allow only listed origins
     */
    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest
    ): WebResourceResponse? {
        val url = request.url.toString()
        val scheme = extractScheme(url)?.lowercase()

        if (request.isForMainFrame) {
            if (!navigationReady || readyView !== view || !originAllowlist.isAllowedForNavigation(url)) return blockSubresource()
            return super.shouldInterceptRequest(view, request)
        }
        if (scheme != null && scheme in DANGEROUS_SUBRESOURCE_SCHEMES) {
            Log.w(TAG, "Blocked subresource scheme: $scheme")
            return blockSubresource()
        }

        // ADR-0026: enforce subresource origin allowlist for HTTPS subresources
        if (scheme == "https") {
            val checkResult = originAllowlist.isSubresourceOriginAllowed(url)
            when {
                checkResult == false -> {
                    val isSilenced = originAllowlist.isSubresourceSilenced(url)
                    val host = safeHost(url)
                    Log.w(TAG, "Blocked subresource origin: $host (silenced=$isSilenced)")
                    if (!isSilenced) {
                        _snackbarMessages.tryEmit("Blocked subresource: $host")
                    }
                    return blockSubresource()
                }
                checkResult == null -> {
                    // Filter inactive; pass through
                }
                else -> {
                    // Origin allowed; pass through
                }
            }
        }

        return super.shouldInterceptRequest(view, request)
    }

    private fun blockSubresource(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            403,
            "Blocked",
            emptyMap(),
            "".byteInputStream(Charsets.UTF_8)
        )
    }

    /**
     * F-02: Safe Browsing hit handler. Defers to [SafeBrowsingHelper.onSafeBrowsingHit] which
     * navigates back to safety, then signals the WebView with [SafeBrowsingResponse.backToSafety].
     *
     * `backToSafety` is API 27+; the WebView only delivers `onSafeBrowsingHit` on devices that
     * support the WebView feature, which is API 26+. Guard the call with [Build.VERSION] for
     * safety.
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.O_MR1)
    override fun onSafeBrowsingHit(
        view: WebView,
        request: WebResourceRequest,
        threatType: Int,
        callback: SafeBrowsingResponse
    ) {
        if (view === webView && request.isForMainFrame) { mainFrameFailed = true; cancelPendingRecovery() }
        Log.w(TAG, "Safe Browsing hit: type=$threatType")
        safeBrowsingHelper?.onSafeBrowsingHit {
            callback.backToSafety(true)
        } ?: callback.backToSafety(true)
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
        super.onPageStarted(view, url, favicon)
        if (view !== webView) return
        if (pageLoadExpectedUrl != null && pageLoadExpectedUrl != url) cancelPendingRecovery()
        if (url != null) {
            currentUrl = url
            mainFrameFailed = false
            onNavigationStarted?.invoke()
            Log.d(TAG, "Page started (origin=${safeHost(url)})")
            setOnLoadingStateChanged(loading = true, error = null)
        }
    }

    open override fun onPageFinished(view: WebView, url: String?) {
        super.onPageFinished(view, url)
        if (view !== webView) return
        if (pageLoadExpectedUrl != null && pageLoadExpectedUrl != url) cancelPendingRecovery()
        if (url != null) {
            currentUrl = url
            Log.d(TAG, "Page finished (origin=${safeHost(url)})")
            setOnLoadingStateChanged(loading = false, error = null)
        }
        // ADR-0024: arm scroll sampling after the first page load finishes.
        // Prevents captures on blank or partially-rendered initial viewport.
        isFirstPageLoaded = true
        val callback = pageLoadCompleteCallback
        if (callback != null && !mainFrameFailed && view === webView && navigationReady &&
            (pageLoadExpectedUrl == null || pageLoadExpectedUrl == url)) {
            pageLoadExpectedUrl = null
            pageLoadCompleteCallback = null
            onRecoveryCancelled = null
            callback()
        }
        onPageLoadCompleteForSampling?.invoke(view)
    }

    /**
     * ADR-0023: override for SPA/PWA navigation detection.
     * `onHistoryChanged` was removed at API 35+. `onPageCommitVisible` fires
     * when the WebView renders a new visual page, which covers SPA navigations
     * via `history.pushState`, `history.replaceState`, and hash fragment changes.
     * Fires with no URL deduplication; the caller-side delay provides natural
     * throttling and last-writer-wins semantics.
     */
    override fun onPageCommitVisible(view: WebView, url: String) {
        super.onPageCommitVisible(view, url)
        onPageLoadCompleteForSampling?.invoke(view)
    }

    override fun onReceivedSslError(
        view: WebView,
        handler: android.webkit.SslErrorHandler,
        error: android.net.http.SslError
    ) {
        Log.e(TAG, "SSL error: code=${error.primaryError} origin=${safeHost(error.url)}")
        if (view === webView) { mainFrameFailed = true; cancelPendingRecovery() }
        handler.cancel()
        setOnLoadingStateChanged(loading = false, error = "SSL error: ${error.primaryError}")
    }

    override fun onReceivedHttpError(
        view: WebView,
        request: WebResourceRequest,
        errorResponse: WebResourceResponse
    ) {
        super.onReceivedHttpError(view, request, errorResponse)
        if (view !== webView || !request.isForMainFrame) return
        Log.w(
            TAG,
            "HTTP error: status=${errorResponse.statusCode} origin=${safeHost(request.url.toString())}"
        )
    }

    /**
     * F-22 per ADR-0018: detect network-unavailable errors (HOST_LOOKUP,
     * CONNECT, IO, TIMEOUT) and forward to the registered network-error
     * callback. The modern `WebResourceError` API is API 23+; minSdk = 26
     * guarantees the API is available so no version guard is needed.
     */
    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError
    ) {
        if (view === webView && request.isForMainFrame) { mainFrameFailed = true; cancelPendingRecovery() }
        if (view !== webView || !request.isForMainFrame) return
        val code = error.errorCode
        if (isNetworkUnavailableError(code)) {
            Log.w(TAG, "Network-unavailable error: code=$code")
            onNetworkErrorCallback?.invoke()
            setOnLoadingStateChanged(loading = false, error = "Offline")
        } else {
            Log.w(TAG, "WebResource error: code=$code")
        }
    }

    private fun isNetworkUnavailableError(code: Int): Boolean {
        return code == ERROR_HOST_LOOKUP ||
            code == ERROR_CONNECT ||
            code == ERROR_IO ||
            code == ERROR_TIMEOUT
    }

    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
        Log.e(TAG, "Render process gone: didCrash=${detail.didCrash()}")
        if (view === webView) setOnLoadingStateChanged(loading = false, error = "Render process stopped")
        onRendererGone?.invoke(view) ?: run {
            detachWebView(view)
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            view.destroy()
        }
        return true
    }

    override fun onReceivedHttpAuthRequest(
        view: WebView,
        handler: android.webkit.HttpAuthHandler,
        host: String,
        realm: String
    ) {
        Log.w(TAG, "HTTP auth request denied for origin=${safeHost("https://$host")}")
        handler.cancel()
    }

    private fun isAlwaysBlockedScheme(scheme: String): Boolean {
        return scheme in listOf("http", "file", "content", "data", "javascript")
    }

    private fun isIntentScheme(url: String): Boolean {
        return url.startsWith("intent://")
    }

    open fun showBlockedMessage(view: WebView, url: String) {
        val message = "Navigation blocked"
        _snackbarMessages.tryEmit(message)
    }

    /**
     * F-13: avoid logging full URLs (which may carry PII / tokens). Return only the host
     * (or the scheme for non-http URLs) so the log line remains useful without leaking
     * the full path / query string.
     */
    private fun safeHost(@Suppress("UNUSED_PARAMETER") url: String): String = "redacted"
}