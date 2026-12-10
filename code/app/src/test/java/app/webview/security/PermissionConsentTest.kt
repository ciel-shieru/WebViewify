package app.webview.security

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.WebView
import androidx.core.content.ContextCompat
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.kotlin.*
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull

class PermissionConsentTest {
    private val activity = mock<Activity>()
    private val allowlist = mock<OriginAllowlist>()
    private val view = mock<WebView>()
    private val client = HardenedWebChromeClient(allowlist, activity, listOf("camera", "coarse_location"), "https://example.com/")
    private var decision: ((Boolean) -> Unit)? = null

    init {
        whenever(view.isShown).thenReturn(true)
        whenever(view.url).thenReturn("https://example.com/page")
        whenever(allowlist.isAllowedOrigin("https://example.com")).thenReturn(true)
        client.onWebViewAttached(view)
        client.onActivityResumed()
        client.consentPresenter = { _, callback -> decision = callback }
    }

    private fun camera(): PermissionRequest {
        val uri = mock<Uri>()
        whenever(uri.toString()).thenReturn("https://example.com")
        return mock<PermissionRequest> {
            on { origin } doReturn uri
            on { resources } doReturn arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
        }
    }

    @Test fun `grant requires native consent and Android permission`() {
        val request = camera()
        Mockito.mockStatic(ContextCompat::class.java).use { permissions ->
            permissions.`when`<Int> { ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) }
                .thenReturn(PackageManager.PERMISSION_GRANTED)
            client.onPermissionRequest(request)
            verify(request, never()).grant(any())
            assertNotNull(decision).invoke(true)
            verify(request).grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
        }
    }

    @Test fun `navigation cancels prompt and stale approval cannot grant`() {
        val request = camera()
        client.onPermissionRequest(request)
        val stale = assertNotNull(decision)
        client.onNavigationStarted()
        stale(true)
        verify(request).deny()
        verify(request, never()).grant(any())
    }

    @Test fun `system denial prevents grant after consent`() {
        val request = camera()
        var requested: Array<String>? = null
        client.requestAndroidPermissions = { requested = it }
        Mockito.mockStatic(ContextCompat::class.java).use { permissions ->
            permissions.`when`<Int> { ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) }
                .thenReturn(PackageManager.PERMISSION_DENIED)
            client.onPermissionRequest(request)
            assertNotNull(decision).invoke(true)
            assertContentEquals(arrayOf(Manifest.permission.CAMERA), requested)
            client.onActivityPaused()
            client.onAndroidPermissionsResult(mapOf(Manifest.permission.CAMERA to false))
            client.onActivityResumed()
            verify(request).deny()
            verify(request, never()).grant(any())
        }
    }

    @Test fun `system approval grants only after foreground and permission recheck`() {
        val request = camera()
        client.requestAndroidPermissions = { }
        Mockito.mockStatic(ContextCompat::class.java).use { permissions ->
            permissions.`when`<Int> { ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) }
                .thenReturn(PackageManager.PERMISSION_DENIED, PackageManager.PERMISSION_GRANTED)
            client.onPermissionRequest(request)
            assertNotNull(decision).invoke(true)
            client.onActivityPaused()
            client.onAndroidPermissionsResult(mapOf(Manifest.permission.CAMERA to true))
            verify(request, never()).grant(any())
            client.onActivityResumed()
            verify(request).grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
        }
    }

    @Test fun `cancelled launch blocks new request until old result drains`() {
        val first = camera()
        client.requestAndroidPermissions = { }
        Mockito.mockStatic(ContextCompat::class.java).use { permissions ->
            permissions.`when`<Int> { ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) }
                .thenReturn(PackageManager.PERMISSION_DENIED)
            client.onPermissionRequest(first)
            assertNotNull(decision).invoke(true)
            client.onNavigationStarted()
            val second = camera()
            client.onPermissionRequest(second)
            verify(second).deny()
            client.onAndroidPermissionsResult(mapOf(Manifest.permission.CAMERA to true))
            verify(first).deny()
            verify(first, never()).grant(any())
        }
    }

    @Test fun `releasing current view cancels its pending prompt`() {
        val request = camera()
        client.onPermissionRequest(request)
        val stale = assertNotNull(decision)
        client.onWebViewDetached(view)
        stale(true)
        verify(request).deny()
        verify(request, never()).grant(any())
    }

    @Test fun `dead renderer cleanup does not answer its pending request`() {
        val request = camera()
        client.onPermissionRequest(request)
        val stale = assertNotNull(decision)
        client.onWebViewDetached(view, rendererGone = true)
        stale(true)
        verify(request, never()).deny()
        verify(request, never()).grant(any())
    }

    @Test fun `releasing old view does not cancel newer view prompt`() {
        val newer = mock<WebView>()
        whenever(newer.isShown).thenReturn(true)
        whenever(newer.url).thenReturn("https://example.com/page")
        client.onWebViewAttached(newer)
        val request = camera()
        client.onPermissionRequest(request)
        client.onWebViewDetached(view)
        verify(request, never()).deny()
        assertNotNull(decision).invoke(false)
        verify(request).deny()
    }

    @Test fun `unrelated cancellation does not cancel the current prompt`() {
        val request = camera()
        client.onPermissionRequest(request)
        client.onPermissionRequestCanceled(camera())
        verify(request, never()).deny()
        assertNotNull(decision).invoke(false)
        verify(request).deny()
    }

    @Test fun `cancelled web request is not answered later`() {
        val request = camera()
        client.onPermissionRequest(request)
        val stale = assertNotNull(decision)
        client.onPermissionRequestCanceled(request)
        stale(true)
        verify(request, never()).deny()
        verify(request, never()).grant(any())
    }

    @Test fun `unknown resources and unconfigured location fail closed`() {
        val request = camera()
        whenever(request.resources).thenReturn(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE, "unknown"))
        client.onPermissionRequest(request)
        verify(request).deny()
        val noLocation = HardenedWebChromeClient(allowlist, activity, emptyList())
        val callback = mock<GeolocationPermissions.Callback>()
        noLocation.onGeolocationPermissionsShowPrompt("https://example.com", callback)
        verify(callback).invoke("https://example.com", false, false)
    }
}
