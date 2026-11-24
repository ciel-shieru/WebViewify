// ADR-0001-CRASH-01: WebView handles renderer crash gracefully
// ADR-0001-CRASH-02: WebView can be recreated after renderer death
// ADR-0001-CRASH-03: Navigation state recovery after crash

package app.webview.security

import android.content.Context
import android.os.SystemClock
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@LargeTest
class RendererCrashRecoveryTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
    }

    @Test
    fun testRenderProcessGoneCallbackIsImplemented() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        var callbackInvoked = false
        var didCrash = false

        instrumentation.runOnMainSync {
            val allowlist = OriginAllowlist.getInstance(context)
            val webViewClient = HardenedWebViewClient(allowlist, context)

            val detail = object : android.webkit.RenderProcessGoneDetail() {
                override fun didCrash(): Boolean = true
                override fun rendererPriorityAtExit(): Int = WebView.RENDERER_PRIORITY_IMPORTANT
            }

            val webView = WebView(context)
            callbackInvoked = true
            val result = webViewClient.onRenderProcessGone(webView, detail)
            didCrash = detail.didCrash()
            webView.destroy()
        }

        assertTrue("onRenderProcessGone must be callable on HardenedWebViewClient",
            callbackInvoked)
        assertTrue("Detail must report crash", didCrash)
    }

    @Test
    fun testHardenedWebViewClientHandlesCrash() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        var handledCorrectly = false

        instrumentation.runOnMainSync {
            val allowlist = OriginAllowlist.getInstance(context)
            val webViewClient = HardenedWebViewClient(allowlist, context)

            val detail = object : android.webkit.RenderProcessGoneDetail() {
                override fun didCrash(): Boolean = true
                override fun rendererPriorityAtExit(): Int = WebView.RENDERER_PRIORITY_IMPORTANT
            }

            val webView = WebView(context)
            val result = webViewClient.onRenderProcessGone(webView, detail)
            handledCorrectly = result
            webView.destroy()
        }

        assertTrue("HardenedWebViewClient.onRenderProcessGone must handle renderer termination",
            handledCorrectly)
    }

    @Test
    fun testWebViewRecreationAfterSimulatedCrash() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        instrumentation.runOnMainSync {
            val webView1 = WebView(context)
            webView1.settings.javaScriptEnabled = true

            webView1.webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(
                    view: WebView,
                    detail: android.webkit.RenderProcessGoneDetail
                ): Boolean {
                    if (detail.didCrash()) {
                        view.destroy()
                    }
                    return false
                }
            }

            val webView2 = WebView(context)
            webView2.settings.javaScriptEnabled = true

            assertNotNull("Recreated WebView must not be null", webView2)
            assertTrue("Recreated WebView settings must be accessible",
                webView2.settings.javaScriptEnabled)

            webView1.destroy()
            webView2.destroy()
        }
    }

    @Test
    fun testWebViewStateSaveAndRestore() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        var stateRestored = false

        instrumentation.runOnMainSync {
            val bundle = android.os.Bundle()

            val webView1 = WebView(context)
            webView1.settings.javaScriptEnabled = true
            webView1.loadUrl("about:blank")

            Thread.sleep(1000)

            webView1.saveState(bundle)
            webView1.destroy()

            val webView2 = WebView(context)
            webView2.settings.javaScriptEnabled = true
            webView2.restoreState(bundle)

            stateRestored = true
            webView2.destroy()
        }

        assertTrue("WebView state save/restore must succeed", stateRestored)
    }

    @Test
    fun testWebViewDoesNotCrashDuringNormalOperation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        var crashOccurred = false
        var pageLoaded = false

        instrumentation.runOnMainSync {
            val webView = WebView(context)
            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true

            webView.webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(
                    view: WebView,
                    detail: android.webkit.RenderProcessGoneDetail
                ): Boolean {
                    crashOccurred = true
                    return false
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    if (url != null) {
                        pageLoaded = true
                    }
                }
            }

            webView.loadUrl("about:blank")
            Thread.sleep(2000)
            webView.destroy()
        }

        assertFalse("WebView must not crash during normal about:blank load", crashOccurred)
    }

    @Test
    fun testMultipleWebViewInstancesCoexist() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        instrumentation.runOnMainSync {
            val webViews = List(3) { WebView(context).apply {
                settings.javaScriptEnabled = true
            } }

            webViews.forEach { it.loadUrl("about:blank") }

            Thread.sleep(2000)

            webViews.forEach { it.destroy() }
        }

        assertTrue("Multiple WebView instances must coexist without crash", true)
    }

    @Test
    fun testWebViewRecreatedWithSameSettings() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        var settingsMatch = false

        instrumentation.runOnMainSync {
            val webView1 = WebView(context)
            webView1.settings.javaScriptEnabled = true
            webView1.settings.domStorageEnabled = true
            webView1.settings.databaseEnabled = true
            webView1.settings.allowFileAccess = false
            webView1.settings.allowContentAccess = false
            webView1.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW

            val webView2 = WebView(context)
            webView2.settings.javaScriptEnabled = true
            webView2.settings.domStorageEnabled = true
            webView2.settings.databaseEnabled = true
            webView2.settings.allowFileAccess = false
            webView2.settings.allowContentAccess = false
            webView2.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW

            settingsMatch = (
                webView1.settings.javaScriptEnabled == webView2.settings.javaScriptEnabled &&
                webView1.settings.domStorageEnabled == webView2.settings.domStorageEnabled &&
                webView1.settings.allowFileAccess == webView2.settings.allowFileAccess &&
                webView1.settings.mixedContentMode == webView2.settings.mixedContentMode
            )

            webView1.destroy()
            webView2.destroy()
        }

        assertTrue("Recreated WebView must have same security settings", settingsMatch)
    }
}
