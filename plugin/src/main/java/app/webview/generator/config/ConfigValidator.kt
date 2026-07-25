package app.webview.generator.config

import java.net.URL

object ConfigValidator {

    private val PACKAGE_NAME_REGEX = Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+")

    private val HTTPS_ORIGIN_REGEX = Regex("^https://[a-zA-Z0-9]([a-zA-Z0-9-]*[a-zA-Z0-9])?(\\.[a-zA-Z0-9]([a-zA-Z0-9-]*[a-zA-Z0-9])?)*(:\\d{1,5})?$")

    private val HTTPS_URL_REGEX = Regex("^https://[^ ]+$")

    private val VALID_MIXED_CONTENT_MODES = setOf("never", "always", "compatibility")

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

        validateApplicationId(config, errors)
        validateStartUrl(config, errors)
        validateAllowedOrigins(config, errors)
        validateStartUrlInAllowedOrigins(config, errors)
        validateRelyingPartyId(config, errors)
        validatePasskeysEnabled(config, errors)
        validateMixedContentMode(config, errors)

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
            if (!HTTPS_ORIGIN_REGEX.matches(origin)) {
                errors.add("allowedOrigins entry must be an HTTPS origin without path, query, or fragment: $origin")
            }
        }
    }

    private fun validateStartUrlInAllowedOrigins(config: WebViewAppConfig, errors: MutableList<String>) {
        try {
            val startUri = java.net.URI(config.site.startUrl)
            val startHost = startUri.host
            val allowedHosts = config.site.allowedOrigins
                .filter { HTTPS_ORIGIN_REGEX.matches(it) }
                .map { extractHost(it) }

            if (startHost != null && startHost !in allowedHosts) {
                errors.add("startUrl host must be in allowedOrigins: startUrl host is '$startHost'")
            }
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

    private fun validateMixedContentMode(config: WebViewAppConfig, errors: MutableList<String>) {
        if (config.webView.mixedContentMode !in VALID_MIXED_CONTENT_MODES) {
            errors.add("mixedContentMode must be one of: never, always, compatibility. Got: '${config.webView.mixedContentMode}'")
        }
    }

    private fun extractHost(origin: String): String {
        if (!origin.startsWith("https://")) return origin
        val withoutScheme = origin.substringAfter("https://")
        return withoutScheme.substringBefore(":").substringBefore("/")
    }
}
