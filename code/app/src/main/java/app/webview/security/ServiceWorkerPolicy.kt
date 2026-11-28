package app.webview.security

import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import app.webview.origin.HttpsOrigin
import java.util.Locale

/** Immutable, process-scoped filter for service-worker requests visible to the provider. */
internal class ServiceWorkerPolicy(origins: List<String>) : ServiceWorkerClient() {
    private val patterns = origins.mapNotNull { HttpsOrigin.parse(it, configured = true) }

    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url.toString()
        val scheme = extractScheme(url)?.lowercase(Locale.ROOT)
        val blocked = when (scheme) {
            "https" -> HttpsOrigin.parse(url)?.let { actual -> patterns.none { it.matches(actual) } } ?: true
            "http", "file", "content", "data", "javascript", "intent" -> true
            else -> false
        }
        return if (blocked) WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(),
            "".byteInputStream(Charsets.UTF_8)) else null
    }

    companion object {
        fun install(origins: List<String>?) {
            if (origins == null) return
            ServiceWorkerController.getInstance().setServiceWorkerClient(ServiceWorkerPolicy(origins.toList()))
        }
    }
}
