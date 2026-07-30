package app.webview.generator.config

import org.yaml.snakeyaml.Yaml
import java.io.File
import java.io.Reader

object ConfigParser {

    private val REMOVED_KEYS = setOf("appLinks", "customTabs")

    fun parse(file: File): WebViewAppConfig {
        val content = file.readText()
        checkNoRemovedKeysInContent(content)
        val yaml = Yaml()
        val root = yaml.load(content) as? Map<*, *>
            ?: throw IllegalArgumentException("Config file is empty or not a mapping: ${file.path}")
        return parseConfig(root)
    }

    fun parse(reader: Reader): WebViewAppConfig {
        val content = reader.readText()
        checkNoRemovedKeysInContent(content)
        val yaml = Yaml()
        val root = yaml.load(content) as? Map<*, *>
            ?: throw IllegalArgumentException("Config is empty or not a mapping")
        return parseConfig(root)
    }

    fun parse(content: String): WebViewAppConfig {
        checkNoRemovedKeysInContent(content)
        val yaml = Yaml()
        val root = yaml.load(content) as? Map<*, *>
            ?: throw IllegalArgumentException("Config is empty or not a mapping")
        return parseConfig(root)
    }

    private fun checkNoRemovedKeysInContent(content: String) {
        for (key in REMOVED_KEYS) {
            if (content.contains("$key:") || content.contains(" $key:")) {
                throw IllegalArgumentException(
                    "'$key' has been removed; see ADR-0006. Use 'passkeys.enabled' for in-WebView authentication."
                )
            }
        }
    }

    private fun parseConfig(root: Map<*, *>): WebViewAppConfig {
        val appMap = castMap(root["app"]) ?: throw IllegalArgumentException("'app' section is required")
        val siteMap = castMap(root["site"]) ?: throw IllegalArgumentException("'site' section is required")

        val app = AppConfig(
            name = castStringNotNull(appMap["name"]),
            applicationId = castStringNotNull(appMap["applicationId"]),
            versionName = castStringNotNull(appMap["versionName"]),
            versionCode = castIntNotNull(appMap["versionCode"])
        )

        val site = SiteConfig(
            startUrl = castStringNotNull(siteMap["startUrl"]),
            allowedOrigins = castListNotNull(siteMap["allowedOrigins"])
                .map { castStringNotNull(it) },
            allowedSchemes = castListOrNull(siteMap["allowedSchemes"])
                ?.map { castStringNotNull(it) }
                ?: emptyList(),
            // ADR-0026: three-state semantics:
            // - key absent → null (filter inactive)
            // - key present, empty list → emptyList() (block all)
            // - key present, non-empty → list of origins (allow only listed)
            subresourceOrigins = castListOrNull(siteMap["subresourceOrigins"])
                ?.map { castStringNotNull(it) },
            subresourceBlockSilence = castListOrNull(siteMap["subresourceBlockSilence"])
                ?.map { castStringNotNull(it) }
        )

        val webView = parseWebViewConfig(castMapOrNull(root["webView"]))
        val permissions = castListOrNull(root["permissions"])
            ?.map { castStringNotNull(it) }
            ?: listOf("internet")

        val pushNotifications = parsePushNotificationsConfig(castMapOrNull(root["pushNotifications"]))
        val passkeys = parsePasskeysConfig(castMapOrNull(root["passkeys"]))
        val nativeUi = parseNativeUiConfig(castMapOrNull(root["nativeUi"]))
        val signing = parseSigningConfig(castMapOrNull(root["signing"]))
        val branding = parseBrandingConfig(castMapOrNull(root["branding"]))

        return WebViewAppConfig(
            app = app,
            site = site,
            webView = webView,
            permissions = permissions,
            pushNotifications = pushNotifications,
            passkeys = passkeys,
            nativeUi = nativeUi,
            signing = signing,
            branding = branding
        )
    }

    private fun parseWebViewConfig(map: Map<*, *>?): WebViewConfig {
        if (map == null) return WebViewConfig()
        return WebViewConfig(
            javaScriptEnabled = castBoolOrNull(map["javaScriptEnabled"]) ?: true,
            domStorageEnabled = castBoolOrNull(map["domStorageEnabled"]) ?: true,
            databaseEnabled = castBoolOrNull(map["databaseEnabled"]) ?: true,
            enableDownloads = castBoolOrNull(map["enableDownloads"]) ?: false,
            allowFileAccess = castBoolOrNull(map["allowFileAccess"]) ?: false,
            allowContentAccess = castBoolOrNull(map["allowContentAccess"]) ?: false,
            mixedContentMode = castStringOrNull(map["mixedContentMode"]) ?: "never",
            safeBrowsing = castBoolOrNull(map["safeBrowsing"]) ?: true,
            allowThirdPartyCookies = castBoolOrNull(map["allowThirdPartyCookies"]) ?: false,
            mediaPlaybackRequiresUserGesture = castBoolOrNull(map["mediaPlaybackRequiresUserGesture"]) ?: true,
            zoom = castBoolOrNull(map["zoom"]) ?: true,
            allowThirdPartyCookiesJustification = castStringOrNull(map["allowThirdPartyCookiesJustification"]),
            enableDownloadsJustification = castStringOrNull(map["enableDownloadsJustification"])
        )
    }

    private fun parsePushNotificationsConfig(map: Map<*, *>?): PushNotificationsConfig {
        if (map == null) return PushNotificationsConfig()
        return PushNotificationsConfig(
            enabled = castBoolOrNull(map["enabled"]) ?: false,
            mode = castStringOrNull(map["mode"]) ?: castStringOrNull(map["provider"]) ?: "none",
            nativeProvider = castStringOrNull(map["nativeProvider"]) ?: "none",
            registrationEndpoint = castStringOrNull(map["registrationEndpoint"]),
            allowedOrigins = castListOrNull(map["allowedOrigins"])
                ?.map { castStringNotNull(it) }
                ?: emptyList()
        )
    }

    private fun parsePasskeysConfig(map: Map<*, *>?): PasskeysConfig {
        if (map == null) return PasskeysConfig()
        return PasskeysConfig(
            enabled = castBoolOrNull(map["enabled"]) ?: false,
            relyingPartyId = castStringOrNull(map["relyingPartyId"])
        )
    }

    private fun parseNativeUiConfig(map: Map<*, *>?): NativeUiConfig {
        if (map == null) return NativeUiConfig()
        return NativeUiConfig(
            topBar = castBoolOrNull(map["topBar"]) ?: false,
            pullToRefresh = castBoolOrNull(map["pullToRefresh"]) ?: true,
            offlineScreen = castBoolOrNull(map["offlineScreen"]) ?: true,
            pipEnabled = castBoolOrNull(map["pipEnabled"]) ?: false,
            clearDataAffordance = castBoolOrNull(map["clearDataAffordance"]) ?: false,
            systemBarGradient = castBoolOrNull(map["systemBarGradient"]) ?: false,
            backgroundActivity = castBoolOrNull(map["backgroundActivity"]) ?: true,
            restoreLastUrlAfterClose = castBoolOrNull(map["restoreLastUrlAfterClose"]) ?: true,
            defaultZoom = parseOrientationZoomConfig(castMapOrNull(map["defaultZoom"])),
            defaultFullscreen = parseOrientationFullscreenConfig(castMapOrNull(map["defaultFullscreen"]))
        )
    }

    private fun parseOrientationZoomConfig(map: Map<*, *>?): OrientationZoomConfig? {
        if (map == null) return null
        return OrientationZoomConfig(
            vertical = castIntOrNull(map["vertical"]),
            horizontal = castIntOrNull(map["horizontal"])
        )
    }

    private fun parseOrientationFullscreenConfig(map: Map<*, *>?): OrientationFullscreenConfig? {
        if (map == null) return null
        return OrientationFullscreenConfig(
            vertical = castBoolOrNull(map["vertical"]),
            horizontal = castBoolOrNull(map["horizontal"])
        )
    }

    private fun parseSigningConfig(map: Map<*, *>?): SigningConfig {
        if (map == null) return SigningConfig()
        return SigningConfig(
            keyAlias = castStringOrNull(map["keyAlias"])
        )
    }

    private fun parseBrandingConfig(map: Map<*, *>?): BrandingConfig {
        if (map == null) return BrandingConfig()
        return BrandingConfig(
            icon = castStringOrNull(map["icon"])
        )
    }

    private fun castMap(value: Any?): Map<*, *>? {
        return value as? Map<*, *>
    }

    private fun castMapOrNull(value: Any?): Map<*, *>? {
        return value as? Map<*, *>
    }

    private fun castStringNotNull(value: Any?): String {
        checkNotNull(value) { "Expected String but got null" }
        return value.toString()
    }

    private fun castStringOrNull(value: Any?): String? {
        if (value == null || value == "null" || value == "~") return null
        return value.toString()
    }

    private fun castIntNotNull(value: Any?): Int {
        checkNotNull(value) { "Expected Int but got null" }
        return if (value is Int) value
        else if (value is Number) value.toInt()
        else value.toString().toInt()
    }

    private fun castIntOrNull(value: Any?): Int? {
        if (value == null || value == "null" || value == "~") return null
        return if (value is Int) value
        else if (value is Number) value.toInt()
        else value.toString().toIntOrNull()
    }

    private fun castBoolOrNull(value: Any?): Boolean? {
        if (value == null) return null
        return if (value is Boolean) value
        else if (value is String) value.toBoolean()
        else throw IllegalArgumentException("Expected Boolean but got ${value.javaClass.simpleName}")
    }

    private fun castListNotNull(value: Any?): List<*> {
        checkNotNull(value) { "Expected List but got null" }
        return value as? List<*>
            ?: throw IllegalArgumentException("Expected List but got ${value.javaClass.simpleName}")
    }

    private fun castListOrNull(value: Any?): List<*>? {
        return value as? List<*>
    }
}
