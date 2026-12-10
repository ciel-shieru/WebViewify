package app.webview.generator.config

import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.io.File
import java.io.Reader
import java.io.StringReader
import org.yaml.snakeyaml.nodes.Node
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.SequenceNode
import org.yaml.snakeyaml.nodes.Tag

object ConfigParser {

    private const val MAX_CONFIG_CHARS = 1_000_000

    fun parse(file: File): WebViewAppConfig = file.reader(Charsets.UTF_8).use { parse(it) }

    fun parse(reader: Reader): WebViewAppConfig {
        val content = StringBuilder()
        val buffer = CharArray(8192)
        while (true) {
            val n = reader.read(buffer)
            if (n < 0) break
            require(content.length + n <= MAX_CONFIG_CHARS) { "Config exceeds size limit" }
            content.append(buffer, 0, n)
        }
        return parse(content.toString())
    }

    fun parse(content: String): WebViewAppConfig {
        require(content.length <= MAX_CONFIG_CHARS) { "Config exceeds size limit" }
        val node = safeYaml().compose(StringReader(content))
        if (node != null) checkNode(node, java.util.IdentityHashMap())
        val root = safeYaml().load(content) as? Map<*, *>
            ?: throw IllegalArgumentException("Config is empty or not a mapping")
        checkAcyclic(root, java.util.IdentityHashMap(), java.util.IdentityHashMap())
        return parseConfig(root)
    }

    private fun checkNode(node: Node, visited: java.util.IdentityHashMap<Node, Boolean>) {
        if (visited.put(node, true) != null) return
        require(node.tag != Tag.MERGE) { "YAML merge keys are not supported" }
        when (node) {
            is MappingNode -> {
                require(node.value.size <= 10_000) { "YAML mapping exceeds size limit" }
                node.value.forEach { checkNode(it.keyNode, visited); checkNode(it.valueNode, visited) }
            }
            is SequenceNode -> {
                require(node.value.size <= 10_000) { "YAML sequence exceeds size limit" }
                node.value.forEach { checkNode(it, visited) }
            }
        }
    }

    private fun checkAcyclic(value: Any?, active: java.util.IdentityHashMap<Any, Boolean>, visited: java.util.IdentityHashMap<Any, Boolean>) {
        if (value !is Map<*, *> && value !is List<*>) return
        require(!active.containsKey(value)) { "Recursive YAML aliases are not allowed" }
        if (visited.containsKey(value)) return
        active[value] = true
        when (value) {
            is Map<*, *> -> value.forEach { (k, v) -> checkAcyclic(k, active, visited); checkAcyclic(v, active, visited) }
            is List<*> -> value.forEach { checkAcyclic(it, active, visited) }
        }
        active.remove(value)
        visited[value] = true
    }

    private fun safeYaml(): Yaml {
        val options = LoaderOptions().apply {
            isAllowDuplicateKeys = false
            allowRecursiveKeys = false
            maxAliasesForCollections = 20
            codePointLimit = 1_000_000
            nestingDepthLimit = 30
        }
        return Yaml(SafeConstructor(options))
    }

    private val keys = mapOf(
        "root" to setOf("app", "site", "webView", "permissions", "pushNotifications", "passkeys", "nativeUi", "signing", "branding"),
        "app" to setOf("name", "applicationId", "versionName", "versionCode"),
        "site" to setOf("startUrl", "allowedOrigins", "allowedSchemes", "subresourceOrigins", "subresourceBlockSilence"),
        "webView" to setOf("javaScriptEnabled", "domStorageEnabled", "databaseEnabled", "enableDownloads", "allowFileAccess", "allowContentAccess", "mixedContentMode", "safeBrowsing", "allowThirdPartyCookies", "mediaPlaybackRequiresUserGesture", "zoom", "allowThirdPartyCookiesJustification", "enableDownloadsJustification", "mixedContentJustification"),
        "pushNotifications" to setOf("enabled", "mode", "provider", "nativeProvider", "registrationEndpoint", "allowedOrigins"),
        "passkeys" to setOf("enabled", "relyingPartyId"),
        "nativeUi" to setOf("topBar", "pullToRefresh", "offlineScreen", "pipEnabled", "clearDataAffordance", "systemBarGradient", "backgroundActivity", "restoreLastUrlAfterClose", "defaultZoom", "defaultFullscreen"),
        "defaultZoom" to setOf("vertical", "horizontal"), "defaultFullscreen" to setOf("vertical", "horizontal"),
        "signing" to setOf("keyAlias"), "branding" to setOf("icon")
    )

    private fun checkKeys(map: Map<*, *>, section: String) {
        val allowed = keys.getValue(section)
        map.forEach { (key, value) ->
            if (key == "appLinks" || key == "customTabs") throw IllegalArgumentException("'$key' has been removed; see ADR-0006")
            require(key is String && key in allowed) { "Unknown key in $section: $key" }
            val nullable = mapOf(
                "site" to setOf("subresourceOrigins", "subresourceBlockSilence"),
                "webView" to setOf("allowThirdPartyCookiesJustification", "enableDownloadsJustification", "mixedContentJustification"),
                "pushNotifications" to setOf("registrationEndpoint"), "passkeys" to setOf("relyingPartyId"),
                "nativeUi" to setOf("defaultZoom", "defaultFullscreen"),
                "defaultZoom" to setOf("vertical", "horizontal"), "defaultFullscreen" to setOf("vertical", "horizontal"),
                "signing" to setOf("keyAlias"), "branding" to setOf("icon")
            )
            require(value != null || key in nullable[section].orEmpty()) { "$section.$key cannot be null" }
            if (key in keys && key != "root" && value != null) {
                require(value is Map<*, *>) { "$key must be a mapping" }
                checkKeys(value, key)
            }
        }
    }

    private fun parseConfig(root: Map<*, *>): WebViewAppConfig {
        checkKeys(root, "root")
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
            ?: emptyList()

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
            databaseEnabled = castBoolOrNull(map["databaseEnabled"]) ?: false,
            enableDownloads = castBoolOrNull(map["enableDownloads"]) ?: false,
            allowFileAccess = castBoolOrNull(map["allowFileAccess"]) ?: false,
            allowContentAccess = castBoolOrNull(map["allowContentAccess"]) ?: false,
            mixedContentMode = castStringOrNull(map["mixedContentMode"]) ?: "never",
            safeBrowsing = castBoolOrNull(map["safeBrowsing"]) ?: false,
            allowThirdPartyCookies = castBoolOrNull(map["allowThirdPartyCookies"]) ?: false,
            mediaPlaybackRequiresUserGesture = castBoolOrNull(map["mediaPlaybackRequiresUserGesture"]) ?: true,
            zoom = castBoolOrNull(map["zoom"]) ?: true,
            allowThirdPartyCookiesJustification = castStringOrNull(map["allowThirdPartyCookiesJustification"]),
            enableDownloadsJustification = castStringOrNull(map["enableDownloadsJustification"]),
            mixedContentJustification = castStringOrNull(map["mixedContentJustification"])
        )
    }

    private fun parsePushNotificationsConfig(map: Map<*, *>?): PushNotificationsConfig {
        if (map == null) return PushNotificationsConfig()
        val provider = castStringOrNull(map["provider"])
        return PushNotificationsConfig(
            enabled = castBoolOrNull(map["enabled"]) ?: false,
            mode = castStringOrNull(map["mode"]) ?: provider ?: "none",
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
        return value as? String ?: throw IllegalArgumentException("Expected String")
    }

    private fun castStringOrNull(value: Any?): String? {
        if (value == null) return null
        return value as? String ?: throw IllegalArgumentException("Expected String")
    }

    private fun castIntNotNull(value: Any?): Int {
        checkNotNull(value) { "Expected Int but got null" }
        return value as? Int ?: throw IllegalArgumentException("Expected Int")
    }

    private fun castIntOrNull(value: Any?): Int? {
        if (value == null) return null
        return value as? Int ?: throw IllegalArgumentException("Expected Int")
    }

    private fun castBoolOrNull(value: Any?): Boolean? {
        if (value == null) return null
        return value as? Boolean ?: throw IllegalArgumentException("Expected Boolean")
    }

    private fun castListNotNull(value: Any?): List<*> {
        checkNotNull(value) { "Expected List but got null" }
        return value as? List<*>
            ?: throw IllegalArgumentException("Expected List but got ${value.javaClass.simpleName}")
    }

    private fun castListOrNull(value: Any?): List<*>? {
        if (value == null) return null
        return value as? List<*> ?: throw IllegalArgumentException("Expected List")
    }
}
