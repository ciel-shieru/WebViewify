package app.webview.security

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log

class UntrustedOriginHandler(
    private val context: Context
) {

    companion object {
        private const val TAG = "UntrustedOriginHandler"
        private const val ACTION_BROWSER = "browser"
        private const val ACTION_BLOCK = "block"
    }

    private val rememberedOrigins = mutableMapOf<String, String>()

    fun handleUntrustedUrl(url: String, onComplete: (String?) -> Unit) {
        val origin = extractOrigin(url) ?: run {
            Log.w(TAG, "Could not extract origin from URL: $url")
            onComplete(null)
            return
        }

        val action = rememberedOrigins[origin]
        if (action != null) {
            when (action) {
                ACTION_BROWSER -> {
                    onComplete(url)
                }
                ACTION_BLOCK -> {
                    onComplete(null)
                }
            }
            return
        }

        val host = Uri.parse(url).host ?: origin
        val positiveCallback: () -> Unit = {
            rememberedOrigins[origin] = ACTION_BROWSER
            onComplete(url)
        }
        val negativeCallback: () -> Unit = {
            rememberedOrigins[origin] = ACTION_BLOCK
            onComplete(null)
        }

        AlertDialog.Builder(context)
            .setTitle("Untrusted origin")
            .setMessage("This page is from: $host\n\nHow would you like to proceed?")
            .setPositiveButton("Open in browser (remember)") { _, _ ->
                positiveCallback()
            }
            .setNegativeButton("Block (remember)") { _, _ ->
                negativeCallback()
            }
            .setNeutralButton("Cancel") { _, _ ->
                onComplete(null)
            }
            .setCancelable(true)
            .setOnCancelListener {
                onComplete(null)
            }
            .show()
    }

    fun isOriginRemembered(url: String): Boolean {
        val origin = extractOrigin(url) ?: return false
        return rememberedOrigins.containsKey(origin)
    }

    fun rememberOrigin(url: String, action: String) {
        val origin = extractOrigin(url) ?: return
        rememberedOrigins[origin] = if (action == ACTION_BROWSER || action == ACTION_BLOCK) action else ACTION_BLOCK
    }

    fun clearRememberedOrigins() {
        rememberedOrigins.clear()
    }

    fun openInBrowser(url: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to open URL in browser", e)
            false
        }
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
}
