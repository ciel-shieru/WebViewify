package app.webview.origin

import java.net.URI
import java.util.Locale

/** Canonical HTTPS authority shared by config validation and the WebView runtime. */
data class HttpsOrigin(val host: String, val port: Int, val wildcard: Boolean = false) {
    fun matches(actual: HttpsOrigin): Boolean = !actual.wildcard && port == actual.port &&
        if (wildcard) actual.host.endsWith(".$host") else host == actual.host

    companion object {
        private val hostPattern = Regex("[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?(?:\\.[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?)*")
        private val numericHex = Regex("0x[0-9a-f]*")

        /** [configured] requires an origin only and permits a leading wildcard. */
        fun parse(value: String, configured: Boolean = false): HttpsOrigin? {
            if (!value.startsWith("https://", ignoreCase = !configured)) return null
            val wildcard = configured && value.startsWith("https://*.")
            val normalized = if (wildcard) value.replaceFirst("*.", "wildcard.") else value
            return try {
                val uri = URI(normalized)
                val authority = uri.rawAuthority ?: return null
                val rawHost = uri.host ?: return null
                val host = (if (wildcard) rawHost.removePrefix("wildcard.") else rawHost).lowercase(Locale.ROOT)
                if (!uri.scheme.equals("https", true) || uri.rawUserInfo != null || host.length > 253 ||
                    host.split('.').any { it.length > 63 } || !hostPattern.matches(host) ||
                    uri.port !in -1..65535 || uri.port == 0 || authority.endsWith(":") ||
                    (configured && (!uri.rawPath.isNullOrEmpty() || uri.rawQuery != null || uri.rawFragment != null))) return null
                val last = host.substringAfterLast('.')
                if (last.all { it in '0'..'9' } || numericHex.matches(last)) return null
                HttpsOrigin(host, if (uri.port == -1) 443 else uri.port, wildcard)
            } catch (_: Exception) { null }
        }
    }
}
