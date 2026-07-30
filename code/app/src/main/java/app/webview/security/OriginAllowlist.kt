package app.webview.security

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import app.webview.config.getFromAppConfigList
import app.webview.config.getFromAppConfigNullableList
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
open class OriginAllowlist internal constructor(context: Context) {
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

    private val allowedOrigins: List<String> = runCatching { loadAllowedOrigins() }.getOrDefault(emptyList())
    private val allowedSchemes: Set<String> = runCatching { loadAllowedSchemes() }.getOrDefault(emptySet())

    // ADR-0026: subresource filtering with three-state semantics
    // null = filter inactive (pass-through), emptyList = block all, non-empty = allow only listed
    private val subresourceOrigins: List<String>? = runCatching { loadSubresourceOrigins() }.getOrNull()
    private val subresourceBlockSilence: List<String> = runCatching { loadSubresourceBlockSilence() }.getOrDefault(emptyList())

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
            Log.w(TAG, "Blocked https/http scheme in handleExternalScheme: origin=${safeHost(urlString)}")
            return false
        }

        if (scheme !in allowedSchemes) {
            Log.w(TAG, "Scheme not in allowlist: $scheme")
            return false
        }

        val uri = try {
            urlString.toUri()
        } catch (e: Exception) {
            Log.w(TAG, "Malformed external scheme URI: origin=${safeHost(urlString)}", e)
            return false
        }

        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)

        val pm = context.packageManager
        val resolveInfos = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, android.content.pm.PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        if (resolveInfos.isEmpty()) {
            Log.w(TAG, "No activity available to handle scheme: $scheme origin=${safeHost(urlString)}")
            return false
        }

        return try {
            context.startActivity(intent)
            true
        } catch (e: android.content.ActivityNotFoundException) {
            Log.w(TAG, "ActivityNotFoundException for scheme: $scheme", e)
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException for scheme: $scheme", e)
            false
        } catch (e: Exception) {
            Log.w(TAG, "Failed to handle external scheme: $scheme", e)
            false
        }
    }

    fun getAllowedOrigins(): List<String> = allowedOrigins
    fun getAllowedSchemes(): Set<String> = allowedSchemes

    /**
     * ADR-0026: Check if an HTTPS subresource origin is allowed.
     *
     * Returns:
     * - `null` when the filter is inactive (subresourceOrigins was absent in config)
     * - `true` when the origin is in the allowlist
     * - `false` when the origin is blocked (either block-all mode or not in allowlist)
     */
    fun isSubresourceOriginAllowed(urlString: String): Boolean? {
        val list = subresourceOrigins ?: return null

        // Block-all mode: empty list means everything is blocked
        if (list.isEmpty()) return false

        return try {
            val scheme = extractScheme(urlString)?.lowercase()
            if (scheme != "https") return null
            val host = extractHost(urlString)?.lowercase() ?: return false
            isSubresourceHostAllowed(host, list)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * ADR-0026: Check if a blocked subresource origin is in the silence list.
     * When true, the request is still blocked (403) but no snackbar is shown.
     */
    fun isSubresourceSilenced(urlString: String): Boolean {
        if (subresourceBlockSilence.isEmpty()) return false
        return try {
            val host = extractHost(urlString)?.lowercase() ?: return false
            isSilenceHostMatch(host)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * F-13: avoid logging full URLs (which may carry PII / tokens). Return only the host
     * (or the scheme for non-http URLs) so the log line remains useful without leaking
     * the full path / query string.
     */
    private fun safeHost(url: String): String {
        return try {
            val parsed = url.toUri()
            val host = parsed.host
            if (!host.isNullOrEmpty()) host else parsed.scheme.orEmpty()
        } catch (_: Exception) {
            extractScheme(url) ?: "unknown"
        }
    }

    private fun isHostAllowed(host: String): Boolean {
        for (allowedOrigin in allowedOrigins) {
            val pattern = allowedOrigin.trim().lowercase()
            if (matchesHostname(host, pattern)) {
                return true
            }
        }
        return false
    }

    private fun matchesHostname(host: String, pattern: String): Boolean {
        val normalizedPattern = pattern.trim().lowercase()
        val patternHost = extractHost(normalizedPattern) ?: normalizedPattern

        // F-28 per ADR-0017: check the *host portion* for the `*.` prefix,
        // not the full pattern. AppGenerator emits the full origin form
        // `https://*.example.com`, so `patternHost` is `*.example.com` and
        // the wildcard branch is reachable via a validated config.
        return if (patternHost.startsWith("*.")) {
            val wildcardDomain = patternHost.substring(2)
            val wildcardHost = extractHost(wildcardDomain) ?: wildcardDomain
            host.endsWith(".$wildcardHost")
        } else {
            host == patternHost
        }
    }

    private fun loadAllowedOrigins(): List<String> {
        val fromConfig = getFromAppConfigList("ALLOWED_ORIGINS")
        val fromPrefs = loadFromPrefs(ALLOWED_ORIGINS_KEY)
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

    // =====================================================================
    // ADR-0026: subresource origin matching
    // =====================================================================

    private fun isSubresourceHostAllowed(host: String, list: List<String>): Boolean {
        for (origin in list) {
            val pattern = origin.trim().lowercase()
            val patternHost = extractHost(pattern) ?: pattern
            if (matchesSubresourceHostname(host, patternHost)) {
                return true
            }
        }
        return false
    }

    private fun matchesSubresourceHostname(host: String, patternHost: String): Boolean {
        if (patternHost.startsWith("*.")) {
            val wildcardDomain = patternHost.substring(2)
            return host.endsWith(".$wildcardDomain")
        }
        return host == patternHost
    }

    private fun isSilenceHostMatch(host: String): Boolean {
        for (pattern in subresourceBlockSilence) {
            val silenceHost = pattern.trim().lowercase()
            if (silenceHost.startsWith("*.")) {
                if (host.endsWith(("." + silenceHost.substring(2)))) return true
            } else {
                if (host == silenceHost) return true
            }
        }
        return false
    }

    private fun loadSubresourceOrigins(): List<String>? {
        return getFromAppConfigNullableList("SUBRESOURCE_ORIGINS")
    }

    private fun loadSubresourceBlockSilence(): List<String> {
        return getFromAppConfigNullableList("SUBRESOURCE_BLOCK_SILENCE") ?: emptyList()
    }
}