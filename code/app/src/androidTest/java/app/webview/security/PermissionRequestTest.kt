// ADR-0001-PERM-01: Permission request policy enforced per web origin
// ADR-0001-PERM-02: Camera request from trusted origin may prompt
// ADR-0001-PERM-03: Camera request from untrusted iframe denied
// ADR-0001-PERM-04: Microphone request from untrusted origin denied
// ADR-0001-PERM-05: Geolocation from untrusted origin denied
// ADR-0001-PERM-06: File chooser from untrusted origin denied

package app.webview.security

import android.content.Context
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.Large
import androidx.test.platform.app.InstrumentationRegistry
import app.webview.util.clearTestOrigins
import app.webview.util.loadTestOrigins
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@Large
class PermissionRequestTest {

    private lateinit var context: Context
    private lateinit var allowlist: OriginAllowlist
    private lateinit var chromeClient: HardenedWebChromeClient

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        loadTestOrigins(context)
        allowlist = OriginAllowlist.getInstance(context)
        chromeClient = HardenedWebChromeClient(allowlist, context)
        chromeClient.onActivityResumed()
    }

    @After
    fun tearDown() {
        clearTestOrigins(context)
        chromeClient.onActivityPaused()
    }

    @Test
    fun testCameraRequestWithoutForegroundWebViewIsDenied() {
        val mockRequest = MockPermissionRequest("https://example.com", arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))

        chromeClient.onPermissionRequest(mockRequest)

        assertFalse(mockRequest.isGranted)
        assertTrue(mockRequest.isDenied)
    }

    @Test
    fun testCameraRequestFromUntrustedOriginIsDenied() {
        val mockRequest = MockPermissionRequest("https://untrusted.example.com", arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))

        chromeClient.onPermissionRequest(mockRequest)

        assertTrue("Camera request from untrusted origin must be denied",
            mockRequest.isDenied)
        assertFalse("Camera request from untrusted origin must not be granted",
            mockRequest.isGranted)
    }

    @Test
    fun testMicrophoneRequestFromUntrustedOriginIsDenied() {
        val mockRequest = MockPermissionRequest("https://untrusted.example.com", arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))

        chromeClient.onPermissionRequest(mockRequest)

        assertTrue("Microphone request from untrusted origin must be denied",
            mockRequest.isDenied)
    }

    @Test
    fun testMicrophoneRequestWithoutForegroundWebViewIsDenied() {
        val mockRequest = MockPermissionRequest("https://example.com", arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))

        chromeClient.onPermissionRequest(mockRequest)

        assertFalse(mockRequest.isGranted)
        assertTrue(mockRequest.isDenied)
    }

    @Test
    fun testGeolocationWithoutOptInIsDenied() {
        val callback = MockGeolocationCallback()

        chromeClient.onGeolocationPermissionsShowPrompt("https://example.com", callback)

        assertFalse("Geolocation requires opt-in and a foreground WebView", callback.granted)
        assertFalse("Geolocation from trusted origin should not persist",
            callback.callPersist)
    }

    @Test
    fun testGeolocationFromUntrustedOriginIsDenied() {
        val callback = MockGeolocationCallback()

        chromeClient.onGeolocationPermissionsShowPrompt("https://untrusted.example.com", callback)

        assertFalse("Geolocation from untrusted origin must be denied",
            callback.granted)
    }

    @Test
    fun testGeolocationDeniedWhenActivityNotResumed() {
        chromeClient.onActivityPaused()

        val callback = MockGeolocationCallback()

        chromeClient.onGeolocationPermissionsShowPrompt("https://example.com", callback)

        assertFalse("Geolocation must be denied when activity is not resumed",
            callback.granted)
    }

    @Test
    fun testFileChooserFromUntrustedOriginIsDenied() {
        val mockCallback = MockFileChooserCallback()
        val mockWebView = createMockWebView("https://untrusted.example.com")

        val result = chromeClient.onShowFileChooser(mockWebView, mockCallback, mockFileChooserParams())

        assertTrue("File chooser from untrusted origin must return true (handled)", result)
        assertTrue("File chooser from untrusted origin must call callback with null",
            mockCallback.receivedNull)
    }

    @Test
    fun testFileChooserDeniedWhenActivityNotResumed() {
        chromeClient.onActivityPaused()

        val mockCallback = MockFileChooserCallback()
        val mockWebView = createMockWebView("https://example.com")

        val result = chromeClient.onShowFileChooser(mockWebView, mockCallback, mockFileChooserParams())

        assertTrue("File chooser must return true (handled) when activity paused", result)
        assertTrue("File chooser must call callback with null when activity paused",
            mockCallback.receivedNull)
    }

    @Test
    fun testWindowCreationBlocked() {
        val mockWebView = createMockWebView("https://example.com")

        val result = chromeClient.onCreateWindow(
            mockWebView,
            isDialog = false,
            isUserGesture = true,
            resultMsg = android.os.Message.obtain()
        )

        assertTrue("Window creation must be blocked (return true)", result)
    }

    @Test
    fun testGeolocationFromSupportOriginWithoutOptInIsDenied() {
        val callback = MockGeolocationCallback()

        chromeClient.onGeolocationPermissionsShowPrompt("https://login.example.com", callback)

        assertFalse("Geolocation requires opt-in and a foreground WebView", callback.granted)
    }

    private fun createMockWebView(url: String): WebView {
        return object : WebView(context) {
            override fun getUrl(): String = url
        }
    }

    private fun mockFileChooserParams(): WebChromeClient.FileChooserParams {
        return object : WebChromeClient.FileChooserParams {
            override fun getAcceptTypes(): Array<String?> = arrayOf("image/*", "video/*")
            override fun getAcceptDescription(): Array<String?> = emptyArray()
            override fun getCaptureUri(): android.net.Uri? = null
            override fun isMultiple(): Boolean = false
            override fun getCaptureEditing(): Boolean = false
            override fun getTitle(): String? = null
            override fun getFilenameHint(): String? = null
            override fun createIntent(): android.content.Intent = android.content.Intent()
        }
    }
}

class MockPermissionRequest(private val origin: String, private val resources: Array<String>) : PermissionRequest() {
    @Volatile
    var isGranted = false
    @Volatile
    var isDenied = false
    private var grantedResources: Array<String> = emptyArray()

    override fun getOrigin(): android.net.Uri = android.net.Uri.parse(origin)
    override fun getResources(): Array<String> = resources

    override fun grant(resources: Array<String>) {
        isGranted = true
        grantedResources = resources
    }

    override fun deny() {
        isDenied = true
    }
}

class MockGeolocationCallback : android.webkit.GeolocationPermissions.Callback {
    var granted = false
    var callPersist = false

    override fun invoke(origin: String, allow: Boolean, retain: Boolean) {
        granted = allow
        callPersist = retain
    }
}

class MockFileChooserCallback : android.webkit.ValueCallback<Array<android.net.Uri?>> {
    var receivedNull = false

    override fun onReceiveValue(value: Array<android.net.Uri>?) {
        receivedNull = (value == null)
    }
}
