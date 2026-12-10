package app.webview.security

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * F-22 per ADR-0018 — verify `HardenedWebViewClient.onReceivedError`
 * detects network-unavailable errors (HOST_LOOKUP, CONNECT, IO, TIMEOUT)
 * and forwards to the registered `onNetworkErrorCallback`. Errors that
 * are not network-unavailable (e.g. ERROR_BAD_URL) must NOT trigger the
 * callback so the offline screen is not over-eager.
 */
@DisplayName("HardenedWebViewClient — onReceivedError network detection (F-22)")
class HardenedWebViewClientNetworkErrorTest {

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
    private var networkErrorCallbackCount: Int = 0

    @BeforeEach
    fun setUp() {
        mockContext = mock()
        mockAllowlist = mock()
        mockWebView = mock()
        mockRequest = mock()
        whenever(mockRequest.url).thenReturn(Uri.parse("https://example.com/"))
        whenever(mockRequest.isForMainFrame).thenReturn(true)
        client = TestWebViewClient(mockAllowlist, mockContext)
        client.setWebView(mockWebView)
        networkErrorCallbackCount = 0
        client.setOnNetworkErrorCallback { networkErrorCallbackCount++ }
    }

    @AfterEach
    fun tearDown() {
        // no-op
    }

    private fun fireOnReceivedError(errorCode: Int) {
        val error = mock<WebResourceError>()
        whenever(error.errorCode).thenReturn(errorCode)
        client.onReceivedError(mockWebView, mockRequest, error)
    }

    @Nested
    @DisplayName("Network-unavailable error codes trigger the callback")
    inner class NetworkUnavailableTriggersCallback {

        @Test
        fun `ERROR_HOST_LOOKUP triggers onNetworkErrorCallback`() {
            fireOnReceivedError(WebViewClient.ERROR_HOST_LOOKUP)
            assert(networkErrorCallbackCount == 1) {
                "ERROR_HOST_LOOKUP must trigger onNetworkErrorCallback exactly once (got $networkErrorCallbackCount)"
            }
        }

        @Test
        fun `ERROR_CONNECT triggers onNetworkErrorCallback`() {
            fireOnReceivedError(WebViewClient.ERROR_CONNECT)
            assert(networkErrorCallbackCount == 1)
        }

        @Test
        fun `ERROR_IO triggers onNetworkErrorCallback`() {
            fireOnReceivedError(WebViewClient.ERROR_IO)
            assert(networkErrorCallbackCount == 1)
        }

        @Test
        fun `ERROR_TIMEOUT triggers onNetworkErrorCallback`() {
            fireOnReceivedError(WebViewClient.ERROR_TIMEOUT)
            assert(networkErrorCallbackCount == 1)
        }
    }

    @Nested
    @DisplayName("Non-network error codes do not trigger the callback")
    inner class NonNetworkDoesNotTrigger {

        @Test
        fun `ERROR_BAD_URL does NOT trigger onNetworkErrorCallback`() {
            fireOnReceivedError(WebViewClient.ERROR_BAD_URL)
            assert(networkErrorCallbackCount == 0) {
                "ERROR_BAD_URL must not trigger onNetworkErrorCallback (got $networkErrorCallbackCount)"
            }
        }

        @Test
        fun `ERROR_UNSUPPORTED_SCHEME does NOT trigger onNetworkErrorCallback`() {
            fireOnReceivedError(WebViewClient.ERROR_UNSUPPORTED_SCHEME)
            assert(networkErrorCallbackCount == 0)
        }

        @Test
        fun `ERROR_FILE_NOT_FOUND does NOT trigger onNetworkErrorCallback`() {
            fireOnReceivedError(WebViewClient.ERROR_FILE_NOT_FOUND)
            assert(networkErrorCallbackCount == 0)
        }

        @Test
        fun `ERROR_UNKNOWN does NOT trigger onNetworkErrorCallback`() {
            fireOnReceivedError(WebViewClient.ERROR_UNKNOWN)
            assert(networkErrorCallbackCount == 0)
        }
    }

    @Test
    fun `subresource network failure does not trigger offline callback`() {
        whenever(mockRequest.isForMainFrame).thenReturn(false)
        fireOnReceivedError(WebViewClient.ERROR_HOST_LOOKUP)
        assert(networkErrorCallbackCount == 0)
    }

    @Test
    fun `subresource HTTP failure does not change page state`() {
        whenever(mockRequest.isForMainFrame).thenReturn(false)
        val response = mock<android.webkit.WebResourceResponse>()
        var changes = 0
        client.setOnLoadingStateChanged { _, _ -> changes++ }
        client.onReceivedHttpError(mockWebView, mockRequest, response)
        assert(networkErrorCallbackCount == 0)
        assert(changes == 0)
    }

    @Test
    fun `main frame HTTP error leaves site response visible without offline callback`() {
        val response = mock<android.webkit.WebResourceResponse>()
        val url = mock<Uri>()
        whenever(url.toString()).thenReturn("https://example.com/")
        whenever(mockRequest.url).thenReturn(url)
        whenever(response.statusCode).thenReturn(404)
        var changes = 0
        client.setOnLoadingStateChanged { _, _ -> changes++ }
        client.onReceivedHttpError(mockWebView, mockRequest, response)
        assert(networkErrorCallbackCount == 0)
        assert(changes == 0)
    }

    @Nested
    @DisplayName("Callback unset")
    inner class CallbackUnset {

        @Test
        fun `null callback is tolerated (no NPE)`() {
            client.setOnNetworkErrorCallback { /* replaced below */ }
            // Replace with a no-op equivalent by re-creating the client.
            val noCallbackClient = TestWebViewClient(mockAllowlist, mockContext)
            noCallbackClient.setWebView(mockWebView)
            // do NOT call setOnNetworkErrorCallback
            val error = mock<WebResourceError>()
            whenever(error.errorCode).thenReturn(WebViewClient.ERROR_HOST_LOOKUP)
            noCallbackClient.onReceivedError(mockWebView, mockRequest, error)
        }
    }
}
