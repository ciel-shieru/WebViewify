package app.webview.security

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import app.webview.config.getFromAppConfigList
import app.webview.config.getFromAppConfigNullableList
import app.webview.config.getFromAppConfigSet
import app.webview.runtime.BuildConfig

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

        if (urlString == "about:blank") return true
        val scheme = extractScheme(urlString)?.lowercase() ?: return false
        if (scheme != "https") return scheme in allowedSchemes
        return matchesOrigin(urlString, allowedOrigins)
    }

    private data class HttpsOrigin(val host: String, val port: Int)

    private fun parseHttpsOrigin(value: String, wildcard: Boolean = false): HttpsOrigin? {
        return try {
            val normalized = if (wildcard && value.startsWith("https://*.", ignoreCase = true))
                value.replaceFirst("*.", "wildcard.") else value
            val uri = java.net.URI(normalized)
            if (!uri.scheme.equals("https", true) || uri.rawUserInfo != null || uri.host == null ||
                uri.port !in -1..65535 || uri.port == 0 || uri.rawAuthority?.endsWith(":") == true) return null
            val host = uri.host.lowercase(java.util.Locale.ROOT)
            val lastLabel = host.substringAfterLast('.')
            if (lastLabel.all { it.isDigit() } || lastLabel.matches(Regex("0x[0-9a-f]*"))) return null
            HttpsOrigin(if (normalized != value) "*." + host.removePrefix("wildcard.") else host,
                if (uri.port == -1) 443 else uri.port)
        } catch (_: Exception) { null }
    }

    private fun matchesOrigin(url: String, origins: List<String>): Boolean {
        val actual = parseHttpsOrigin(url) ?: return false
        return origins.any { value ->
            val pattern = parseHttpsOrigin(value, wildcard = true) ?: return@any false
            actual.port == pattern.port && if (pattern.host.startsWith("*.")) {
                actual.host.endsWith("." + pattern.host.substring(2))
            } else actual.host == pattern.host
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

    /** Confirm before opening a deliberately restricted external action. */
    fun handleExternalScheme(urlString: String, context: Context): Boolean {
        val scheme = extractScheme(urlString)?.lowercase(java.util.Locale.ROOT) ?: return false
        if (scheme !in allowedSchemes || scheme !in setOf("mailto", "tel", "sms")) return false
        val activity = context as? android.app.Activity ?: return false
        val raw = urlString.substringAfter(':').substringBefore('?').substringBefore('#')
        val recipient = try { Uri.decode(raw) } catch (_: Exception) { return false }
        if (recipient.isEmpty() || recipient.any { it.isISOControl() }) return false
        val valid = when (scheme) {
            "mailto" -> recipient.length <= 254 && recipient.matches(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"))
            else -> recipient.length <= 32 && recipient.matches(Regex("\\+?[0-9][0-9(). -]*"))
        }
        if (!valid) return false
        val action = if (scheme == "tel") android.content.Intent.ACTION_DIAL else android.content.Intent.ACTION_SENDTO
        val targetScheme = if (scheme == "sms") "smsto" else scheme
        val intent = android.content.Intent(action, Uri.fromParts(targetScheme, recipient, null))
        return try {
            android.app.AlertDialog.Builder(activity)
                .setMessage("Open another app to handle this request?")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    try { activity.startActivity(android.content.Intent.createChooser(intent, null)) }
                    catch (_: Exception) { Log.w(TAG, "External action unavailable") }
                }
                .show()
            true
        } catch (_: Exception) {
            Log.w(TAG, "External action unavailable")
            false
        }
    }

    fun getAllowedOrigins(): List<String> = allowedOrigins.toList()
    fun getAllowedSchemes(): Set<String> = allowedSchemes.toSet()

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

        if (!extractScheme(urlString).equals("https", ignoreCase = true)) return null
        return matchesOrigin(urlString, list)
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
    private fun safeHost(@Suppress("UNUSED_PARAMETER") url: String): String = "redacted"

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
        if (!BuildConfig.DEBUG) return getFromAppConfigNullableList("ALLOWED_ORIGINS") ?: emptyList()
        val fromConfig = getFromAppConfigList("ALLOWED_ORIGINS")
        return fromConfig ?: loadFromPrefs(ALLOWED_ORIGINS_KEY) ?: emptyList()
    }

    private fun loadAllowedSchemes(): Set<String> {
        if (!BuildConfig.DEBUG) return getFromAppConfigNullableList("ALLOWED_SCHEMES")?.toSet() ?: emptySet()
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