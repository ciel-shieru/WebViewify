package app.webview.generator.config

import app.webview.generator.ConfigSchemaGenerator
import kotlinx.schema.generator.json.JsonSchemaConfig
import kotlinx.schema.generator.json.ReflectionClassJsonSchemaGenerator
import kotlinx.serialization.json.Json
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals as eq
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

@DisplayName("ConfigSchemaGenerator")
class ConfigSchemaGeneratorTest {

    private val generator = ReflectionClassJsonSchemaGenerator(Json { prettyPrint = true }, JsonSchemaConfig.Default)
    private val schema: String = generator.generateSchemaString(WebViewAppConfig::class)
    private val root: JSONObject = JSONObject(schema)

    @Test
    @DisplayName("Uses JSON Schema Draft 2020-12")
    fun `uses correct draft`() {
        eq("https://json-schema.org/draft/2020-12/schema", root.getString("\$schema"))
    }

    @Test
    @DisplayName("Has root description")
    fun `root description present`() {
        assertTrue(root.has("description"))
        assertTrue(root.getString("description").contains("WebViewify", ignoreCase = true))
    }

    @Test
    @DisplayName("Root type is object with additionalProperties false")
    fun `root type and constraint`() {
        eq("object", root.getString("type"))
        assertTrue(!root.getBoolean("additionalProperties"))
    }

    @Test
    @DisplayName("Only app and site are required at root level")
    fun `required fields at root`() {
        val required = root.getJSONArray("required")
        val requiredList = (0 until required.length()).map { required.getString(it) }.toSet()
        eq(setOf("app", "site"), requiredList)
    }

    @Test
    @DisplayName("All top-level config keys have properties")
    fun `all top-level keys present`() {
        val properties = root.getJSONObject("properties")
        val expected = setOf(
            "app", "site", "webView", "permissions",
            "pushNotifications", "passkeys", "nativeUi",
            "signing", "branding"
        )
        eq(expected, properties.keySet().toSet())
    }

    @Test
    @DisplayName("Each property has a description")
    fun `every property has description`() {
        val properties = root.getJSONObject("properties")
        for (key in properties.keySet()) {
            val prop = properties.getJSONObject(key)
            assertTrue(prop.has("description"), "$key missing description")
        }
    }

    @Test
    @DisplayName("Nested types use \$ref to \$defs")
    fun `nested refs point to defs`() {
        val properties = root.getJSONObject("properties")
        val defs = root.getJSONObject("\$defs")

        val refKeys = setOf("app", "site", "webView", "pushNotifications", "passkeys", "nativeUi", "signing", "branding")
        for (key in refKeys) {
            val prop = properties.getJSONObject(key)
            assertTrue(prop.has("\$ref"), "$key should have \$ref")
            val ref = prop.getString("\$ref")
            assertTrue(ref.startsWith("#/\$defs/"), "ref should be a def reference")
        }

        // All nested config types should be in \$defs
        val defKeys = defs.keySet().toSet()
        assertTrue(defKeys.any { it.contains("AppConfig") }, "AppConfig missing from \$defs")
        assertTrue(defKeys.any { it.contains("SiteConfig") }, "SiteConfig missing from \$defs")
        assertTrue(defKeys.any { it.contains("WebViewConfig") }, "WebViewConfig missing from \$defs")
        assertTrue(defKeys.any { it.contains("PushNotificationsConfig") }, "PushNotificationsConfig missing from \$defs")
        assertTrue(defKeys.any { it.contains("PasskeysConfig") }, "PasskeysConfig missing from \$defs")
        assertTrue(defKeys.any { it.contains("NativeUiConfig") }, "NativeUiConfig missing from \$defs")
        assertTrue(defKeys.any { it.contains("SigningConfig") }, "SigningConfig missing from \$defs")
        assertTrue(defKeys.any { it.contains("BrandingConfig") }, "BrandingConfig missing from \$defs")
    }

    @Test
    @DisplayName("WebViewConfig has correct defaults for all boolean and string fields")
    fun `webView defaults are correct`() {
        val defs = root.getJSONObject("\$defs")
        val webViewDef = defs.getJSONObject(defs.keySet().find { it.contains("WebViewConfig") })
        val props = webViewDef.getJSONObject("properties")

        eq(true, props.getJSONObject("javaScriptEnabled").getBoolean("default"))
        eq(true, props.getJSONObject("domStorageEnabled").getBoolean("default"))
        eq(false, props.getJSONObject("databaseEnabled").getBoolean("default"))
        eq(false, props.getJSONObject("enableDownloads").getBoolean("default"))
        eq(false, props.getJSONObject("allowFileAccess").getBoolean("default"))
        eq(false, props.getJSONObject("allowContentAccess").getBoolean("default"))
        eq("never", props.getJSONObject("mixedContentMode").getString("default"))
        eq(false, props.getJSONObject("safeBrowsing").getBoolean("default"))
        eq(false, props.getJSONObject("allowThirdPartyCookies").getBoolean("default"))
        eq(true, props.getJSONObject("mediaPlaybackRequiresUserGesture").getBoolean("default"))
        eq(true, props.getJSONObject("zoom").getBoolean("default"))
    }

    @Test
    @DisplayName("PushNotificationsConfig mode defaults to none")
    fun `pushNotification defaults`() {
        val defs = root.getJSONObject("\$defs")
        val pushDef = defs.getJSONObject(defs.keySet().find { it.contains("PushNotificationsConfig") })
        val props = pushDef.getJSONObject("properties")

        eq(false, props.getJSONObject("enabled").getBoolean("default"))
        eq("none", props.getJSONObject("mode").getString("default"))
        eq("none", props.getJSONObject("nativeProvider").getString("default"))
    }

    @Test
    @DisplayName("NativeUiConfig pullToRefresh and offlineScreen default true")
    fun `nativeUi defaults`() {
        val defs = root.getJSONObject("\$defs")
        val uiDef = defs.getJSONObject(defs.keySet().find { it.contains("NativeUiConfig") })
        val props = uiDef.getJSONObject("properties")

        eq(true, props.getJSONObject("pullToRefresh").getBoolean("default"))
        eq(true, props.getJSONObject("offlineScreen").getBoolean("default"))
        eq(false, props.getJSONObject("topBar").getBoolean("default"))
        eq(false, props.getJSONObject("pipEnabled").getBoolean("default"))
    }

    @Test
    @DisplayName("Nullable properties use type union with null")
    fun `nullable properties are union types`() {
        val defs = root.getJSONObject("\$defs")
        val siteDef = defs.getJSONObject(defs.keySet().find { it.contains("SiteConfig") })
        val props = siteDef.getJSONObject("properties")

        val subresourceOrigins = props.getJSONObject("subresourceOrigins")
        val typeArr = subresourceOrigins.getJSONArray("type")
        val types = (0 until typeArr.length()).map { typeArr.getString(it) }.toSet()
        eq(setOf("array", "null"), types)
    }

    @Test
    @DisplayName("Permissions list is schema with string items")
    fun `permissions schema shape`() {
        val properties = root.getJSONObject("properties")
        val permissions = properties.getJSONObject("permissions")
        eq("array", permissions.getString("type"))
        eq("string", permissions.getJSONObject("items").getString("type"))
    }

    @Test
    @DisplayName("AppConfig requires all fields and has no defaults")
    fun `appConfig all required no defaults`() {
        val defs = root.getJSONObject("\$defs")
        val appDef = defs.getJSONObject(defs.keySet().find { it.contains("AppConfig") })
        val required = (0 until appDef.getJSONArray("required").length())
            .map { appDef.getJSONArray("required").getString(it) }
            .toSet()
        eq(setOf("name", "applicationId", "versionName", "versionCode"), required)

        val props = appDef.getJSONObject("properties")
        for (key in props.keySet()) {
            assertTrue(!props.getJSONObject(key).has("default"), "$key should not have a default")
        }
    }

    @Test
    @DisplayName("Schema output is valid JSON")
    fun `schema is valid json`() {
        // If we got this far, the JSONObject constructor didn't throw
        assertTrue(root.length() > 0)
    }
    @Test
    fun `emitted schema matches tracked schema and includes parser constraints`() {
        val output = java.nio.file.Files.createTempFile("webviewify-schema-", ".json").toFile()
        try {
            ConfigSchemaGenerator.main(arrayOf(output.absolutePath))
            val tracked = java.io.File("../config-schema.json")
            eq(tracked.readText(), output.readText())
            val defs = JSONObject(output.readText()).getJSONObject("\$defs")
            val app = defs.getJSONObject("app.webview.generator.config.AppConfig").getJSONObject("properties")
            eq("^[A-Za-z0-9][A-Za-z0-9._+-]{0,63}$", app.getJSONObject("versionName").getString("pattern"))
            eq(1, app.getJSONObject("versionCode").getInt("minimum"))
            val push = defs.getJSONObject("app.webview.generator.config.PushNotificationsConfig").getJSONObject("properties")
            eq("string", push.getJSONObject("provider").getString("type"))
        } finally { output.delete() }
    }
}
