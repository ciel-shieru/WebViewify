package app.webview.security

import android.content.Context
import android.net.Uri
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.*
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertNull

@DisplayName("UrlPolicy (HardenedWebViewClient URL policy)")
class UrlPolicyTest {

    private lateinit var mockContext: Context
    private lateinit var mockAllowlist: OriginAllowlist
    private lateinit var client: HardenedWebViewClient

    open class TestWebViewClient(
        allowlist: OriginAllowlist,
        ctx: Context
    ) : HardenedWebViewClient(allowlist, ctx) {
        override fun showBlockedMessage(view: android.webkit.WebView, url: String) {
            // no-op - avoid Snackbar requirements
        }
    }

    @BeforeEach
    fun setUp() {
        mockContext = mock()
        mockAllowlist = mock()
        client = TestWebViewClient(mockAllowlist, mockContext)
        clearInvocations(mockAllowlist)
        clearInvocations(mockContext)
    }

    private fun mockRequest(url: String, isMainFrame: Boolean = true): android.webkit.WebResourceRequest {
        val mockUri: Uri = mock()
        whenever(mockUri.toString()).thenReturn(url)
        val request: android.webkit.WebResourceRequest = mock()
        doReturn(mockUri).whenever(request).url
        whenever(request.isForMainFrame).thenReturn(isMainFrame)
        return request
    }

    @Nested
    @DisplayName("Allowed origins pass navigation")
    inner class AllowedOriginsPass {

        @Test
        fun `allowed HTTPS origin returns false WebView handles it`() {
            val request = mockRequest("https://example.com/")
            whenever(mockAllowlist.isAllowedForNavigation("https://example.com/")).thenReturn(true)

            val result = client.shouldOverrideUrlLoading(mock(), request)
            assertFalse(result, "Allowed origin should not be overridden")
        }

        @Test
        fun `about blank returns false WebView handles it`() {
            val request = mockRequest("about:blank")

            val result = client.shouldOverrideUrlLoading(mock(), request)
            assertFalse(result, "about:blank should not be overridden")
        }
    }

    @Nested
    @DisplayName("Blocked schemes are rejected")
    inner class BlockedSchemes {

        @ParameterizedTest(name = "blocked scheme test {index}: {0}")
        @ValueSource(strings = [
            "http://example.com/",
            "file:///etc/passwd",
            "content://com.provider/data",
            "data:text/html,<h1>hi</h1>",
            "javascript:alert(1)",
        ])
        fun `always blocked schemes return true override blocked`(url: String) {
            val request = mockRequest(url)

            val result = client.shouldOverrideUrlLoading(mock(), request)
            assertTrue(result, "'$url' should be blocked (override) and return true")
        }

        @Test
        fun `intent URL is blocked`() {
            val request = mockRequest("intent://example.com#Intent;scheme=https;end")

            val result = client.shouldOverrideUrlLoading(mock(), request)
            assertTrue(result, "intent URLs should be blocked")
        }
    }

    @Nested
    @DisplayName("External schemes routing")
    inner class ExternalSchemes {

        @Test
        fun `mailto scheme routes to Android intent`() {
            val request = mockRequest("mailto:test@example.com")
            whenever(mockAllowlist.handleExternalScheme("mailto:test@example.com", mockContext)).thenReturn(true)

            val result = client.shouldOverrideUrlLoading(mock(), request)
            assertTrue(result, "mailto should be handled and return true")
            verify(mockAllowlist).handleExternalScheme("mailto:test@example.com", mockContext)
        }

        @Test
        fun `tel scheme routes to Android intent`() {
            val request = mockRequest("tel:+1234567890")
            whenever(mockAllowlist.handleExternalScheme("tel:+1234567890", mockContext)).thenReturn(true)

            val result = client.shouldOverrideUrlLoading(mock(), request)
            assertTrue(result, "tel should be handled and return true")
            verify(mockAllowlist).handleExternalScheme("tel:+1234567890", mockContext)
        }

        @Test
        fun `sms scheme routes to Android intent`() {
            val request = mockRequest("sms:1234567890")
            whenever(mockAllowlist.handleExternalScheme("sms:1234567890", mockContext)).thenReturn(true)

            val result = client.shouldOverrideUrlLoading(mock(), request)
            assertTrue(result, "sms should be handled and return true")
            verify(mockAllowlist).handleExternalScheme("sms:1234567890", mockContext)
        }

        @Test
        fun `external scheme failure shows blocked message`() {
            val mockView: android.webkit.WebView = mock()
            val request = mockRequest("mailto:test@example.com")
            whenever(mockAllowlist.handleExternalScheme("mailto:test@example.com", mockContext)).thenReturn(false)

            val result = client.shouldOverrideUrlLoading(mockView, request)
            assertTrue(result, "Failed external scheme should return true (blocked)")
        }
    }

    @Nested
    @DisplayName("Untrusted origin handling")
    inner class UntrustedOrigin {

        @Test
        fun `untrusted HTTPS origin is blocked`() {
            val request = mockRequest("https://untrusted.com/")
            whenever(mockAllowlist.isAllowedForNavigation("https://untrusted.com/")).thenReturn(false)
            whenever(mockAllowlist.handleExternalScheme("https://untrusted.com/", mockContext)).thenReturn(false)

            val result = client.shouldOverrideUrlLoading(mock(), request)
            assertTrue(result, "Untrusted origin should be blocked")
        }
    }

    @Nested
    @DisplayName("Frame targeting")
    inner class FrameTargeting {

        @Test
        fun `non-main-frame untrusted https is blocked`() {
            val request = mockRequest("https://any-origin.com/iframe", isMainFrame = false)
            whenever(mockAllowlist.isAllowedForNavigation("https://any-origin.com/iframe")).thenReturn(false)

            val result = client.shouldOverrideUrlLoading(mock(), request)
            assertTrue(result, "Non-main-frame untrusted https should be blocked")
        }

        @Test
        fun `non-main-frame allowed https origin loads`() {
            val request = mockRequest("https://allowed.example.com/iframe", isMainFrame = false)
            whenever(mockAllowlist.isAllowedForNavigation("https://allowed.example.com/iframe")).thenReturn(true)

            val result = client.shouldOverrideUrlLoading(mock(), request)
            assertFalse(result, "Non-main-frame allowed https should load in WebView")
        }

        @Test
        fun `non-main-frame blocked scheme is still blocked`() {
            val request = mockRequest("javascript:alert(1)", isMainFrame = false)

            val result = client.shouldOverrideUrlLoading(mock(), request)
            assertTrue(result, "Blocked schemes should be blocked even in non-main frames")
        }
    }

    @Nested
    @DisplayName("getCurrentUrl tracking")
    inner class CurrentUrlTracking {

        @Test
        fun `getCurrentUrl returns null initially`() {
            assertNull(client.getCurrentUrl())
        }

        @Test
        fun `onPageStarted updates currentUrl`() {
            client.onPageStarted(mock(), "https://example.com/page", null)
            assertEquals("https://example.com/page", client.getCurrentUrl())
        }

        @Test
        fun `onPageFinished updates currentUrl`() {
            client.onPageFinished(mock(), "https://example.com/finished")
            assertEquals("https://example.com/finished", client.getCurrentUrl())
        }

        @Test
        fun `null url in onPageStarted does not update currentUrl`() {
            client.onPageStarted(mock(), null, null)
            assertNull(client.getCurrentUrl())
        }

        @Test
        fun `null url in onPageFinished does not update currentUrl`() {
            client.onPageFinished(mock(), null)
            assertNull(client.getCurrentUrl())
        }
    }

    @Nested
    @DisplayName("SSL error handling")
    inner class SslError {

        @Test
        fun `SSL error calls cancel on handler`() {
            val handler: android.webkit.SslErrorHandler = mock()
            val error: android.net.http.SslError = mock()
            whenever(error.primaryError).thenReturn(1)
            whenever(error.url).thenReturn("https://badcert.com/")

            client.onReceivedSslError(mock(), handler, error)
            verify(handler).cancel()
            verify(handler, never()).proceed()
        }
    }

    @Nested
    @DisplayName("HTTP auth handling")
    inner class HttpAuth {

        @Test
        fun `HTTP auth request is cancelled`() {
            val handler: android.webkit.HttpAuthHandler = mock()
            client.onReceivedHttpAuthRequest(mock(), handler, "example.com", "realm")
            verify(handler).cancel()
        }
    }

    @Nested
    @DisplayName("Deprecated shouldOverrideUrlLoading")
    inner class DeprecatedOverride {

        @Test
        fun `deprecated method blocks http`() {
            val result = client.shouldOverrideUrlLoading(mock(), "http://example.com/")
            assertTrue(result, "Deprecated method should also block http")
        }

        @Test
        fun `deprecated method allows about blank`() {
            val result = client.shouldOverrideUrlLoading(mock(), "about:blank")
            assertFalse(result, "Deprecated method should allow about:blank")
        }

        @Test
        fun `deprecated method blocks intent URLs`() {
            val result = client.shouldOverrideUrlLoading(mock(), "intent://x#Intent;end")
            assertTrue(result, "Deprecated method should block intent URLs")
        }

        @Test
        fun `deprecated method allows allowed HTTPS`() {
            whenever(mockAllowlist.isAllowedForNavigation("https://example.com/")).thenReturn(true)
            val result = client.shouldOverrideUrlLoading(mock(), "https://example.com/")
            assertFalse(result, "Deprecated method should allow allowed HTTPS")
        }
    }

    private fun assertEquals(expected: String?, actual: String?) {
        kotlin.test.assertEquals(expected, actual)
    }
}
