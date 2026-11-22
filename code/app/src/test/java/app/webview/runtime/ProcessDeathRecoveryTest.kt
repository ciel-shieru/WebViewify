package app.webview.runtime

import android.content.Context
import android.webkit.WebView
import app.webview.security.HardenedWebViewClient
import app.webview.security.OriginAllowlist
import app.webview.security.SafeBrowsingHelper
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@DisplayName("Process-death recovery — audit ADR-0021")
class ProcessDeathRecoveryTest {

    private lateinit var client: HardenedWebViewClient
    private lateinit var webView: WebView
    private var callbackFireCount = 0

    @BeforeEach
    fun setUp() {
        val allowlist = mock<OriginAllowlist>()
        val context = mock<Context>()
        val helper = mock<SafeBrowsingHelper>()
        webView = mock<WebView>()
        client = HardenedWebViewClient(allowlist, context, helper)
        client.setWebView(webView)
        client.setNavigationReady(webView, true)
        callbackFireCount = 0
    }

    @Test
    fun `pageLoadCompleteCallback is null by default`() {
        assertNull(client.pageLoadCompleteCallback)
    }

    @Test
    fun `getCurrentUrl returns null initially`() {
        assertNull(client.getCurrentUrl())
    }

    @Test
    fun `pageLoadCompleteCallback fires once on first onPageFinished`() {
        client.pageLoadCompleteCallback = { callbackFireCount++ }

        client.onPageFinished(webView, "https://example.com/")

        assertEquals(1, callbackFireCount)
        assertNull(client.pageLoadCompleteCallback)
    }

    @Test
    fun `pageLoadCompleteCallback does not fire on second onPageFinished`() {
        client.pageLoadCompleteCallback = { callbackFireCount++ }

        client.onPageFinished(webView, "https://example.com/")
        client.onPageFinished(webView, "https://example.com/other")

        assertEquals(1, callbackFireCount)
        assertNull(client.pageLoadCompleteCallback)
    }

    @Test
    fun `pageLoadCompleteCallback resets and fires again after reassign`() {
        client.pageLoadCompleteCallback = { callbackFireCount++ }

        client.onPageFinished(webView, "https://example.com/one")

        assertEquals(1, callbackFireCount)
        assertNull(client.pageLoadCompleteCallback)

        client.pageLoadCompleteCallback = { callbackFireCount++ }

        client.onPageFinished(webView, "https://example.com/two")
        client.onPageFinished(webView, "https://example.com/three")

        assertEquals(2, callbackFireCount)
        assertNull(client.pageLoadCompleteCallback)
    }

    @Test
    fun `superseding navigation cancels recovery permanently`() {
        var cancelled = 0
        client.pageLoadExpectedUrl = "https://example.com/recovery"
        client.pageLoadCompleteCallback = { callbackFireCount++ }
        client.onRecoveryCancelled = { cancelled++ }
        client.onPageStarted(webView, "https://example.com/other", null)
        client.onPageFinished(webView, "https://example.com/recovery")
        assertEquals(1, cancelled)
        assertEquals(0, callbackFireCount)
        assertNull(client.pageLoadExpectedUrl)
    }

    @Test
    fun `main frame failure cancels recovery`() {
        var cancelled = 0
        client.pageLoadExpectedUrl = "https://example.com/recovery"
        client.pageLoadCompleteCallback = { callbackFireCount++ }
        client.onRecoveryCancelled = { cancelled++ }
        val request = mock<android.webkit.WebResourceRequest>()
        val error = mock<android.webkit.WebResourceError>()
        whenever(request.isForMainFrame).thenReturn(true)
        client.onReceivedError(webView, request, error)
        client.onPageFinished(webView, "https://example.com/recovery")
        assertEquals(1, cancelled)
        assertEquals(0, callbackFireCount)
    }

    @Test
    fun `replacement ignores stale callbacks and cancels pending recovery`() {
        var cancelled = 0
        client.pageLoadExpectedUrl = "https://example.com/recovery"
        client.pageLoadCompleteCallback = { callbackFireCount++ }
        client.onRecoveryCancelled = { cancelled++ }
        val replacement = mock<WebView>()
        client.setWebView(replacement)
        client.onPageFinished(webView, "https://example.com/recovery")
        assertEquals(1, cancelled)
        assertEquals(0, callbackFireCount)
        assertNull(client.getCurrentUrl())
    }

    @Test
    fun `matching recovery completes once`() {
        client.pageLoadExpectedUrl = "https://example.com/recovery"
        client.pageLoadCompleteCallback = { callbackFireCount++ }
        client.onPageStarted(webView, "https://example.com/recovery", null)
        client.onPageFinished(webView, "https://example.com/recovery")
        client.onPageFinished(webView, "https://example.com/recovery")
        assertEquals(1, callbackFireCount)
        assertNull(client.pageLoadExpectedUrl)
    }

    @Test
    fun `onPageFinished updates currentUrl`() {
        client.onPageFinished(webView, "https://example.com/")

        assertTrue(client.getCurrentUrl() == "https://example.com/")
    }
}
