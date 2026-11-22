package app.webview.generator.config

import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertEquals

class StrictConfigParserTest {
    private val valid = """
        app:
          name: Example
          applicationId: app.webview.example
          versionName: '1.0'
          versionCode: 1
        site:
          startUrl: https://example.com/
          allowedOrigins: [https://example.com]
    """.trimIndent()

    @Test fun acceptsOrdinaryConfig() {
        assertEquals("Example", ConfigParser.parse(valid).app.name)
    }

    @Test fun rejectsDuplicateKeys() {
        assertFailsWith<Exception> { ConfigParser.parse(valid.replace("name: Example", "name: Example\n  name: Other")) }
    }

    @Test fun rejectsUnknownKeysAndWrongTypes() {
        assertFailsWith<Exception> { ConfigParser.parse(valid + "\nwebView:\n  safeBrowsng: true") }
        assertFailsWith<Exception> { ConfigParser.parse(valid + "\nwebView:\n  safeBrowsing: 'false'") }
        assertFailsWith<Exception> { ConfigParser.parse(valid.replace("versionCode: 1", "versionCode: 1.5")) }
        assertFailsWith<Exception> { ConfigParser.parse(valid.replace("allowedOrigins: [https://example.com]", "allowedOrigins: example")) }
    }
    @Test fun rejectsOversizedInputAndExplicitNullForNonNullableFields() {
        assertFailsWith<IllegalArgumentException> { ConfigParser.parse(java.io.StringReader(" ".repeat(1_000_001))) }
        assertFailsWith<IllegalArgumentException> { ConfigParser.parse(valid + "\nwebView:\n  safeBrowsing: null") }
    }

    @Test fun acceptsRemovedKeyTextInsideAComment() {
        assertEquals("Example", ConfigParser.parse(valid + "\n# appLinks: historical comment").app.name)
    }

    @Test fun validatesAndroidVersionBounds() {
        val config = ConfigParser.parse(valid)
        assertEquals(emptyList(), ConfigValidator.validate(config))
        assert(ConfigValidator.validate(config.copy(app = config.app.copy(versionCode = 0))).isNotEmpty())
        assert(ConfigValidator.validate(config.copy(app = config.app.copy(versionName = "bad version"))).isNotEmpty())
    }
    @Test fun preservesQuotedNullableStringsAndValidatesLegacyProvider() {
        for (value in listOf("null", "~")) {
            val config = ConfigParser.parse(valid + "\npushNotifications:\n  registrationEndpoint: '$value'")
            assertEquals(value, config.pushNotifications.registrationEndpoint)
        }
        assertFailsWith<IllegalArgumentException> {
            ConfigParser.parse(valid + "\npushNotifications:\n  mode: none\n  provider: [none]")
        }
        assertEquals("web-push", ConfigParser.parse(valid + "\npushNotifications:\n  provider: web-push").pushNotifications.mode)
    }

    @Test fun rejectsMergeAndCyclesButAcceptsSharedAliases() {
        assertFailsWith<Exception> { ConfigParser.parse(valid + "\nwebView:\n  <<: {safeBrowsing: false}") }
        val aliases = valid.replace("allowedOrigins: [https://example.com]", "allowedOrigins: &origins [https://example.com]\n  subresourceOrigins: *origins")
        assertEquals(listOf("https://example.com"), ConfigParser.parse(aliases).site.subresourceOrigins)
        assertFailsWith<Exception> { ConfigParser.parse(valid.replace("allowedOrigins: [https://example.com]", "allowedOrigins: &loop [*loop]")) }
        val oversized = (1..10_001).joinToString(",") { "https://example.com" }
        assertFailsWith<Exception> { ConfigParser.parse(valid.replace("[https://example.com]", "[$oversized]")) }
    }
}
