package app.webview.security

import android.content.Context
import android.content.DialogInterface
import android.net.Uri
import android.util.Log
import androidx.appcompat.app.AlertDialog
import java.net.URL

class UntrustedOriginHandler(
    private val context: Context
) {

    companion object {
        private const val TAG = "UntrustedOriginHandler"
    }

    private val rememberedOrigins = mutableMapOf<String, String>()

    fun handleUntrustedUrl(url: String, onComplete: (String?) -> Unit) {
        val origin = extractOrigin(url) ?: run {
            Log.w(TAG, "Could not extract origin from URL: $url")
            onComplete(null)
            return
        }

        if (isOriginRemembered(origin)) {
            val action = rememberedOrigins[origin]
            when (action) {
                ACTION_BROWSER -> {
                    onComplete(getBrowserIntentUrl(url))
                }
                ACTION_BLOCK -> {
                    Log.d(TAG, "Blocking remembered untrusted origin: $origin")
                    onComplete(null)
                }
            }
            return
        }

        showUntrustedOriginDialog(url, origin, onComplete)
    }

    fun isOriginRemembered(url: String): Boolean {
        val origin = extractOrigin(url) ?: return false
        return rememberedOrigins.containsKey(origin)
    }

    fun rememberOrigin(url: String, action: String) {
        val origin = extractOrigin(url) ?: return
        rememberedOrigins[origin] = action
    }

    fun clearRememberedOrigins() {
        rememberedOrigins.clear()
    }

    private fun extractOrigin(urlString: String): String? {
        return try {
            val uri = Uri.parse(urlString)
            val scheme = uri.scheme?.lowercase()
            val host = uri.host
            if (scheme == "https" && host != null) {
                val port = uri.port
                if (port != -1 && port != 443) {
                    "https://$host:$port"
                } else {
                    "https://$host"
                }
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error extracting origin from URL: $urlString", e)
            null
        }
    }

    private fun getBrowserIntentUrl(url: String): String {
        return url
    }

    private fun showUntrustedOriginDialog(
        url: String,
        origin: String,
        onComplete: (String?) -> Unit
    ) {
        try {
            val host = Uri.parse(url).host ?: origin

            AlertDialog.Builder(context)
                .setTitle("Untrusted origin")
                .setMessage("This content is from an untrusted origin: $host\n\nHow would you like to proceed?")
                .setPositiveButton("Open in browser") { _, _ ->
                    rememberOrigin(url, ACTION_BROWSER)
                    onComplete(getBrowserIntentUrl(url))
                }
                .setNegativeButton("Block") { _, _ ->
                    rememberOrigin(url, ACTION_BLOCK)
                    onComplete(null)
                }
                .setNeutralButton("Don't remember") { _, _ ->
                    rememberOrigin(url, ACTION_DONT_REMEMBER)
                    onComplete(null)
                }
                .setCancelable(true)
                .setOnCancelListener {
                    onComplete(null)
                }
                .show()
        } catch (e: Exception) {
            Log.w(TAG, "Error showing untrusted origin dialog", e)
            onComplete(null)
        }
    }

    private companion object {
        const val ACTION_BROWSER = "browser"
        const val ACTION_BLOCK = "block"
        const val ACTION_DONT_REMEMBER = "dont_remember"
    }
}
