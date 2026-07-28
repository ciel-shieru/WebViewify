package app.webview.security

import android.webkit.WebView
import app.webview.WebViewHardening
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.MockedStatic
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.mock

/**
 * F-12 per ADR-0018 — verify `WebViewHardening.applyDebugSettings`
 * gates `WebView.setWebContentsDebuggingEnabled` to the explicit
 * `isDebug` argument. The release posture must be
 * `setWebContentsDebuggingEnabled(false)` so the gating is
 * deterministic and not reliant on the `WebView` default.
 *
 * The test mocks the static `WebView.setWebContentsDebuggingEnabled`
 * via mockito-core's `mockStatic`, then asserts the argument the
 * production helper forwards. Two cases:
 *  - `isDebug = true`  → forwards `true`
 *  - `isDebug = false` → forwards `false`
 *
 * The two future-safety helpers (`disableWebViewForNonWebViewProcess`
 * and `applyDataDirectorySuffix`) are documented to be called only
 * from a non-WebView process and are SDK-P+ guarded, so they are not
 * unit-tested here. The CI gate is the release build's
 * `setWebContentsDebuggingEnabled(false)` posture, which is asserted
 * by the two tests below.
 */
@DisplayName("WebViewHardening — audit F-12 (debugging gate)")
class WebViewDebuggingTest {

    private lateinit var mockWebView: WebView
    private var webViewStatic: MockedStatic<WebView>? = null

    @BeforeEach
    fun setUp() {
        mockWebView = mock()
        webViewStatic = mockStatic(WebView::class.java, org.mockito.Mockito.CALLS_REAL_METHODS)
    }

    @AfterEach
    fun tearDown() {
        webViewStatic?.close()
    }

    @Test
    fun `isDebug = true forwards setWebContentsDebuggingEnabled(true)`() {
        WebViewHardening.applyDebugSettings(mockWebView, true)
        webViewStatic!!.verify { WebView.setWebContentsDebuggingEnabled(true) }
    }

    @Test
    fun `isDebug = false forwards setWebContentsDebuggingEnabled(false)`() {
        WebViewHardening.applyDebugSettings(mockWebView, false)
        webViewStatic!!.verify { WebView.setWebContentsDebuggingEnabled(false) }
    }
}
