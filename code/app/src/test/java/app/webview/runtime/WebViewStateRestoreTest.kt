package app.webview.runtime

import android.os.Bundle
import app.webview.security.HardenedWebViewClient
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * F-31 / F-30 per ADR-0020 — compile-time guards for WebView state restore
 * and intent-naming cleanup.
 *
 * The state round-trip:
 *   - Save: MainActivity.onSaveInstanceState → webViewClient.saveState(outState)
 *           → webView?.saveState(outState) → WebView saves scroll, history, form-data.
 *   - Restore: MainActivity.onCreate(savedInstanceState) → webViewState.putAll(savedInstanceState)
 *             → AndroidView.factory → WebView.restoreState(webViewState)
 *
 * Android stubs (JVM unit tests) do not implement Bundle.size(), Bundle.containsKey(),
 * or WebView.restoreState(), so these tests use reflection to verify method signatures
 * rather than runtime behavior. The end-to-end wiring is validated by instrumentation
 * tests (`testStateRestoreAfterConfigChange`).
 */
@DisplayName("WebView state restore compile guards — audit F-31 (ADR-0020)")
class WebViewStateRestoreTest {

    @Test
    fun `HardenedWebViewClient saveState accepts a Bundle parameter`() {
        val saveStateMethod = HardenedWebViewClient::class.java.getDeclaredMethod(
            "saveState", Bundle::class.java
        )
        assertTrue(
            saveStateMethod.parameterTypes[0] === Bundle::class.java,
            "saveState must accept a Bundle parameter"
        )
    }

    @Test
    fun `WebView restoreState method signature is resolvable`() {
        val restoreStateMethod = android.webkit.WebView::class.java.getDeclaredMethod(
            "restoreState", Bundle::class.java
        )
        assertNotNull(
            restoreStateMethod,
            "WebView must declare restoreState(Bundle)"
        )
        assertTrue(
            restoreStateMethod.parameterTypes[0] === Bundle::class.java,
            "restoreState must accept a Bundle parameter"
        )
    }

    @Test
    fun `handleIntent method is removed (F-30 compile guard)`() {
        val method = try {
            MainActivity::class.java.getDeclaredMethod(
                "handleIntent", android.content.Intent::class.java
            )
        } catch (e: NoSuchMethodException) {
            null
        }
        assertTrue(
            method == null,
            "handleIntent(Intent) must NOT exist in MainActivity (replaced by loadStartUrl())"
        )
    }

    @Test
    fun `loadStartUrl method exists (F-30)`() {
        val method = MainActivity::class.java.getDeclaredMethod("loadStartUrl")
        assertTrue(
            method != null,
            "loadStartUrl() must exist in MainActivity"
        )
    }
}
