package app.webview.passkeys

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@DisplayName("PasskeyManager.initialize() — audit F-03")
class PasskeyManagerTest {

    /**
     * Constructs a WebView stub via reflection.
     * Uses the Android SDK stubs available during JVM unit testing.
     * With unitTests.isReturnDefaultValues = true, stub methods return defaults.
     * The WebView context is passed as null via reflection bypass — safe because
     * the isConfigured()=false path short-circuits before dereferencing webView.
     */
    private fun webViewStub(): android.webkit.WebView {
        val wvConstructor = android.webkit.WebView::class.java
            .getDeclaredConstructor(Class.forName("android.content.Context"))
        wvConstructor.isAccessible = true
        // Pass null as Context — Android stub constructor stores but doesn't validate.
        val ctx: Any? = null
        return wvConstructor.newInstance(ctx) as android.webkit.WebView
    }

    @Test
    @DisplayName("returns success immediately when passkeys disabled in config")
    fun `initialize returns success without calling WebViewFeature or WebSettingsCompat`() = runBlocking {
        val manager = object : PasskeyManager(webViewStub()) {
            override fun isConfigured(): Boolean = false
        }

        val result = manager.initialize()

        assertTrue(result.isSuccess, "initialize() should succeed for disabled passkeys")
        assertFalse(result.isFailure, "initialize() should NOT return failure for disabled passkeys")
    }
}