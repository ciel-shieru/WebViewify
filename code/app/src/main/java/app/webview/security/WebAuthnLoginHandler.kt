package app.webview.security

import android.content.Context
import android.util.Log
import app.webview.config.ALLOWED_ORIGINS
import app.webview.config.CUSTOM_TABS_ALLOWED_LOGIN_URLS
import app.webview.config.CUSTOM_TABS_ENABLED
import java.util.regex.Pattern

class WebAuthnLoginHandler {

    companion object {
        private const val TAG = "WebAuthnLoginHandler"
    }

    private val customTabsHelper = ChromeCustomTabsHelper()

    fun isWebAuthnUrl(url: String): Boolean {
        if (!CUSTOM_TABS_ENABLED) {
            return false
        }

        for (allowedUrl in CUSTOM_TABS_ALLOWED_LOGIN_URLS) {
            if (url.contains(allowedUrl, ignoreCase = true)) {
                return true
            }
        }

        return false
    }

    fun handleLoginUrl(url: String, context: Context) {
        if (!CUSTOM_TABS_ENABLED) {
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

        for (allowedPath in CUSTOM_TABS_ALLOWED_LOGIN_URLS) {
            val pattern = Pattern.compile(allowedPath.replace(".", "\\.").replace("*", ".*"), Pattern.CASE_INSENSITIVE)
            if (pattern.matcher(path).find()) {
                return true
            }
        }

        return false
    }
}
