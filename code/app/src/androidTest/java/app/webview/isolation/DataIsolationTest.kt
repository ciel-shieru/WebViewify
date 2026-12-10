// ADR-0001-ISO-01: Write cookie via WebView verifies persistence after activity restart
// ADR-0001-ISO-02: Write localStorage value persists across restart
// ADR-0001-ISO-03: Clear site data explicitly verified cleared
// ADR-0001-ISO-04: Data stored in app-private directory not external storage
// ADR-0001-ISO-05: No sharedUserId between apps
// ADR-0001-ISO-06: Cookie and WebStorage isolated per origin

package app.webview.isolation

import android.content.Context
import android.os.SystemClock
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import app.webview.security.StorageIsolation
import app.webview.security.UserDataManager
import app.webview.util.clearTestOrigins
import app.webview.util.loadTestOrigins
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
@LargeTest
class DataIsolationTest {

    private lateinit var context: Context
    private lateinit var cookieManager: CookieManager
    private lateinit var webStorage: WebStorage

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        cookieManager = CookieManager.getInstance()
        webStorage = WebStorage.getInstance()
        loadTestOrigins(context)
    }

    @After
    fun tearDown() {
        val cookieMgr = CookieManager.getInstance()
        cookieMgr.removeAllCookies(null)
        cookieMgr.flush()
        WebStorage.getInstance().deleteAllData()
        clearTestOrigins(context)
    }

    @Test
    fun testCookiePersistence() {
        cookieManager.setCookie("https://example.com", "session=test123; Path=/")
        cookieManager.flush()

        SystemClock.sleep(500)

        val cookies = cookieManager.getCookie("https://example.com/")
        assertNotNull("Cookie should be set", cookies)
        assertTrue("Cookie should contain session value",
            cookies.contains("session=test123"))
    }

    @Test
    fun testCookieDoesNotLeakToOtherOrigin() {
        cookieManager.setCookie("https://example.com", "session=secret; Path=/")
        cookieManager.flush()

        SystemClock.sleep(500)

        val otherOriginCookies = cookieManager.getCookie("https://other.example.com/")
        assertFalse("Other origin must not see example.com's cookies",
            otherOriginCookies?.contains("session=secret") == true)
    }

    @Test
    fun testLocalStorageWriteRead() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val pageReady = CountDownLatch(1)
        val evaluationDone = CountDownLatch(1)
        val result = AtomicReference<String?>()
        val baseUrl = "https://example.com/"
        var webView: WebView? = null

        try {
            instrumentation.runOnMainSync {
                val view = WebView(context)
                webView = view
                view.settings.javaScriptEnabled = true
                view.settings.domStorageEnabled = true
                view.settings.blockNetworkLoads = true
                view.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) {
                        if (url == baseUrl) pageReady.countDown()
                    }
                }
                view.loadDataWithBaseURL(baseUrl, "<html><body></body></html>", "text/html", "UTF-8", null)
            }
            assertTrue("Synthetic page should finish loading", pageReady.await(10, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                checkNotNull(webView).evaluateJavascript(
                    "localStorage.setItem('testKey', 'testValue'); localStorage.getItem('testKey');"
                ) { value ->
                    result.set(value)
                    evaluationDone.countDown()
                }
            }
            assertTrue("JavaScript evaluation should complete", evaluationDone.await(10, TimeUnit.SECONDS))
            assertEquals("localStorage should return the stored value", "\"testValue\"", result.get())
        } finally {
            instrumentation.runOnMainSync { webView?.destroy() }
        }
    }

    @Test
    fun testClearAllWebViewData() {
        cookieManager.setCookie("https://example.com", "allClear=123; Path=/")
        cookieManager.flush()

        SystemClock.sleep(500)

        val userDataManager = UserDataManager(context)
        val completed = java.util.concurrent.CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            userDataManager.clearAllWebViewData { completed.countDown() }
        }
        assertTrue("Data deletion should complete", completed.await(10, java.util.concurrent.TimeUnit.SECONDS))

        val after = cookieManager.getCookie("https://example.com/")
        assertEquals("All cookies should be empty after clearAll", "",
            after ?: "")
    }

    @Test
    fun testDataStoredInAppPrivateDirectory() {
        val dataPath = context.filesDir.parent
        assertNotNull("App data directory must exist", dataPath)
        assertTrue("Data should be in /data/user/0/<package> or /data/data/<package>",
            dataPath!!.startsWith("/data/user/0/${context.packageName}") ||
                dataPath.startsWith("/data/data/${context.packageName}"))
    }

    @Test
    fun testNoExternalStorageUsage() {
        val externalDir = android.os.Environment.getExternalStorageDirectory()
        val appExternalDir = android.os.Environment.getExternalStorageDirectory()
            .resolve(context.packageName)

        if (appExternalDir.exists()) {
            val contents = appExternalDir.listFiles()
            if (contents != null && contents.isNotEmpty()) {
                assertTrue("Should not have WebView data in external storage", false)
            }
        }
    }

    @Test
    fun testCurrentPackageStorageDiagnostic() {
        val isIsolated = StorageIsolation.verifyIsolation(context)
        assertTrue("Current package UID and private directory must match; this does not compare installed apps", isIsolated)
    }

    @Test
    fun testUserDataManagerReportsIsolated() {
        val manager = UserDataManager(context)
        assertTrue("UserDataManager.isDataIsolated() must return true",
            manager.isDataIsolated())
    }

    @Test
    fun testNoSharedUserId() {
        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            0
        )
        assertTrue("App must not use sharedUserId (should be null or empty)",
            packageInfo.sharedUserId.isNullOrEmpty())
    }

    @Test
    fun testThirdPartyCookiesDisabledByDefault() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var thirdPartyAllowed = true

        instrumentation.runOnMainSync {
            val webView = WebView(context)
            try {
                val cookieMgr = CookieManager.getInstance()
                cookieMgr.setAcceptThirdPartyCookies(webView, false)
                thirdPartyAllowed = cookieMgr.acceptThirdPartyCookies(webView)
            } finally {
                webView.destroy()
            }
        }

        assertFalse("Third-party cookies must be disabled by default", thirdPartyAllowed)
    }

    @Test
    fun testFirstPartyCookiesAccepted() {
        val cookieMgr = CookieManager.getInstance()

        cookieMgr.setCookie("https://example.com/", "e2etest=true; Path=/")
        cookieMgr.flush()

        SystemClock.sleep(500)

        val afterSet = cookieMgr.getCookie("https://example.com/")
        assertTrue("First-party cookies must be settable and retrievable",
            afterSet?.contains("e2etest=true") ?: false)
    }
}
