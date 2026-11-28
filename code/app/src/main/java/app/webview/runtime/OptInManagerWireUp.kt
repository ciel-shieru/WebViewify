package app.webview.runtime

import android.content.Context
import android.webkit.WebView
import app.webview.config.getFromAppConfigBoolean
import app.webview.passkeys.PasskeyManager
import app.webview.security.UserDataManager

/** Constructs managers for the current WebView; the activity owns the lifecycle. */
internal data class OptInManagerState(
    val passkeyManager: PasskeyManager,
    val userDataManager: UserDataManager?,
)

internal object OptInManagerWireUp {
    fun wireUp(
        context: Context,
        webView: WebView,
        isClearDataAffordanceEnabled: Boolean = getFromAppConfigBoolean("NATIVE_UI_CLEAR_DATA_AFFORDANCE", false),
    ): OptInManagerState {
        val passkey = PasskeyManager(webView)
        val userData = if (isClearDataAffordanceEnabled) {
            UserDataManager(context)
        } else null
        return OptInManagerState(passkey, userData)
    }
}
