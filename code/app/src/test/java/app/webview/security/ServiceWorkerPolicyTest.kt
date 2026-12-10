package app.webview.security

import android.net.Uri
import android.webkit.WebResourceRequest
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ServiceWorkerPolicyTest {
    private fun request(url: String): WebResourceRequest {
        val uri = mock<Uri>()
        whenever(uri.toString()).thenReturn(url)
        val request = mock<WebResourceRequest>()
        whenever(request.url).thenReturn(uri)
        return request
    }

    @Test fun `configured filter applies to provider visible worker requests`() {
        val policy = ServiceWorkerPolicy(listOf("https://example.com", "https://*.example.com"))
        assertNull(policy.shouldInterceptRequest(request("https://a.b.example.com/path")))
        assertNotNull(policy.shouldInterceptRequest(request("https://other.example/path")))
        assertNotNull(policy.shouldInterceptRequest(request("https://example.com:8443/path")))
        assertNotNull(policy.shouldInterceptRequest(request("http://example.com/path")))
        assertNotNull(ServiceWorkerPolicy(emptyList()).shouldInterceptRequest(request("https://example.com/")))
    }
}
