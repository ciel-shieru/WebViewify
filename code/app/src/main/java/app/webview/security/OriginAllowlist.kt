package app.webview.security

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import app.webview.config.getFromAppConfigList
import app.webview.config.getFromAppConfigSet

internal fun extractHost(url: String): String? {
    var remaining = url
    val schemeEnd = remaining.indexOf("://")
    if (schemeEnd >= 0) {
        remaining = remaining.substring(schemeEnd + 3)
    }
    val authorityEnd = remaining.indexOfFirst { it == '/' || it == '?' || it == '#' }
    var authority = if (authorityEnd >= 0) remaining.substring(0, authorityEnd) else remaining
    val atIndex = authority.indexOf('@')
    if (atIndex >= 0) authority = authority.substring(atIndex + 1)
    val colonIndex = authority.indexOf(':')
    val host = if (colonIndex >= 0) authority.substring(0, colonIndex) else authority
    return host.ifEmpty { null }
}

@android.annotation.SuppressLint("StaticFieldLeak")
class OriginAllowlist internal constructor(context: Context) {
    private val context: Context = context.applicationContext

    companion object {
        private const val TAG = "OriginAllowlist"
        private const val ALLOWED_ORIGINS_KEY = "allowed_origins"
        private const val ALLOWED_SCHEMES_KEY = "allowed_schemes"

        @Volatile
        private var instance: OriginAllowlist? = null

        @JvmStatic
        @VisibleForTesting
        internal fun resetInstance() {
            synchronized(this) { instance = null }
        }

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
            val scheme = extractScheme(urlString)?.lowercase() ?: return false

            when {
                scheme == "https" -> {
                    val host = extractHost(urlString)?.lowercase() ?: return false
                    isHostAllowed(host)
                }
                urlString == "about:blank" -> true
                scheme in allowedSchemes -> true
                else -> false
            }
        } catch (e: Exception) {
            try { Log.w(TAG, "Error parsing URL: $urlString", e) } catch (_: Exception) {}
            false
        }
    }

    fun isAllowedForNavigation(urlString: String): Boolean {
        if (!isAllowedOrigin(urlString)) return false

        return try {
            val scheme = extractScheme(urlString)?.lowercase() ?: return false

            when {
                scheme == "https" -> true
                urlString == "about:blank" -> true
                else -> false
            }
        } catch (e: Exception) {
            false
        }
    }

    fun handleExternalScheme(urlString: String, context: Context): Boolean {
        val scheme = extractScheme(urlString)?.lowercase() ?: return false

        if (scheme == "http" || scheme == "https") {
            Log.w(TAG, "Blocked https/http scheme in handleExternalScheme: $urlString")
            return false
        }

        if (scheme !in allowedSchemes) {
            Log.w(TAG, "Scheme not in allowlist: $scheme")
            return false
        }

        val uri = urlString.toUri()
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
        Log.d(TAG, "Checking host: $host against ${allowedOrigins.size} origins")
        for (allowedOrigin in allowedOrigins) {
            val pattern = allowedOrigin.trim().lowercase()
            Log.d(TAG, "  Trying pattern: $pattern")
            if (matchesHostname(host, pattern)) {
                Log.d(TAG, "    Match found!")
                return true
            }
        }
        Log.w(TAG, "    No match found for host: $host")
        return false
    }

    private fun matchesHostname(host: String, pattern: String): Boolean {
        val normalizedPattern = pattern.trim().lowercase()
        val patternHost = extractHost(normalizedPattern) ?: normalizedPattern

        return if (normalizedPattern.startsWith("*.")) {
            val wildcardDomain = normalizedPattern.substring(2)
            val wildcardHost = extractHost(wildcardDomain) ?: wildcardDomain
            host.endsWith(".$wildcardHost")
        } else {
            host == patternHost
        }
    }

    private fun loadAllowedOrigins(): List<String> {
        Log.d(TAG, "Loading allowed origins from AppConfig and prefs")
        val fromConfig = getFromAppConfigList("ALLOWED_ORIGINS")
        Log.d(TAG, "  From AppConfig: $fromConfig")
        val fromPrefs = loadFromPrefs(ALLOWED_ORIGINS_KEY)
        Log.d(TAG, "  From Prefs: $fromPrefs")
        return fromConfig ?: fromPrefs ?: emptyList()
    }

    private fun loadAllowedSchemes(): Set<String> {
        return getFromAppConfigSet("ALLOWED_SCHEMES")
            ?: loadFromPrefsSet(ALLOWED_SCHEMES_KEY)
            ?: emptySet()
    }

    private fun loadFromPrefs(key: String): List<String>? {
        return try {
            val prefs = context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)
            prefs.getStringSet(key, emptySet())?.toList()
        } catch (e: Exception) {
            null
        }
    }

    private fun loadFromPrefsSet(key: String): Set<String>? {
        return try {
            val prefs = context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)
            prefs.getStringSet(key, emptySet())
        } catch (e: Exception) {
            null
        }
    }
}