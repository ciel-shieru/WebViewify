// ADR-0001-HARD-01: javaScriptCanOpenWindowsAutomatically = false
// ADR-0001-HARD-02: setSupportMultipleWindows = false
// ADR-0001-HARD-03: allowFileAccess = false
// ADR-0001-HARD-04: allowContentAccess = false
// ADR-0001-HARD-05: mixedContentMode = NEVER_ALLOW
// ADR-0001-HARD-06: Third-party cookies = false
// ADR-0001-HARD-07: allowFileAccessFromFileURLs = false
// ADR-0001-HARD-08: allowUniversalAccessFromFileURLs = false
// ADR-0001-HARD-09: mediaPlaybackRequiresUserGesture = true
// ADR-0001-HARD-10: domStorageEnabled = true

package app.webview.security

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import app.webview.WebViewHardening
import app.webview.cookie.CookiePolicy
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@LargeTest
class WebViewHardeningTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
    }

    @Test
    fun testJavaScriptCanOpenWindowsAutomaticallyIsFalse() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var result = true

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            result = webView.settings.javaScriptCanOpenWindowsAutomatically
        }

        assertFalse("javaScriptCanOpenWindowsAutomatically must be false", result)
    }

    @Test
    fun testSupportMultipleWindowsIsFalse() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var result = true

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            result = webView.settings.supportMultipleWindows()
        }

        assertFalse("supportMultipleWindows must be false", result)
    }

    @Test
    fun testAllowFileAccessIsFalse() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var result = true

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            result = webView.settings.allowFileAccess
        }

        assertFalse("allowFileAccess must be false", result)
    }

    @Test
    fun testAllowContentAccessIsFalse() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var result = true

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            result = webView.settings.allowContentAccess
        }

        assertFalse("allowContentAccess must be false", result)
    }

    @Test
    fun testMixedContentModeNeverAllow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            mixedContentMode = webView.settings.mixedContentMode
        }

        assertEquals("mixedContentMode must be MIXED_CONTENT_NEVER_ALLOW",
            WebSettings.MIXED_CONTENT_NEVER_ALLOW, mixedContentMode)
    }

    @Test
    fun testAllowFileAccessFromFileURLsIsFalse() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var result = true

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            result = webView.settings.allowFileAccessFromFileURLs
        }

        assertFalse("allowFileAccessFromFileURLs must be false", result)
    }

    @Test
    fun testAllowUniversalAccessFromFileURLsIsFalse() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var result = true

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            result = webView.settings.allowUniversalAccessFromFileURLs
        }

        assertFalse("allowUniversalAccessFromFileURLs must be false", result)
    }

    @Test
    fun testMediaPlaybackRequiresUserGesture() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var result = false

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            result = webView.settings.mediaPlaybackRequiresUserGesture
        }

        assertTrue("mediaPlaybackRequiresUserGesture must be true", result)
    }

    @Test
    fun testDomStorageEnabled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var result = false

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            result = webView.settings.domStorageEnabled
        }

        assertTrue("domStorageEnabled must be true for local storage persistence", result)
    }

    @Test
    fun testJavaScriptEnabled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var result = false

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            result = webView.settings.javaScriptEnabled
        }

        assertTrue("JavaScript must be enabled by default for website compatibility", result)
    }

    @Test
    fun testDatabaseEnabled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var result = false

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            result = webView.settings.databaseEnabled
        }

        assertFalse("Legacy WebSQL must be disabled by default", result)
    }

    @Test
    fun testCacheModeIsLOAD_DEFAULT() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var cacheMode = 0

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            cacheMode = webView.settings.cacheMode
        }

        assertEquals("cacheMode must be LOAD_DEFAULT",
            WebSettings.LOAD_DEFAULT, cacheMode)
    }

    @Test
    fun testThirdPartyCookiesDisabled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var thirdPartyAllowed = true

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            val cookieMgr = CookieManager.getInstance()
            CookiePolicy(webView).applyDefaults()
            thirdPartyAllowed = cookieMgr.acceptThirdPartyCookies(webView)
        }

        assertFalse("Third-party cookies must be disabled (setAcceptThirdPartyCookies= false)",
            thirdPartyAllowed)
    }

    @Test
    fun testUserAgentDefaultIsWebViewNotCustom() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var userAgent = ""

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            userAgent = webView.settings.userAgentString
        }

        assertTrue("User agent must be the default WebView agent (no custom tokens)",
            userAgent.isNotEmpty() && !userAgent.contains("WebViewify"))
    }

    @Test
    fun testHardwareAccelerationIsEnabled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var layerType = View.LAYER_TYPE_NONE

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            layerType = webView.layerType
        }

        assertEquals("WebView must use LAYER_TYPE_HARDWARE",
            View.LAYER_TYPE_HARDWARE, layerType)
    }

    @Test
    fun testRendererPriorityIsImportant() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var rendererPriority = WebView.RENDERER_PRIORITY_BOUND

        instrumentation.runOnMainSync {
            val webView = WebView(context).also(WebViewHardening::applyHardening)
            rendererPriority = webView.rendererRequestedPriority
        }

        assertEquals("Renderer priority must be RENDERER_PRIORITY_IMPORTANT",
            WebView.RENDERER_PRIORITY_IMPORTANT, rendererPriority)
    }
}
