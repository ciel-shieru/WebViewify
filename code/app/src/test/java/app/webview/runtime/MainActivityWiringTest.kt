package app.webview.runtime

import android.content.Context
import android.webkit.WebView
import androidx.activity.result.ActivityResultLauncher
import app.webview.passkeys.PasskeyManager
import app.webview.push.PushNotificationManager
import app.webview.security.UserDataManager
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@DisplayName("OptInManagerWireUp — audit F-09 (ADR-0016)")
class MainActivityWiringTest {

    /**
     * Constructs a WebView stub via reflection. With
     * `unitTests.isReturnDefaultValues = true` the Android stub constructor
     * stores the context reference but never validates it, so passing null
     * is safe as long as we don't dereference the WebView.
     */
    private fun webViewStub(): WebView {
        val ctor = WebView::class.java
            .getDeclaredConstructor(Class.forName("android.content.Context"))
        ctor.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return ctor.newInstance(null) as WebView
    }

    private fun contextStub(): Context {
        // android.content.ContextWrapper is the simplest concrete Context
        // implementation we can construct in a JVM unit test. The wire-up
        // helper only stores the context — it never dereferences methods on
        // it during construction — so a wrapper with a null base is fine.
        return android.content.ContextWrapper(null)
    }

    private fun launcherStub(): ActivityResultLauncher<String>? = null

    @Test
    fun `passkey manager is always constructed`() {
        val state = OptInManagerWireUp.wireUp(
            context = contextStub(),
            webView = webViewStub(),
            pushPermissionLauncher = launcherStub(),
            isPasskeyEnabled = false,
            isPushEnabled = false,
            isClearDataAffordanceEnabled = false,
        )
        assertNotNull(state.passkeyManager, "PasskeyManager must always be constructed (it short-circuits internally when disabled)")
        assertNull(state.pushManager, "PushNotificationManager must NOT be constructed when PUSH_NOTIFICATIONS_ENABLED is false")
        assertNull(state.userDataManager, "UserDataManager must NOT be constructed when NATIVE_UI_CLEAR_DATA_AFFORDANCE is false")
    }

    @Test
    fun `push manager is constructed when PUSH_NOTIFICATIONS_ENABLED is true`() {
        val state = OptInManagerWireUp.wireUp(
            context = contextStub(),
            webView = webViewStub(),
            pushPermissionLauncher = launcherStub(),
            isPasskeyEnabled = false,
            isPushEnabled = true,
            isClearDataAffordanceEnabled = false,
        )
        assertNotNull(state.passkeyManager)
        assertNotNull(state.pushManager, "PushNotificationManager must be constructed when PUSH_NOTIFICATIONS_ENABLED is true")
        assertNull(state.userDataManager)
    }

    @Test
    fun `user data manager is constructed when NATIVE_UI_CLEAR_DATA_AFFORDANCE is true`() {
        val state = OptInManagerWireUp.wireUp(
            context = contextStub(),
            webView = webViewStub(),
            pushPermissionLauncher = launcherStub(),
            isPasskeyEnabled = false,
            isPushEnabled = false,
            isClearDataAffordanceEnabled = true,
        )
        assertNotNull(state.passkeyManager)
        assertNull(state.pushManager)
        assertNotNull(state.userDataManager, "UserDataManager must be constructed when NATIVE_UI_CLEAR_DATA_AFFORDANCE is true")
    }

    @Test
    fun `all three managers are constructed when all flags are true`() {
        val state = OptInManagerWireUp.wireUp(
            context = contextStub(),
            webView = webViewStub(),
            pushPermissionLauncher = launcherStub(),
            isPasskeyEnabled = true,
            isPushEnabled = true,
            isClearDataAffordanceEnabled = true,
        )
        assertNotNull(state.passkeyManager)
        assertNotNull(state.pushManager)
        assertNotNull(state.userDataManager)
    }

    @Test
    fun `manager types are the correct runtime types`() {
        val state = OptInManagerWireUp.wireUp(
            context = contextStub(),
            webView = webViewStub(),
            pushPermissionLauncher = launcherStub(),
            isPasskeyEnabled = true,
            isPushEnabled = true,
            isClearDataAffordanceEnabled = true,
        )
        // The state fields are already typed, so construction itself proves
        // the manager classes are reachable from the wire-up helper. This
        // test exists as a regression guard so a future refactor that
        // accidentally widens the type (e.g. to Any) is caught.
        assertTrue(
            state.passkeyManager.javaClass == PasskeyManager::class.java,
            "passkeyManager runtime class must be PasskeyManager"
        )
        assertTrue(
            state.pushManager?.javaClass == PushNotificationManager::class.java,
            "pushManager runtime class must be PushNotificationManager"
        )
        assertTrue(
            state.userDataManager?.javaClass == UserDataManager::class.java,
            "userDataManager runtime class must be UserDataManager"
        )
    }
}
