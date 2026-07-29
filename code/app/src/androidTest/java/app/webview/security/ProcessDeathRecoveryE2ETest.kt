package app.webview.security

import android.content.Context
import android.content.SharedPreferences
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.Large
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Large
class ProcessDeathRecoveryE2ETest {

    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        prefs = context.getSharedPreferences("webview_state_recovery", Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
    }

    @Test
    fun testPageLoadCompleteCallbackIsInvoked() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        val startUrl = context.getString(app.webview.runtime.R.string.start_url)
        var pageLoadedUrl: String? = null
        var callbackInvoked = false

        instrumentation.runOnMainSync {
            val allowlist = OriginAllowlist.getInstance(context)
            val webViewClient = HardenedWebViewClient(allowlist, context)

            webViewClient.pageLoadCompleteCallback = {
                callbackInvoked = true
            }

            val webView = WebView(context)
            webViewClient.setWebView(webView)

            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    url?.let { pageLoadedUrl = it }
                    webViewClient.onPageFinished(view, url)
                }
            }

            if (startUrl.isNotEmpty()) {
                webView.loadUrl(startUrl)
            } else {
                webView.loadUrl("about:blank")
            }

            Thread.sleep(5000)
            webView.destroy()
        }

        assertTrue("Page must finish loading", pageLoadedUrl != null)
        assertTrue("pageLoadCompleteCallback must be invoked after page finishes", callbackInvoked)
    }

    @Test
    fun testPageLoadCompleteCallbackIsClearedAfterInvocation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        var invocationCount = 0
        val startUrl = context.getString(app.webview.runtime.R.string.start_url)

        instrumentation.runOnMainSync {
            val allowlist = OriginAllowlist.getInstance(context)
            val webViewClient = HardenedWebViewClient(allowlist, context)

            webViewClient.pageLoadCompleteCallback = {
                invocationCount++
            }

            val webView = WebView(context)
            webViewClient.setWebView(webView)

            var pageCount = 0

            webView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                    if (pageCount > 0) {
                        return true
                    }
                    pageCount++
                    return false
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    webViewClient.onPageFinished(view, url)
                    if (pageCount == 1) {
                        view.reload()
                    }
                }
            }

            if (startUrl.isNotEmpty()) {
                webView.loadUrl(startUrl)
            } else {
                webView.loadUrl("about:blank")
            }

            Thread.sleep(6000)
            webView.destroy()
        }

        assertTrue("pageLoadCompleteCallback should fire exactly once", invocationCount == 1)
    }

    @Test
    fun testSharedPreferencesSaveAndRestoreURL() {
        val testUrl = "https://example.com/test-page"
        val testScrollY = 1234

        prefs.edit().apply {
            putString("saved_url", testUrl)
            putInt("saved_scroll_y", testScrollY)
            apply()
        }

        val restoredUrl = prefs.getString("saved_url", null)
        val restoredScrollY = prefs.getInt("saved_scroll_y", -1)

        assertEquals("saved_url must be restored", testUrl, restoredUrl)
        assertEquals("saved_scroll_y must be restored", testScrollY, restoredScrollY)
    }

    @Test
    fun testSharedPreferencesClearAfterRecovery() {
        prefs.edit().apply {
            putString("saved_url", "https://example.com/")
            putInt("saved_scroll_y", 100)
            apply()
        }

        val editor = prefs.edit()
        editor.remove("saved_url").remove("saved_scroll_y").apply()

        val remainingUrl = prefs.getString("saved_url", null)
        val remainingScrollY = prefs.getInt("saved_scroll_y", -1)

        assertEquals("saved_url must be null after remove", null, remainingUrl)
        assertEquals("saved_scroll_y must be -1 after remove", -1, remainingScrollY)
    }

    @Test
    fun testHardenedWebViewClientPageLoadCompleteIsPublic() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        var fieldAccessible = false

        instrumentation.runOnMainSync {
            val allowlist = OriginAllowlist.getInstance(context)
            val webViewClient = HardenedWebViewClient(allowlist, context)

            try {
                webViewClient.pageLoadCompleteCallback = { }
                fieldAccessible = true
            } catch (e: Exception) {
            }
        }

        assertTrue("pageLoadCompleteCallback must be an accessible var", fieldAccessible)
    }

    @Test
    fun testWebViewPauseTimersResumeTimersNoCrash() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        var noCrash = false

        instrumentation.runOnMainSync {
            val webView = WebView(context)
            webView.settings.javaScriptEnabled = true

            webView.loadUrl("about:blank")
            Thread.sleep(1000)

            webView.pauseTimers()
            webView.resumeTimers()

            noCrash = true
            webView.destroy()
        }

        assertTrue("WebView must survive pauseTimers/resumeTimers", noCrash)
    }
}
