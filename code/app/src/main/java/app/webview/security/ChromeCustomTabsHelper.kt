package app.webview.security

import android.content.Context
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import java.util.concurrent.atomic.AtomicReference

class ChromeCustomTabsHelper {

    companion object {
        private const val TAG = "ChromeCustomTabsHelper"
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
        val intent = android.content.Intent().setAction(androidx.browser.customtabs.CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION)
        val packages = context.packageManager.queryIntentServices(intent, 0)
        return packages.size > 0
    }

    fun bindService(context: Context): Boolean {
        return true
    }

    fun unbindService(context: Context) {
        // No-op
    }
}
