package app.webview.cookie

import android.webkit.CookieManager
import android.webkit.WebView
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify

/**
 * F-11 per ADR-0017 — verify CookiePolicy.applyDefaults honours the
 * WEBVIEW_ALLOW_THIRD_PARTY_COOKIES config value.
 *
 * Uses mockito-core's mockStatic to replace CookieManager.getInstance()
 * with a mock for the duration of each test (auto-closed via .use {}).
 */
@DisplayName("CookiePolicy — audit F-11")
class CookiePolicyTest {

    private lateinit var mockWebView: WebView
    private var mockCookieManager: CookieManager? = null
    private var staticMock: AutoCloseable? = null

    @BeforeEach
    fun setUp() {
        mockWebView = mock()
        mockCookieManager = mock()
        staticMock = mockStatic(CookieManager::class.java).also {
            it.`when`<CookieManager> { CookieManager.getInstance() }.thenReturn(mockCookieManager)
        }
    }

    @AfterEach
    fun tearDown() {
        staticMock?.close()
    }

    @Nested
    @DisplayName("allowThirdPartyCookies honouring")
    inner class ThirdPartyCookiesHonoured {

        @Test
        fun `applyDefaults calls setAcceptThirdPartyCookies with true when config is true`() {
            setConfigFlag("WEBVIEW_ALLOW_THIRD_PARTY_COOKIES", "true")
            val policy = CookiePolicy(mockWebView)
            policy.applyDefaults()
            verify(mockCookieManager!!).setAcceptThirdPartyCookies(mockWebView, true)
            verify(mockCookieManager!!).setAcceptCookie(true)
            verify(mockCookieManager!!).flush()
        }

        @Test
        fun `applyDefaults calls setAcceptThirdPartyCookies with false when config is false`() {
            setConfigFlag("WEBVIEW_ALLOW_THIRD_PARTY_COOKIES", "false")
            val policy = CookiePolicy(mockWebView)
            policy.applyDefaults()
            verify(mockCookieManager!!).setAcceptThirdPartyCookies(mockWebView, false)
        }

        @Test
        fun `applyDefaults defaults to false when config flag is absent`() {
            clearConfigFlag("WEBVIEW_ALLOW_THIRD_PARTY_COOKIES")
            val policy = CookiePolicy(mockWebView)
            policy.applyDefaults()
            verify(mockCookieManager!!).setAcceptThirdPartyCookies(mockWebView, false)
        }

        @Test
        fun `applyDefaults always calls setAcceptCookie true (first-party cookies allowed)`() {
            val policy = CookiePolicy(mockWebView)
            policy.applyDefaults()
            verify(mockCookieManager!!).setAcceptCookie(true)
        }
    }

    @Nested
    @DisplayName("no silent third-party cookies")
    inner class NoSilentThirdParty {

        @Test
        fun `first call to applyDefaults must use config value, not a hardcoded false`() {
            // Regression: pre-ADR-0017 the code hardcoded `false`. This test
            // makes the config-honouring behaviour explicit: if the config says
            // `true`, the call MUST be `(webView, true)`, not `(webView, false)`.
            setConfigFlag("WEBVIEW_ALLOW_THIRD_PARTY_COOKIES", "true")
            val policy = CookiePolicy(mockWebView)
            policy.applyDefaults()
            verify(mockCookieManager!!).setAcceptThirdPartyCookies(eq(mockWebView), any())
            verify(mockCookieManager!!, never()).setAcceptThirdPartyCookies(mockWebView, false)
        }
    }

    // ------------------------------------------------------------------
    // AppConfig reflection helpers — the ConfigLoader reflection path
    // (F-24) is being replaced; for now the test pokes the static
    // AppConfig object that the production code reads from.
    // ------------------------------------------------------------------

    private fun setConfigFlag(name: String, value: Any?) {
        val cls = Class.forName("app.webview.config.AppConfig")
        val instance = cls.getField("INSTANCE").get(null)
        val field = instance.javaClass.getDeclaredField(name)
        field.isAccessible = true
        field.set(instance, value)
    }

    private fun clearConfigFlag(name: String) {
        setConfigFlag(name, null)
    }
}
