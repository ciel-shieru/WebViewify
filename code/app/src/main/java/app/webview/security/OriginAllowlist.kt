package app.webview.security

import android.content.Context
import android.net.Uri
import android.util.Log
import app.webview.config.getFromAppConfigList
import app.webview.config.getFromAppConfigSet

class OriginAllowlist private constructor(private val context: Context) {

    companion object {
        private const val TAG = "OriginAllowlist"
        private const val ALLOWED_ORIGINS_KEY = "allowed_origins"
        private const val ALLOWED_SCHEMES_KEY = "allowed_schemes"

        @Volatile
        private var instance: OriginAllowlist? = null

        fun getInstance(context: Context): OriginAllowlist {
            return instance ?: synchronized(this) {
                instance ?: OriginAllowlist(context.applicationContext).also { instance = it }
            }
        }
    }

    private val allowedOrigins: List<String> = loadAllowedOrigins()
    private val allowedSchemes: Set<String> = loadAllowedSchemes()

    fun isAllowedOrigin(urlString: String): Boolean {
        if (urlString.isBlank()) return false

        return try {
            val uri = Uri.parse(urlString)
            val scheme = uri.scheme?.lowercase() ?: return false

            when {
                scheme == "https" -> {
                    val host = uri.host?.lowercase() ?: return false
                    isHostAllowed(host)
                }
                scheme == "about" && uri.host == "blank" -> true
                scheme in allowedSchemes -> true
                else -> false
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing URL: $urlString", e)
            false
        }
    }

    fun isAllowedForNavigation(urlString: String): Boolean {
        if (!isAllowedOrigin(urlString)) return false

        return try {
            val uri = Uri.parse(urlString)
            val scheme = uri.scheme?.lowercase() ?: return false

            when {
                scheme == "https" -> true
                scheme == "about" && uri.host == "blank" -> true
                else -> false
            }
        } catch (e: Exception) {
            false
        }
    }

    fun handleExternalScheme(urlString: String, context: Context): Boolean {
        val uri = Uri.parse(urlString)
        val scheme = uri.scheme?.lowercase() ?: return false

        if (scheme !in allowedSchemes) {
            Log.w(TAG, "Scheme not in allowlist: $scheme")
            return false
        }

        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)

        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to handle external scheme: $scheme", e)
            false
        }
    }

    fun getAllowedOrigins(): List<String> = allowedOrigins
    fun getAllowedSchemes(): Set<String> = allowedSchemes

    private fun isHostAllowed(host: String): Boolean {
        for (allowedOrigin in allowedOrigins) {
            val pattern = Uri.parse(allowedOrigin).host?.lowercase() ?: allowedOrigin
            if (matchesHostname(host, pattern)) {
                return true
            }
        }
        return false
    }

    private fun matchesHostname(host: String, pattern: String): Boolean {
        val normalizedPattern = pattern.trim().lowercase()

        return if (normalizedPattern.startsWith("*.")) {
            val wildcardDomain = normalizedPattern.substring(2)
            host.endsWith(".$wildcardDomain")
        } else {
            host == normalizedPattern
        }
    }

    private fun loadAllowedOrigins(): List<String> {
        return getFromAppConfigList("ALLOWED_ORIGINS")
            ?: loadFromPrefs(ALLOWED_ORIGINS_KEY)
            ?: emptyList()
    }

    private fun loadAllowedSchemes(): Set<String> {
        return getFromAppConfigSet("ALLOWED_SCHEMES")
            ?: loadFromPrefsSet(ALLOWED_SCHEMES_KEY)
            ?: emptySet()
    }

    private fun loadFromPrefs(key: String): List<String>? {
        return try {
            val prefs = context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)
            prefs.getStringSet(key, null)?.toList()
        } catch (e: Exception) {
            null
        }
    }

    private fun loadFromPrefsSet(key: String): Set<String>? {
        return try {
            val prefs = context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)
            prefs.getStringSet(key, null)
        } catch (e: Exception) {
            null
        }
    }
}