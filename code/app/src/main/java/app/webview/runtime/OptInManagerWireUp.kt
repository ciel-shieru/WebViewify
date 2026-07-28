package app.webview.runtime

import android.content.Context
import android.webkit.WebView
import androidx.activity.result.ActivityResultLauncher
import app.webview.config.getFromAppConfigBoolean
import app.webview.passkeys.PasskeyManager
import app.webview.push.PushNotificationManager
import app.webview.security.UserDataManager

/**
 * F-09 per ADR-0016: encapsulates the runtime wire-up of the three opt-in
 * managers (PasskeyManager, PushNotificationManager, UserDataManager) so the
 * gating decisions are testable in JVM unit tests without instantiating
 * [android.app.Activity] directly.
 *
 * The helper is idempotent only by virtue of the caller's nullable-field
 * guard — every call to [wireUp] constructs fresh instances.
 */
internal data class OptInManagerState(
    val passkeyManager: PasskeyManager,
    val pushManager: PushNotificationManager?,
    val userDataManager: UserDataManager?,
)

internal object OptInManagerWireUp {
    fun wireUp(
        context: Context,
        webView: WebView,
        pushPermissionLauncher: ActivityResultLauncher<String>? = null,
        isPasskeyEnabled: Boolean = getFromAppConfigBoolean("PASSKEYS_ENABLED", false),
        isPushEnabled: Boolean = getFromAppConfigBoolean("PUSH_NOTIFICATIONS_ENABLED", false),
        isClearDataAffordanceEnabled: Boolean = getFromAppConfigBoolean("NATIVE_UI_CLEAR_DATA_AFFORDANCE", false),
    ): OptInManagerState {
        val passkey = PasskeyManager(webView)
        val push = if (isPushEnabled) {
            PushNotificationManager(context, webView, pushPermissionLauncher)
        } else null
        val userData = if (isClearDataAffordanceEnabled) {
            UserDataManager(context)
        } else null
        return OptInManagerState(passkey, push, userData)
    }
}
