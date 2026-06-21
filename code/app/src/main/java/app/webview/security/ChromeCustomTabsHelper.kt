package app.webview.security

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.customtabs.CustomTabsClient
import androidx.customtabs.CustomTabsIntent
import androidx.customtabs.CustomTabsSession
import java.util.concurrent.atomic.AtomicReference

class ChromeCustomTabsHelper {

    companion object {
        private const val TAG = "ChromeCustomTabsHelper"
        private var customTabsSession: CustomTabsSession? = null
        private var customTabsClient: CustomTabsClient? = null
        private var sessionCallback: androidx.customtabs.CustomTabsCallback? = null
    }

    fun launchCustomTab(context: Context, url: String, title: String, toolbarColor: Int) {
        Log.d(TAG, "Launching Custom Tab: $url")
        val intent = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setToolbarColor(toolbarColor)
            .setStartAnimations(context, android.R.anim.fade_in, android.R.anim.fade_out)
            .build()

        try {
            intent.launchUrl(context, android.net.Uri.parse(url))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch Custom Tab", e)
        }
    }

    fun isCustomTabAvailable(context: Context): Boolean {
        try {
            val client = CustomTabsClient.buildClient(context, object : androidx.customtabs.CustomTabsClient.Callback() {
                override fun onSessionCreationStarted() {
                    Log.d(TAG, "Session creation started")
                }

                override fun onSessionInsetsChanged(session: CustomTabsSession, insets: android.graphics.Rect) {
                    Log.d(TAG, "Session insets changed")
                }

                override fun onSessionDidDispose(session: CustomTabsSession) {
                    Log.d(TAG, "Session disposed")
                }

                override fun onNavigationEventDispatched(navigationEvent: Int) {
                    Log.d(TAG, "Navigation event dispatched: $navigationEvent")
                }

                override fun onPostMessage(session: CustomTabsSession, message: android.os.Bundle) {
                    Log.d(TAG, "Post message received")
                }

                override fun onMessageReceived(session: CustomTabsSession, message: android.os.Bundle) {
                    Log.d(TAG, "Message received")
                }

                override fun onMessageSent(session: CustomTabsSession, messageId: String) {
                    Log.d(TAG, "Message sent: $messageId")
                }

                override fun onMessageDeleted(session: CustomTabsSession, messageId: String) {
                    Log.d(TAG, "Message deleted: $messageId")
                }

                override fun onMessageError(session: CustomTabsSession, messageId: String, errorCode: Int) {
                    Log.d(TAG, "Message error: $messageId, $errorCode")
                }
            }, null)
            return client != null
        } catch (e: Exception) {
            Log.w(TAG, "Custom Tabs not available", e)
            return false
        }
    }

    fun bindService(context: Context): Boolean {
        return try {
            val client = CustomTabsClient.buildClient(context, null, null)
            if (client != null) {
                customTabsClient = client
                true
            } else {
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to bind service", e)
            false
        }
    }

    fun unbindService(context: Context) {
        customTabsClient = null
        customTabsSession = null
    }
}
