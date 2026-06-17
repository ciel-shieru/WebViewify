package app.webview.security

import android.content.Context
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.VisibleForTesting
import com.google.android.material.snackbar.Snackbar

class HardenedWebViewClient(
    private val originAllowlist: OriginAllowlist,
    private val context: Context
) : WebViewClient() {

    companion object {
        private const val TAG = "HardenedWebViewClient"
    }

    private var currentUrl: String? = null
    private var isLoading: Boolean = false

    fun getCurrentUrl(): String? = currentUrl

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        Log.d(TAG, "shouldOverrideUrlLoading: $url")

        return when {
            isBlockedScheme(url) -> {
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

    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
        super.onPageStarted(view, url, favicon)
        if (url != null) {
            currentUrl = url
            isLoading = true
            Log.d(TAG, "Page started: $url")
        }
    }

    override fun onPageFinished(view: WebView, url: String?) {
        super.onPageFinished(view, url)
        if (url != null) {
            currentUrl = url
            isLoading = false
            Log.d(TAG, "Page finished: $url")
        }
    }

    override fun onReceivedSslError(
        view: WebView,
        handler: android.webkit.SslErrorHandler,
        error: android.net.http.SslError
    ) {
        Log.e(TAG, "SSL error: ${error.primaryError} for ${error.url}")
        handler.cancel()
    }

    override fun onReceivedHttpError(
        view: WebView,
        request: WebResourceRequest,
        errorResponse: android.webkit.WebResourceResponse
    ) {
        super.onReceivedHttpError(view, request, errorResponse)
        Log.w(TAG, "HTTP error: ${errorResponse.statusCode} for ${request.url}")
    }

    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
        Log.e(TAG, "Render process crashed")
        if (detail.didCrash()) {
            Snackbar.make(
                view,
                "The page crashed and will be reloaded",
                Snackbar.LENGTH_LONG
            ).show()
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

    override fun onLoadResource(view: WebView, url: String?): Boolean {
        if (url != null) {
            val scheme = android.net.Uri.parse(url).scheme?.lowercase()
            when {
                scheme in listOf("file", "content", "data", "javascript", "intent") -> {
                    Log.w(TAG, "Blocked resource scheme: $scheme")
                    return true
                }
                scheme == "http" -> {
                    Log.w(TAG, "Blocked cleartext resource: $url")
                    return true
                }
                scheme == "https" || scheme == "about" || scheme == null -> {
                    // Allow
                }
            }
        }
        return false
    }

    private fun isBlockedScheme(url: String): Boolean {
        val scheme = android.net.Uri.parse(url).scheme?.lowercase() ?: return false
        return scheme in listOf("http", "file", "content", "data", "javascript", "tel", "sms", "mailto")
    }

    private fun isIntentScheme(url: String): Boolean {
        return url.startsWith("intent://")
    }

    private fun showBlockedMessage(view: WebView, url: String) {
        Snackbar.make(view, "Blocked: $url", Snackbar.LENGTH_LONG).show()
    }
}
