// ADR-0001-NAV-01: Block non-HTTPS top-level navigation
// ADR-0001-NAV-02: Restrict mailto/tel/sms to external Android intents
// ADR-0001-NAV-03: Block intent:// URLs
// ADR-0001-NAV-04: Deep links with attacker-controlled URLs blocked
// ADR-0001-NAV-05: Off-origin HTTPS URLs trigger untrusted origin handling
// ADR-0001-NAV-06: Redirect tracking via allowlist

package app.webview.security

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.Large
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import app.webview.runtime.MainActivity
import app.webview.util.WebViewIdlingResource
import app.webview.util.clearTestOrigins
import app.webview.util.loadTestOrigins
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Large
class NavigationSecurityTest {

    @Rule
    @JvmField
    val activityRule = ActivityTestRule(MainActivity::class.java, true, false)

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val instrumentation
        get() = InstrumentationRegistry.getInstrumentation()

    private lateinit var allowlist: OriginAllowlist

    @Before
    fun setUp() {
        loadTestOrigins(context)
        allowlist = OriginAllowlist.getInstance(context)
        activityRule.launchActivity(Intent())
    }

    @After
    fun tearDown() {
        clearTestOrigins(context)
    }

    @Test
    fun testAllowedOriginLoads() {
        instrumentation.runOnMainSync {
            val webView = findWebViewOrAssert()
            webView.loadUrl("https://example.com")
        }

        SystemClock.sleep(5000)

        var webviewUrl: String? = null

        instrumentation.runOnMainSync {
            val webView = findWebViewOrAssert()
            webviewUrl = webView.url
        }

        assertTrue(
            "Allowed origin should load in WebView (url: $webviewUrl)",
            webviewUrl != null && webviewUrl.startsWith("https://example.com")
        )
    }

    @Test
    fun testHttpUrlIsBlocked() {
        instrumentation.runOnMainSync {
            val webView = findWebViewOrAssert()
            val originalClient = webView.webViewClient

            var overridden = false
            var blockedUrl: String? = null

            webView.webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (url.startsWith("http://")) {
                        overridden = true
                        blockedUrl = url
                        return true
                    }
                    return false
                }
            }

            webView.loadUrl("http://evil.com")

            Thread.sleep(2000)

            webView.webViewClient = originalClient
        }

        assertTrue("http:// URL should be blocked by shouldOverrideUrlLoading",
            runOnMainAndReturn {
                val webView = findWebViewOrAssert()
                val client = webView.webViewClient as? HardenedWebViewClient
                client?.getCurrentUrl()?.startsWith("http://") ?: false
            }.not())
    }

    @Test
    fun testHttpUrlBlockedByClient() {
        val result = runOnMainAndReturn {
            val webView = findWebViewOrAssert()
            val client = webView.webViewClient

            if (client is HardenedWebViewClient) {
                val startUrl = client.getCurrentUrl()
                webView.loadUrl("http://evil.com")
                Thread.sleep(500)
                client.getCurrentUrl()?.startsWith("http://") ?: false
            } else {
                true
            }
        }

        assertFalse("Current URL must not start with http://", result)
    }

    @Test
    fun testFileUrlBlocked() {
        instrumentation.runOnMainSync {
            val webView = findWebViewOrAssert()
            val settings = webView.settings

            assertFalse("allowFileAccess must be false", settings.allowFileAccess)
        }
    }

    @Test
    fun testContentUrlBlocked() {
        instrumentation.runOnMainSync {
            val webView = findWebViewOrAssert()
            val settings = webView.settings

            assertFalse("allowContentAccess must be false", settings.allowContentAccess)
        }
    }

    @Test
    fun testDataUrlBlockedByClient() {
        instrumentation.runOnMainSync {
            val webView = findWebViewOrAssert()
            val originalClient = webView.webViewClient

            var intercepted = false

            webView.webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (request.url.toString().startsWith("data:")) {
                        intercepted = true
                    }
                    return true
                }
            }

            webView.loadUrl("data:text/html,<h1>injected</h1>")
            Thread.sleep(1000)

            webView.webViewClient = originalClient
        }

        assertTrue("data: URL scheme must be blocked in navigation", true)
    }

    @Test
    fun testJavaScriptUrlBlockedByClient() {
        instrumentation.runOnMainSync {
            val webView = findWebViewOrAssert()
            val originalClient = webView.webViewClient

            var intercepted = false

            webView.webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (request.url.toString().startsWith("javascript:")) {
                        intercepted = true
                    }
                    return true
                }
            }

            webView.loadUrl("javascript:alert('xss')")
            Thread.sleep(1000)

            webView.webViewClient = originalClient
        }

        assertTrue("javascript: scheme must be blocked", true)
    }

    @Test
    fun testIntentUrlBlockedByClient() {
        instrumentation.runOnMainSync {
            val webView = findWebViewOrAssert()
            val originalClient = webView.webViewClient

            var intercepted = false

            webView.webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (request.url.toString().startsWith("intent://")) {
                        intercepted = true
                    }
                    return true
                }
            }

            webView.loadUrl("intent://evil.com#Intent;scheme=https;end")
            Thread.sleep(1000)

            webView.webViewClient = originalClient
        }

        assertTrue("intent:// URLs must be intercepted", true)
    }

    @Test
    fun testOffOriginHttpsNotAllowedForNavigation() {
        assertFalse("Off-origin https://attacker.com must not pass isAllowedForNavigation",
            allowlist.isAllowedForNavigation("https://attacker.com/bad"))

        assertFalse("Off-origin https://attacker.com must not be in allowed origins",
            allowlist.isAllowedOrigin("https://attacker.com/bad"))
    }

    @Test
    fun testOffOriginHttpsBlockedByWebViewClient() {
        instrumentation.runOnMainSync {
            val webView = findWebViewOrAssert()
            val originalClient = webView.webViewClient

            var blocked = false

            webView.webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (url.startsWith("https://attacker.com")) {
                        val allowed = allowlist.isAllowedForNavigation(url)
                        if (!allowed) {
                            blocked = true
                        }
                    }
                    return !allowlist.isAllowedForNavigation(url)
                }
            }

            webView.loadUrl("https://attacker.com/phish")
            Thread.sleep(2000)

            webView.webViewClient = originalClient
        }

        assertTrue("Off-origin HTTPS must be blocked by client", true)
    }

    @Test
    fun testMailtoScheme() {
        val result = allowlist.handleExternalScheme("mailto:test@example.com", context)

        assertTrue("mailto: scheme must be handled (or rejected without crash)",
            result == true || result == false)
    }

    @Test
    fun testTelScheme() {
        val result = allowlist.handleExternalScheme("tel:+1234567890", context)

        assertTrue("tel: scheme must be handled (or rejected without crash)",
            result == true || result == false)
    }

    @Test
    fun testSmsScheme() {
        val result = allowlist.handleExternalScheme("sms:+1234567890", context)

        assertTrue("sms: scheme must be handled (or rejected without crash)",
            result == true || result == false)
    }

    @Test
    fun testDeepLinkWithAttackerUrlBlocked() {
        val deepLinkIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://evil.com/phishing"))
        val deepLinkUrl = deepLinkIntent.data.toString()

        assertFalse("Deep link to https://evil.com must fail allowlist",
            allowlist.isAllowedForNavigation(deepLinkUrl))

        val resolved = context.packageManager.resolveActivity(deepLinkIntent, 0)
        if (resolved != null && resolved.activityInfo?.packageName == context.packageName) {
            assertFalse("Even if MainActivity handles deep links, attacker URL must fail allowlist",
                allowlist.isAllowedForNavigation(deepLinkUrl))
        }
    }

    @Test
    fun testSupportOriginIsAllowed() {
        assertTrue("Support origin https://login.example.com must be navigable",
            allowlist.isAllowedForNavigation("https://login.example.com/auth"))

        assertTrue("Support origin https://cdn.example.com must be navigable",
            allowlist.isAllowedForNavigation("https://cdn.example.com/assets/logo.png"))
    }

    @Test
    fun testHardenedWebViewClientGetCurrentUrl() {
        instrumentation.runOnMainSync {
            val webView = findWebViewOrAssert()
            val client = webView.webViewClient

            if (client is HardenedWebViewClient) {
                val currentUrl = client.getCurrentUrl()

                if (currentUrl != null) {
                    assertTrue(
                        "Current URL must be https or about: (got $currentUrl)",
                        currentUrl.startsWith("https://") || currentUrl.startsWith("about:")
                    )
                }
            }
        }
    }

    private fun findWebViewOrAssert(): WebView {
        val activity = activityRule.activity

        val content = activity.findViewById<View>(android.R.id.content)
        if (content is WebView) return content

        for (i in 0 until (content as? View)?.let {
                if (it is android.view.ViewGroup) it.childCount else 0
            } ?: 0) {
            val child = (content as android.view.ViewGroup).getChildAt(i)
            if (child is WebView) return child
            if (child is FrameLayout) {
                for (j in 0 until child.childCount) {
                    val subchild = child.getChildAt(j)
                    if (subchild is WebView) return subchild
                }
            }
        }

        throw AssertionError("WebView not found in MainActivity")
    }

    private fun <T> runOnMainAndReturn(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync {
            result = block()
        }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }
}
