package app.webview.security

import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.material3.SnackbarHostState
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

open class HardenedWebViewClient(
    private val originAllowlist: OriginAllowlist,
    private val context: Context
) : WebViewClient() {

    companion object {
        private const val TAG = "HardenedWebViewClient"
    }

    private var currentUrl: String? = null
    private var webView: WebView? = null
    val snackbarHostState = SnackbarHostState()
    private var onLoadingStateChangedListener: ((Boolean, String?) -> Unit)? = null
    private var onRefreshStateChangedListener: ((Boolean) -> Unit)? = null
    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val snackbarMessages = _snackbarMessages.asSharedFlow()

    private var pendingJsRequestUrl: String? = null
    private var pendingJsRequestView: WebView? = null

    fun getCurrentUrl(): String? = currentUrl

    fun setWebView(webView: WebView) {
        this.webView = webView
    }

    fun showSnackbar(message: String) {
        android.util.Log.d(TAG, "showSnackbar: $message")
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

    fun reload() {
        webView?.reload()
    }

    fun handleBackNavigation(): Boolean {
        return webView?.canGoBack() == true
    }

    fun getWebView(): WebView? = webView

    fun loadUrl(url: String) {
        webView?.loadUrl(url)
    }

    fun saveState(outState: Bundle) {
        webView?.saveState(outState)
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
        val url = request.url.toString()
        val scheme = extractScheme(url)?.lowercase() ?: ""
        Log.d(TAG, "shouldOverrideUrlLoading: $url")

        return when {
            isAlwaysBlockedScheme(scheme) -> {
                Log.w(TAG, "Blocked scheme: $url")
                showBlockedMessage(view, url)
                true
            }
            isIntentScheme(url) -> {
                Log.w(TAG, "Blocked intent URL: $url")
                showBlockedMessage(view, url)
                true
            }
            !request.isForMainFrame -> {
                false
            }
            !hasUserGesture(request) && scheme == "https" -> {
                Log.d(TAG, "JS-initiated HTTPS navigation detected: $url")
                pendingJsRequestUrl = url
                pendingJsRequestView = view
                showJsInitiatedRequestDialog(url, view)
                true
            }
            scheme in listOf("mailto", "tel", "sms") -> {
                if (originAllowlist.handleExternalScheme(url, context)) {
                    true
                } else {
                    showBlockedMessage(view, url)
                    true
                }
            }
            url.startsWith("about:blank") -> {
                false
            }
            originAllowlist.isAllowedForNavigation(url) -> {
                false
            }
            originAllowlist.handleExternalScheme(url, context) -> {
                true
            }
            else -> {
                Log.w(TAG, "Untrusted origin in navigation: $url")
                showBlockedMessage(view, url)
                true
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
        val scheme = extractScheme(url)?.lowercase() ?: ""
        Log.d(TAG, "shouldOverrideUrlLoading (deprecated): $url")

        return when {
            isAlwaysBlockedScheme(scheme) -> {
                Log.w(TAG, "Blocked scheme: $url")
                true
            }
            isIntentScheme(url) -> {
                Log.w(TAG, "Blocked intent URL: $url")
                true
            }
            scheme in listOf("mailto", "tel", "sms") -> {
                originAllowlist.handleExternalScheme(url, context)
                true
            }
            url.startsWith("about:blank") -> {
                false
            }
            originAllowlist.isAllowedForNavigation(url) -> {
                false
            }
            originAllowlist.handleExternalScheme(url, context) -> {
                true
            }
            else -> {
                Log.w(TAG, "Untrusted origin in navigation: $url")
                true
            }
        }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
        super.onPageStarted(view, url, favicon)
        if (url != null) {
            currentUrl = url
            Log.d(TAG, "Page started: $url")
            setOnLoadingStateChanged(loading = true, error = null)
        }
    }

    open override fun onPageFinished(view: WebView, url: String?) {
        super.onPageFinished(view, url)
        if (url != null) {
            currentUrl = url
            Log.d(TAG, "Page finished: $url")
            setOnLoadingStateChanged(loading = false, error = null)
        }
    }

    override fun onReceivedSslError(
        view: WebView,
        handler: android.webkit.SslErrorHandler,
        error: android.net.http.SslError
    ) {
        Log.e(TAG, "SSL error: ${error.primaryError} for ${error.url}")
        handler.cancel()
        setOnLoadingStateChanged(loading = false, error = "SSL error: ${error.primaryError}")
    }

    override fun onReceivedHttpError(
        view: WebView,
        request: android.webkit.WebResourceRequest,
        errorResponse: android.webkit.WebResourceResponse
    ) {
        super.onReceivedHttpError(view, request, errorResponse)
        Log.w(TAG, "HTTP error: ${errorResponse.statusCode} for ${request.url}")
        setOnLoadingStateChanged(loading = false, error = "HTTP error: ${errorResponse.statusCode}")
    }

    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
        Log.e(TAG, "Render process crashed")
        setOnLoadingStateChanged(loading = false, error = "Render process crashed")
        if (detail.didCrash()) {
            _snackbarMessages.tryEmit("The page crashed and will be reloaded")
        }
        return false
    }

    override fun onReceivedHttpAuthRequest(
        view: WebView,
        handler: android.webkit.HttpAuthHandler,
        host: String,
        realm: String
    ) {
        Log.w(TAG, "HTTP auth request for: $host, realm: $realm")
        handler.cancel()
    }

    override fun onLoadResource(view: WebView, url: String?) {
        if (url != null) {
            val scheme = extractScheme(url)?.lowercase()
            when {
                scheme in listOf("file", "content", "data", "javascript", "intent") -> {
                    Log.w(TAG, "Blocked resource scheme: $scheme")
                }
                scheme == "http" -> {
                    Log.w(TAG, "Blocked cleartext resource: $url")
                }
                scheme == "https" || scheme == "about" || scheme == null -> {
                    // Allow
                }
            }
        }
    }

    private fun isAlwaysBlockedScheme(scheme: String): Boolean {
        return scheme in listOf("http", "file", "content", "data", "javascript")
    }

    private fun isIntentScheme(url: String): Boolean {
        return url.startsWith("intent://")
    }

    private fun hasUserGesture(request: android.webkit.WebResourceRequest): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val method = request.javaClass.getMethod("hasUserGesture")
                method.invoke(request) as Boolean
            } catch (e: Exception) {
                Log.w(TAG, "Failed to call hasUserGesture via reflection", e)
                true
            }
        } else {
            true
        }
    }

    private fun showJsInitiatedRequestDialog(url: String, view: WebView) {
        val dialog = AlertDialog.Builder(context)
            .setTitle("JavaScript-Initiated Navigation")
            .setMessage("A JavaScript-initiated request was detected. This navigation was triggered by code on the page, not by a user tap. Review the URL below and decide whether to allow it.\n\n$url")
            .setPositiveButton("Allow") { _, _ ->
                Log.d(TAG, "User allowed JS-initiated request: $url")
                pendingJsRequestUrl?.let { loadedUrl ->
                    view.loadUrl(loadedUrl)
                }
                pendingJsRequestUrl = null
                pendingJsRequestView = null
            }
            .setNegativeButton("Deny") { _, _ ->
                Log.w(TAG, "User denied JS-initiated request: $url")
                pendingJsRequestUrl = null
                pendingJsRequestView = null
                showBlockedMessage(view, url)
            }
            .setNeutralButton("Cancel", { dialogInterface, _ ->
                Log.d(TAG, "User cancelled JS-initiated request: $url")
                pendingJsRequestUrl = null
                pendingJsRequestView = null
                dialogInterface.dismiss()
            })
            .setCancelable(false)
            .create()

        dialog.setOnCancelListener {
            Log.d(TAG, "Dialog cancelled, blocking request: $url")
            pendingJsRequestUrl = null
            pendingJsRequestView = null
            showBlockedMessage(view, url)
        }

        Handler(Looper.getMainLooper()).post {
            try {
                dialog.show()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to show dialog", e)
                pendingJsRequestUrl = null
                pendingJsRequestView = null
            }
        }
    }

    open fun showBlockedMessage(view: WebView, url: String) {
        val message = "Blocked: $url"
        _snackbarMessages.tryEmit(message)
        setOnLoadingStateChanged(loading = false, error = message)
    }
}
