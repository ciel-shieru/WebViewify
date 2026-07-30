package app.webview.security

import android.content.Context
import android.net.Uri
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * ADR-0024 — verify `HardenedWebViewClient` scroll-based color-sampling behavior.
 * Tests the scroll callback wiring, first-page guard, and scroll Y passthrough.
 */
@DisplayName("HardenedWebViewClient — scroll-based sampling (ADR-0024)")
class HardenedWebViewClientScrollSamplingTest {

    private lateinit var mockContext: Context
    private lateinit var mockAllowlist: OriginAllowlist
    private lateinit var mockWebView: WebView
    private lateinit var mockRequest: WebResourceRequest

    open class TestWebViewClient(
        allowlist: OriginAllowlist,
        ctx: Context,
    ) : HardenedWebViewClient(allowlist, ctx) {
        override fun showBlockedMessage(view: WebView, url: String) {
            // no-op - avoid Snackbar requirements
        }
    }

    private lateinit var client: TestWebViewClient
    private var scrollCallbackInvoked = false
    private var scrollYReceived: Int = -1

    @BeforeEach
    fun setUp() {
        mockContext = mock()
        mockAllowlist = mock()
        mockWebView = mock()
        mockRequest = mock()
        whenever(mockRequest.url).thenReturn(Uri.parse("https://example.com/"))
        client = TestWebViewClient(mockAllowlist, mockContext)
        scrollCallbackInvoked = false
        scrollYReceived = -1
        client.onScrollForSampling = { _, scrollY ->
            scrollCallbackInvoked = true
            scrollYReceived = scrollY
        }
    }

    private fun captureScrollListener(): View.OnScrollChangeListener {
        val captor = argumentCaptor<View.OnScrollChangeListener>()
        verify(mockWebView).setOnScrollChangeListener(captor.capture())
        return captor.firstValue
    }

    private fun fireScroll(scrollY: Int, listener: View.OnScrollChangeListener) {
        listener.onScrollChange(mockWebView, 0, scrollY, 0, scrollY - 10)
    }

    @Nested
    @DisplayName("Before first page load — scroll callback should NOT fire")
    inner class BeforePageLoad {

        @BeforeEach
        fun wireWebView() {
            client.setWebView(mockWebView)
        }

        @Test
        fun `scroll before onPageFinished does not invoke callback`() {
            val listener = captureScrollListener()
            fireScroll(100, listener)

            assert(!scrollCallbackInvoked) {
                "onScrollForSampling must NOT fire before first onPageFinished"
            }
        }

        @Test
        fun `multiple scrolls before onPageFinished do not invoke callback`() {
            val listener = captureScrollListener()

            fireScroll(50, listener)
            assert(!scrollCallbackInvoked)

            fireScroll(100, listener)
            assert(!scrollCallbackInvoked)

            fireScroll(200, listener)
            assert(!scrollCallbackInvoked)
        }
    }

    @Nested
    @DisplayName("After first page load — scroll callback should fire")
    inner class AfterPageLoad {

        @BeforeEach
        fun wireAndLoad() {
            client.setWebView(mockWebView)
            client.onPageFinished(mockWebView, "https://example.com/")
        }

        @Test
        fun `scroll after onPageFinished invokes callback`() {
            val listener = captureScrollListener()
            fireScroll(100, listener)

            assert(scrollCallbackInvoked) {
                "onScrollForSampling must fire after first onPageFinished"
            }
        }

        @Test
        fun `scroll Y is passed correctly to callback`() {
            val listener = captureScrollListener()
            fireScroll(42, listener)

            assert(scrollCallbackInvoked)
            assert(scrollYReceived == 42) {
                "scrollY must be 42 (got $scrollYReceived)"
            }
        }

        @Test
        fun `multiple scrolls after onPageFinished all invoke callback`() {
            val listener = captureScrollListener()

            fireScroll(10, listener)
            assert(scrollCallbackInvoked)
            assert(scrollYReceived == 10)

            scrollCallbackInvoked = false
            fireScroll(200, listener)
            assert(scrollCallbackInvoked)
            assert(scrollYReceived == 200)

            scrollCallbackInvoked = false
            fireScroll(0, listener)
            assert(scrollCallbackInvoked)
            assert(scrollYReceived == 0)
        }

        @Test
        fun `onPageCommitVisible after onPageFinished does not break scroll sampling`() {
            val listener = captureScrollListener()

            // Simulate SPA navigation via onPageCommitVisible
            client.onPageCommitVisible(mockWebView, "https://example.com/page2")

            fireScroll(50, listener)
            assert(scrollCallbackInvoked) {
                "onScrollForSampling must still fire after onPageCommitVisible"
            }
        }

        @Test
        fun `subsequent onPageFinished does not reset scroll guard`() {
            val listener = captureScrollListener()

            // Second page load (e.g., full navigation)
            client.onPageFinished(mockWebView, "https://example.com/page2")

            fireScroll(75, listener)
            assert(scrollCallbackInvoked) {
                "onScrollForSampling must fire after second onPageFinished"
            }
            assert(scrollYReceived == 75)
        }
    }

    @Nested
    @DisplayName("setWebView wires OnScrollChangeListener")
    inner class SetWebViewWiring {

        @Test
        fun `setWebView sets OnScrollChangeListener on the WebView`() {
            client.setWebView(mockWebView)
            verify(mockWebView).setOnScrollChangeListener(any())
        }

        @Test
        fun `scroll callback is null-tolerant after removal`() {
            client.setWebView(mockWebView)
            client.onPageFinished(mockWebView, "https://example.com/")

            // Remove the callback
            client.onScrollForSampling = null

            val listener = captureScrollListener()
            // Should not crash even if onScrollForSampling is null
            fireScroll(100, listener)
        }
    }
}
