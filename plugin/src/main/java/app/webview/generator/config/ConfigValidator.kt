package app.webview.generator.config

import java.io.File
import java.net.URL

object ConfigValidator {

    private val PACKAGE_NAME_REGEX = Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+")

    // F-19 / F-28 per ADR-0017: optionally accept the `*.prefix` host form so
    // validator and runtime agree on wildcard semantics. Bare `*`, `*.*`, and
    // nested wildcards (`*.*.example.com`) are still rejected.
    private val HTTPS_ORIGIN_REGEX = Regex(
        "^https://(\\*\\.)?[a-zA-Z0-9]([a-zA-Z0-9-]*[a-zA-Z0-9])?(\\.[a-zA-Z0-9]([a-zA-Z0-9-]*[a-zA-Z0-9])?)*(:\\d{1,5})?$"
    )

    private val HTTPS_URL_REGEX = Regex("^https://[^ ]+$")

    private val VALID_MIXED_CONTENT_MODES = setOf("never", "always", "compatibility")

    private val VALID_PUSH_MODES = setOf("none", "web-push", "native")

    // Non-GMS native push providers allowed by ADR-0017. FCM/GMS providers
    // were removed by ADR-0010 (audit F-07/F-32); this allowlist is the
    // forward-compatible gate.
    private val ALLOWED_NATIVE_PUSH_PROVIDERS = setOf("none", "unifiedpush")

    private val KNOWN_PERMISSION_SHORTHANDS = setOf(
        "internet",
        "network_state",
        "microphone",
        "camera",
        "coarse_location",
        "fine_location"
    )

    // F-11 / F-10 per ADR-0017: justification strings must be non-trivial.
    private const val MIN_JUSTIFICATION_LENGTH = 10
    private val FORBIDDEN_JUSTIFICATION_SENTINELS = setOf("test", "none", "n/a", "todo", "fixme", "placeholder")

    // Keys that were removed by ADR-0006
    private val REMOVED_KEYS = setOf("appLinks", "customTabs")

    fun validate(configs: List<Pair<String, WebViewAppConfig>>): List<String> {
        val errors = mutableListOf<String>()

        for ((label, config) in configs) {
            val prefix = if (label.isBlank()) "" else "[$label] "
            errors.addAll(validate(config).map { "$prefix$it" })
        }

        val appIds = configs.map { it.second.app.applicationId }
        if (appIds.size != appIds.toSet().size) {
            val duplicates = appIds.groupingBy { it }.eachCount().filter { it.value > 1 }.keys
            errors.addAll(duplicates.map { "Duplicate applicationId: $it" })
        }

        return errors
    }

    fun validate(config: WebViewAppConfig): List<String> {
        val errors = mutableListOf<String>()

        if (config.app.name.codePoints().anyMatch { c -> c !in 0x20..0xD7FF && c !in 0xE000..0xFFFD && c !in 0x10000..0x10FFFF && c != 0x09 && c != 0x0A && c != 0x0D }) {
            errors.add("app.name contains characters not permitted in XML")
        }
        if (!Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}").matches(config.app.versionName)) {
            errors.add("versionName must use 1-64 ASCII letters, digits, dots, underscores, plus or hyphen")
        }
        if (config.app.versionCode !in 1..2_100_000_000) errors.add("versionCode must be between 1 and 2100000000")
        validateApplicationId(config, errors)
        validateStartUrl(config, errors)
        validateAllowedOrigins(config, errors)
        validateWildcardOrigins(config, errors)
        validateStartUrlInAllowedOrigins(config, errors)
        validateSubresourceOrigins(config, errors)
        validateSubresourceWildcardOrigins(config, errors)
        validateRelyingPartyId(config, errors)
        validatePasskeysEnabled(config, errors)
        validatePasskeysCertAvailable(config, errors)
        validateMixedContentMode(config, errors)
        validatePermissionsList(config, errors)
        validatePushRequirements(config, errors)
        validateThirdPartyCookiesJustification(config, errors)
        validateDownloadJustification(config, errors)
        validateDefaultZoom(config, errors)

        return errors
    }

    private fun validateApplicationId(config: WebViewAppConfig, errors: MutableList<String>) {
        if (!PACKAGE_NAME_REGEX.matches(config.app.applicationId)) {
            errors.add("applicationId must be a valid Android package name (lowercase letters, digits, underscores; must start with a letter; at least two dot-separated segments): ${config.app.applicationId}")
        }
    }

    private fun validateStartUrl(config: WebViewAppConfig, errors: MutableList<String>) {
        if (!HTTPS_URL_REGEX.matches(config.site.startUrl)) {
            errors.add("startUrl must be an absolute HTTPS URL: ${config.site.startUrl}")
            return
        }
        try {
            val url = java.net.URI(config.site.startUrl).toURL()
            if (url.protocol != "https") {
                errors.add("startUrl must use HTTPS: ${config.site.startUrl}")
            }
        } catch (e: Exception) {
            errors.add("startUrl is not a valid URL: ${config.site.startUrl}")
        }
    }

    private fun validateAllowedOrigins(config: WebViewAppConfig, errors: MutableList<String>) {
        for (origin in config.site.allowedOrigins) {
            if (!validOrigin(origin)) {
                errors.add("allowedOrigins entry must be an HTTPS origin without path, query, or fragment: $origin")
            }
        }
    }

    /**
     * F-19 §4a / F-28 per ADR-0017: allow `*.exact-host` wildcards only when
     * the non-wildcard parent is itself in `allowedOrigins`, with up to 1
     * wildcard level. Disallow bare `*`, `*.*`, and nested wildcards.
     */
    private fun validateWildcardOrigins(config: WebViewAppConfig, errors: MutableList<String>) {
        val allowedHosts = config.site.allowedOrigins
            .filter { validOrigin(it) && !isWildcardOrigin(it) }
            .map { originKey(it) }
            .toSet()

        for (origin in config.site.allowedOrigins) {
            if (!isWildcardOrigin(origin) || !validOrigin(origin)) continue
            val hostPart = origin.removePrefix("https://").substringBefore(":")
            // The valid form is `*.host.tld` — exactly one `*.` at the start.
            // Reject any other `*` in the host (e.g. `*.*.example.com`).
            val bodyAfterWildcard = hostPart.removePrefix("*.")
            if (hostPart != "*.$bodyAfterWildcard" || bodyAfterWildcard.contains('*')) {
                errors.add("Wildcard origin '$origin' may only have one wildcard level (e.g. 'https://*.example.com')")
                continue
            }
            val wildcardDomain = bodyAfterWildcard
            if (wildcardDomain.isBlank() || wildcardDomain == "*") {
                errors.add("Wildcard origin '$origin' must include a non-wildcard parent host")
                continue
            }
            if (originKey(origin.replace("*.", "")) !in allowedHosts) {
                errors.add("Wildcard origin '$origin' requires its non-wildcard parent '$wildcardDomain' to be in allowedOrigins")
            }
        }
    }

    private fun isWildcardOrigin(origin: String): Boolean {
        return origin.startsWith("https://*.")
    }

    private fun validateStartUrlInAllowedOrigins(config: WebViewAppConfig, errors: MutableList<String>) {
        try {
            val startUri = java.net.URI(config.site.startUrl)
            val startHost = startUri.host
            val startPort = if (startUri.port == -1) 443 else startUri.port
            val valid = startHost != null && !startHost.substringAfterLast('.').let { it.all(Char::isDigit) || it.matches(Regex("0[xX][0-9a-fA-F]*")) } && startUri.rawUserInfo == null && startUri.rawAuthority?.endsWith(":") != true && startPort in 1..65535 &&
                config.site.allowedOrigins.any { origin ->
                    if (!validOrigin(origin)) false else {
                        val wildcard = isWildcardOrigin(origin)
                        val parsed = java.net.URI(origin.replace("*.", ""))
                        val port = if (parsed.port == -1) 443 else parsed.port
                        port == startPort && if (wildcard) startHost.lowercase().endsWith("." + parsed.host.lowercase())
                        else startHost.equals(parsed.host, ignoreCase = true)
                    }
                }
            if (!valid) errors.add("startUrl host must be in allowedOrigins")
        } catch (e: Exception) {
        }
    }

    private fun validateRelyingPartyId(config: WebViewAppConfig, errors: MutableList<String>) {
        if (config.passkeys.relyingPartyId != null) {
            val rpId = config.passkeys.relyingPartyId
            val allowedHosts = config.site.allowedOrigins
                .filter { HTTPS_ORIGIN_REGEX.matches(it) }
                .map { extractHost(it) }

            val rpHost = rpId.removePrefix("*.")

            if (rpId !in allowedHosts && rpHost !in allowedHosts) {
                errors.add("relyingPartyId must match an allowed origin: '$rpId' does not match any origin in allowedOrigins")
            }
        }
    }

    private fun validatePasskeysEnabled(config: WebViewAppConfig, errors: MutableList<String>) {
        if (config.passkeys.enabled && config.passkeys.relyingPartyId == null) {
            errors.add("Passkeys cannot be enabled without a relyingPartyId")
        }
    }

    /**
     * F-19 §4d per ADR-0017: passkey-enabled release builds must have a real
     * signing cert fingerprint. The check is: either `KEYSTORE_PATH` env var
     * points at an existing keystore OR `generated/<slug>/build/signing.jks`
     * exists.
     *
     * The "release build" gate is implemented as: only fire the rule when the
     * `KEYSTORE_PATH` env var is set, or when `generated/<slug>/build/signing.jks`
     * is present. In a debug/dev context (no `KEYSTORE_PATH` and no project
     * keystore), the rule is a no-op — debug builds are permitted to ship with
     * the `00:00:...` placeholder until ADR-0019's `finalizeAssetLinks` task
     * regenerates `assetlinks.json` for release builds (per the ADR-0017
     * "release-build-only" consequence).
     *
     * ADR-0019's `finalizeAssetLinks` task regenerates `assetlinks.json` with
     * the real fingerprint after `assembleRelease`; this rule is the
     * validation-time guard that makes ADR-0019's task meaningful.
     */
    private fun validatePasskeysCertAvailable(config: WebViewAppConfig, errors: MutableList<String>) {
        if (!config.passkeys.enabled) return

        val keystoreFromEnv = System.getenv("KEYSTORE_PATH")
        val projectKeystore = run {
            val slug = config.app.applicationId.substringAfterLast(".")
            File("generated/$slug/build/signing.jks")
        }

        // Debug-build gate: if neither KEYSTORE_PATH is set nor a project
        // keystore is present, skip the rule entirely.
        if (keystoreFromEnv.isNullOrEmpty() && !projectKeystore.isFile) return

        val keystoreFile = if (!keystoreFromEnv.isNullOrEmpty()) {
            File(keystoreFromEnv)
        } else {
            projectKeystore
        }

        if (!keystoreFile.isFile) {
            errors.add(
                "Passkeys enabled but no signing keystore available. Passkeys require the " +
                "release signing-cert fingerprint in assetlinks.json (per ADR-0019). Set " +
                "KEYSTORE_PATH or place a keystore at generated/<slug>/build/signing.jks."
            )
        }
    }

    private fun validateMixedContentMode(config: WebViewAppConfig, errors: MutableList<String>) {
        if (config.webView.mixedContentMode !in VALID_MIXED_CONTENT_MODES) {
            errors.add("mixedContentMode must be one of: never, always, compatibility. Got: '${config.webView.mixedContentMode}'")
        } else if (config.webView.mixedContentMode != "never") {
            val justification = config.webView.mixedContentJustification
            if (justification.isNullOrBlank()) errors.add("webView.mixedContentJustification is required for mixed content")
            else validateJustification(justification, "mixedContentJustification", errors)
        }
    }

    /**
     * F-19 §4b per ADR-0017: restrict `permissions` entries to the
     * `ManifestGenerator.mapPermissions` shorthand set. Reject unknown strings
     * with an actionable error.
     */
    private fun validatePermissionsList(config: WebViewAppConfig, errors: MutableList<String>) {
        if ("fine_location" in config.permissions && "coarse_location" !in config.permissions) {
            errors.add("fine_location requires coarse_location for Android runtime permission requests")
        }
        for (perm in config.permissions) {
            if (perm in KNOWN_PERMISSION_SHORTHANDS) continue
            errors.add(
                "Unknown permission shorthand '$perm'. Known shorthands: ${KNOWN_PERMISSION_SHORTHANDS.sorted().joinToString(", ")}. "
            )
        }
    }

    /**
     * Push delivery is not implemented, so enabled configurations are rejected.
     * Validate legacy fields as well to give actionable configuration errors.
     */
    private fun validatePushRequirements(config: WebViewAppConfig, errors: MutableList<String>) {
        val push = config.pushNotifications
        if (!push.enabled) return
        errors.add("pushNotifications.enabled is unsupported: no web or native push transport is implemented")

        if (push.mode !in VALID_PUSH_MODES) {
            errors.add("pushNotifications.mode must be one of: ${VALID_PUSH_MODES.sorted().joinToString(", ")}. Got: '${push.mode}'")
        }

        if (push.mode == "native") {
            val endpoint = push.registrationEndpoint
            if (endpoint.isNullOrBlank() || !HTTPS_URL_REGEX.matches(endpoint)) {
                errors.add("pushNotifications.mode 'native' requires a non-empty https registrationEndpoint")
            }
            if (push.nativeProvider !in ALLOWED_NATIVE_PUSH_PROVIDERS) {
                errors.add(
                    "pushNotifications.nativeProvider '${push.nativeProvider}' is not allowed. " +
                    "GMS-only providers (e.g. fcm) were removed by ADR-0010. " +
                    "Allowed non-GMS providers: ${ALLOWED_NATIVE_PUSH_PROVIDERS.sorted().joinToString(", ")}."
                )
            }
        }
    }

    /**
     * F-11 §2 per ADR-0017: if `allowThirdPartyCookies: true`, the config
     * must carry a non-empty, non-sentinel justification string.
     */
    private fun validateThirdPartyCookiesJustification(config: WebViewAppConfig, errors: MutableList<String>) {
        if (!config.webView.allowThirdPartyCookies) return
        val just = config.webView.allowThirdPartyCookiesJustification
        if (just.isNullOrBlank()) {
            errors.add(
                "webView.allowThirdPartyCookies is true but no allowThirdPartyCookiesJustification " +
                "was provided. ADR-0001 requires an explicit justification string (length >= $MIN_JUSTIFICATION_LENGTH)."
            )
            return
        }
        validateJustification(just, "allowThirdPartyCookiesJustification", errors)
    }

    /**
     * F-10 §1b per ADR-0017: if `enableDownloads: true`, the config must
     * carry a non-empty, non-sentinel justification string.
     */
    private fun validateDownloadJustification(config: WebViewAppConfig, errors: MutableList<String>) {
        if (!config.webView.enableDownloads) return
        val just = config.webView.enableDownloadsJustification
        if (just.isNullOrBlank()) {
            errors.add(
                "webView.enableDownloads is true but no enableDownloadsJustification was provided. " +
                "ADR-0001 requires an explicit justification string (length >= $MIN_JUSTIFICATION_LENGTH)."
            )
            return
        }
        validateJustification(just, "enableDownloadsJustification", errors)
    }

    private fun validateJustification(value: String, field: String, errors: MutableList<String>) {
        val trimmed = value.trim()
        if (trimmed.length < MIN_JUSTIFICATION_LENGTH) {
            errors.add(
                "webView.$field must be at least $MIN_JUSTIFICATION_LENGTH characters of substantive text. " +
                "Got: '${value.take(40)}'"
            )
            return
        }
        val lowered = trimmed.lowercase()
        // Reject values whose words are entirely forbidden sentinels (e.g.
        // "placeholder", "test justification", "todo: fill in"), but allow
        // substantive text that contains a sentinel word in passing
        // (e.g. "this is a non-test justification for the X feature").
        val tokens = lowered.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isNotEmpty() && tokens.all { it in FORBIDDEN_JUSTIFICATION_SENTINELS || it.matches(Regex("[\\W_]+")) }) {
            errors.add(
                "webView.$field is composed entirely of forbidden sentinel tokens " +
                "(${tokens.joinToString(", ")}). Provide a substantive justification."
            )
        }
    }

    /**
     * ADR-0025: validate `nativeUi.defaultZoom` values are in [1, 100].
     */
    private fun validateDefaultZoom(config: WebViewAppConfig, errors: MutableList<String>) {
        val zoom = config.nativeUi.defaultZoom ?: return
        if (zoom.vertical != null && zoom.vertical !in 1..100) {
            errors.add("nativeUi.defaultZoom.vertical must be an integer in [1, 100]. Got: ${zoom.vertical}")
        }
        if (zoom.horizontal != null && zoom.horizontal !in 1..100) {
            errors.add("nativeUi.defaultZoom.horizontal must be an integer in [1, 100]. Got: ${zoom.horizontal}")
        }
    }

    // =====================================================================
    // ADR-0026: subresource origin validation
    // =====================================================================

    /**
     * ADR-0026: validate subresource origin entries are HTTPS origins with
     * no path, query, or fragment. The three-state semantics mean we only
     * validate when the field is present (null or non-null list). When null
     * (absent), the filter is inactive and no validation is needed.
     */
    private fun validateSubresourceOrigins(config: WebViewAppConfig, errors: MutableList<String>) {
        val subresourceOrigins = config.site.subresourceOrigins ?: return
        for (origin in subresourceOrigins) {
            if (!validOrigin(origin)) {
                errors.add("subresourceOrigins entry must be an HTTPS origin without path, query, or fragment: $origin")
            }
        }
    }

    /**
     * ADR-0026: validate wildcard subresource origins follow the same rules
     * as navigation wildcards — a single wildcard level, non-wildcard parent
     * must be present in the subresource origins list.
     */
    private fun validateSubresourceWildcardOrigins(config: WebViewAppConfig, errors: MutableList<String>) {
        val subresourceOrigins = config.site.subresourceOrigins ?: return

        val allowedHosts = subresourceOrigins
            .filter { validOrigin(it) && !isWildcardOrigin(it) }
            .map { originKey(it) }
            .toSet()

        for (origin in subresourceOrigins) {
            if (!isWildcardOrigin(origin) || !validOrigin(origin)) continue
            val hostPart = origin.removePrefix("https://").substringBefore(":")
            val bodyAfterWildcard = hostPart.removePrefix("*.")
            if (hostPart != "*.$bodyAfterWildcard" || bodyAfterWildcard.contains('*')) {
                errors.add("Wildcard subresourceOrigin '$origin' may only have one wildcard level (e.g. 'https://*.example.com')")
                continue
            }
            val wildcardDomain = bodyAfterWildcard
            if (wildcardDomain.isBlank() || wildcardDomain == "*") {
                errors.add("Wildcard subresourceOrigin '$origin' must include a non-wildcard parent host")
                continue
            }
            if (originKey(origin.replace("*.", "")) !in allowedHosts) {
                errors.add("Wildcard subresourceOrigin '$origin' requires its non-wildcard parent '$wildcardDomain' to be in subresourceOrigins")
            }
        }
    }

    private fun validOrigin(origin: String): Boolean {
        if (!HTTPS_ORIGIN_REGEX.matches(origin)) return false
        return try {
            val uri = java.net.URI(origin.replace("*.", ""))
            uri.host != null && !uri.host.substringAfterLast('.').let { it.all(Char::isDigit) || it.matches(Regex("0[xX][0-9a-fA-F]*")) } && uri.rawUserInfo == null && uri.port in -1..65535 && uri.port != 0 &&
                !origin.endsWith(":") && uri.rawPath.isNullOrEmpty() && uri.rawQuery == null && uri.rawFragment == null
        } catch (_: Exception) { false }
    }

    private fun originKey(origin: String): String {
        val uri = java.net.URI(origin)
        return uri.host.lowercase() + ":" + if (uri.port == -1) 443 else uri.port
    }

    private fun extractHost(origin: String): String {
        if (!origin.startsWith("https://")) return origin
        val withoutScheme = origin.substringAfter("https://")
        return withoutScheme.substringBefore(":").substringBefore("/")
    }
}
