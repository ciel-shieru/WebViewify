package app.webview.security

import android.content.Context
import android.util.Log
import app.webview.config.getFromAppConfigBoolean
import app.webview.config.getFromAppConfigList
import java.util.regex.Pattern

class WebAuthnLoginHandler {

    companion object {
        private const val TAG = "WebAuthnLoginHandler"
    }

    private val customTabsHelper = ChromeCustomTabsHelper()

    fun isWebAuthnUrl(url: String): Boolean {
        if (!getFromAppConfigBoolean("CUSTOM_TABS_ENABLED", false)) {
            return false
        }

        val allowedUrls = getFromAppConfigList("CUSTOM_TABS_ALLOWED_LOGIN_URLS") ?: emptyList()
        for (allowedUrl in allowedUrls) {
            if (url.contains(allowedUrl, ignoreCase = true)) {
                return true
            }
        }

        return false
    }

    fun handleLoginUrl(url: String, context: Context) {
        if (!getFromAppConfigBoolean("CUSTOM_TABS_ENABLED", false)) {
            Log.d(TAG, "Custom Tabs disabled - falling back to WebView")
            return
        }

        if (customTabsHelper.isCustomTabAvailable(context)) {
            val toolbarColor = context.resources.getColor(android.R.color.holo_blue_dark)
            customTabsHelper.launchCustomTab(context, url, "Login", toolbarColor)
            Log.d(TAG, "Launched Custom Tab for: $url")
        } else {
            Log.w(TAG, "Custom Tabs unavailable - falling back to WebView for: $url")
        }
    }

    fun isWebAuthnUrlPath(url: String): Boolean {
        val path = android.net.Uri.parse(url).path ?: ""
        val allowedPaths = getFromAppConfigList("CUSTOM_TABS_ALLOWED_LOGIN_URLS") ?: emptyList()

        for (allowedPath in allowedPaths) {
            val pattern = Pattern.compile(allowedPath.replace(".", "\\.").replace("*", ".*"), Pattern.CASE_INSENSITIVE)
            if (pattern.matcher(path).find()) {
                return true
            }
        }

        return false
    }
}
