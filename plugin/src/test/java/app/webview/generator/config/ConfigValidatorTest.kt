package app.webview.generator.config

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@DisplayName("ConfigValidator")
class ConfigValidatorTest {

    private fun validConfig(
        appId: String = "app.webview.test",
        startUrl: String = "https://example.com/",
        allowedOrigins: List<String> = listOf("https://example.com"),
        mixedContentMode: String = "never",
        passkeysEnabled: Boolean = false,
        relyingPartyId: String? = null,
    ) = WebViewAppConfig(
        app = AppConfig("Test", appId, "1.0", 1),
        site = SiteConfig(startUrl, allowedOrigins),
        webView = WebViewConfig(mixedContentMode = mixedContentMode),
        passkeys = PasskeysConfig(passkeysEnabled, relyingPartyId)
    )

    private fun validateSingle(config: WebViewAppConfig) = ConfigValidator.validate(config)
    private fun validateMany(configs: List<Pair<String, WebViewAppConfig>>) =
        ConfigValidator.validate(configs)

    @Nested
    @DisplayName("applicationId validation")
    inner class ApplicationIdValidation {

        @ParameterizedTest(name = "'{0}' should be valid")
        @ValueSource(strings = [
            "a.b",
            "app.webview.exampleapp",
            "com.example.app",
            "a.b.c.d.e",
            "a_b.c_d",
            "app.webview.test_app2",
        ])
        fun `valid applicationId patterns`(appId: String) {
            val config = validConfig(appId = appId)
            val errors = validateSingle(config)
            val appIdErrors = errors.filter { it.contains("applicationId") }
            assertTrue(appIdErrors.isEmpty(), "Expected no errors for '$appId', got: $appIdErrors")
        }

        @ParameterizedTest(name = "'{0}' should be invalid: {1}")
        @CsvSource(
            "abc,missing dots",
            ".abc.def,starts with dot",
            "1app.webview.test,starts with number",
            "App.WebView.Test,uppercase letters",
            "app.web View.test,contains space",
            "x,placeholder for separate test",
            "...,dots only",
            "a.,trailing dot",
            ".a,leading dot segment",
            "app..webview.test,double dot",
        )
        fun `invalid applicationId patterns produce error`(appId: String, reason: String) {
            val config = validConfig(appId = if (appId.isEmpty()) "a" else appId)
            val errors = validateSingle(config)
            val appIdErrors = errors.filter { it.contains("applicationId") && it.contains("must be a valid Android package name") }
            assertTrue(appIdErrors.isNotEmpty(), "Expected error for '$appId' ($reason), got: $errors")
        }

        @Test
        fun `empty applicationId is invalid`() {
            val config = validConfig(appId = "a")
            val errors = validateSingle(config)
            val appIdErrors = errors.filter { it.contains("applicationId") }
            assertTrue(appIdErrors.isNotEmpty(), "Expected error for empty/single-segment applicationId")
        }
    }

    @Nested
    @DisplayName("startUrl validation")
    inner class StartUrlValidation {

        @ParameterizedTest(name = "'{0}' should be valid")
        @CsvSource(
            "https://example.com/,https://example.com",
            "https://example.com/path,https://example.com",
            "https://example.com/path/to/page,https://example.com",
            "https://sub.example.com,https://sub.example.com",
            "https://example.com:8443,https://example.com:8443",
        )
        fun `valid startUrl patterns`(startUrl: String, origin: String) {
            val config = validConfig(startUrl = startUrl, allowedOrigins = listOf(origin))
            val errors = validateSingle(config)
            val urlErrors = errors.filter { it.contains("startUrl") }
            assertTrue(urlErrors.isEmpty(), "Expected no startUrl errors, got: $urlErrors")
        }

        @Test
        fun `http startUrl is invalid`() {
            val config = validConfig(startUrl = "http://example.com/", allowedOrigins = listOf("https://example.com"))
            val errors = validateSingle(config)
            val urlErrors = errors.filter { it.contains("startUrl") }
            assertTrue(urlErrors.isNotEmpty(), "Expected startUrl error for http URL")
        }

        @Test
        fun `ftp startUrl is invalid`() {
            val config = validConfig(startUrl = "ftp://files.example.com/", allowedOrigins = listOf("https://example.com"))
            val errors = validateSingle(config)
            val urlErrors = errors.filter { it.contains("startUrl") }
            assertTrue(urlErrors.isNotEmpty(), "Expected startUrl error for ftp URL")
        }

        @Test
        fun `relative startUrl is invalid`() {
            val config = validConfig(startUrl = "example.com", allowedOrigins = listOf("https://example.com"))
            val errors = validateSingle(config)
            val urlErrors = errors.filter { it.contains("startUrl") }
            assertTrue(urlErrors.isNotEmpty(), "Expected startUrl error for relative URL")
        }

        @Test
        fun `slash startUrl is invalid`() {
            val config = validConfig(startUrl = "/", allowedOrigins = listOf("https://example.com"))
            val errors = validateSingle(config)
            val urlErrors = errors.filter { it.contains("startUrl") }
            assertTrue(urlErrors.isNotEmpty(), "Expected startUrl error for slash URL")
        }
    }

    @Nested
    @DisplayName("allowedOrigins validation")
    inner class AllowedOriginsValidation {

        @ParameterizedTest(name = "'{0}' should be a valid origin")
        @CsvSource(
            "https://host",
            "https://host.example.com",
            "https://example.com:8443",
            "https://a1",
        )
        fun `valid allowedOrigins`(origin: String) {
            val config = validConfig(
                startUrl = "$origin/",
                allowedOrigins = listOf(origin)
            )
            val errors = validateSingle(config)
            val originErrors = errors.filter { it.contains("allowedOrigins") }
            assertTrue(originErrors.isEmpty(), "Expected no allowedOrigins errors for '$origin', got: $originErrors")
        }

        @ParameterizedTest(name = "'{0}' should be invalid: {1}")
        @CsvSource(
            "http://example.com,cleartext HTTP",
            "https://example.com/path,has path",
            "https://example.com/path?query=1,has query",
            "https://example.com#fragment,has fragment",
            "ftp://ftp.example.com,wrong scheme",
        )
        fun `invalid allowedOrigins produce error`(origin: String, reason: String) {
            val config = validConfig(allowedOrigins = listOf("https://example.com", origin), startUrl = "https://example.com/")
            val errors = validateSingle(config)
            val originErrors = errors.filter { it.contains("allowedOrigins") }
            assertTrue(originErrors.isNotEmpty(), "Expected allowedOrigins error for '$origin' ($reason), got: $errors")
        }
    }

    @Nested
    @DisplayName("startUrl host in allowedOrigins")
    inner class StartUrlInAllowedOrigins {

        @Test
        fun `startUrl host must be in allowedOrigins`() {
            val config = validConfig(
                startUrl = "https://exampleapp.example.com/",
                allowedOrigins = listOf("https://cdn.example.com")
            )
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("startUrl host must be in allowedOrigins") }
            assertTrue(e.isNotEmpty(), "Expected error: startUrl host not in allowedOrigins")
        }

        @Test
        fun `startUrl host in allowedOrigins passes`() {
            val config = validConfig(
                startUrl = "https://exampleapp.example.com/",
                allowedOrigins = listOf("https://exampleapp.example.com", "https://cdn.exampleapp.example.com")
            )
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("startUrl host must be in allowedOrigins") }
            assertTrue(e.isEmpty(), "Should pass when startUrl host is in allowedOrigins")
        }
    }

    @Nested
    @DisplayName("relyingPartyId validation")
    inner class RelyingPartyIdValidation {

        @Test
        fun `relyingPartyId must match an allowed origin`() {
            val config = validConfig(
                allowedOrigins = listOf("https://exampleapp.example.com"),
                relyingPartyId = "different.example"
            )
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("relyingPartyId must match an allowed origin") }
            assertTrue(e.isNotEmpty(), "Expected error: relyingPartyId mismatch")
        }

        @Test
        fun `relyingPartyId matching an allowed origin passes`() {
            val config = validConfig(
                allowedOrigins = listOf("https://exampleapp.example.com"),
                relyingPartyId = "exampleapp.example.com"
            )
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("relyingPartyId must match an allowed origin") }
            assertTrue(e.isEmpty(), "Should pass when relyingPartyId matches allowed origin")
        }

        @Test
        fun `relyingPartyId with wildcard prefix matches allowed origin`() {
            val config = validConfig(
                allowedOrigins = listOf("https://exampleapp.example.com"),
                relyingPartyId = "*.exampleapp.example.com"
            )
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("relyingPartyId must match an allowed origin") }
            assertTrue(e.isEmpty(), "Wildcard relyingPartyId should match allowed origin")
        }
    }

    @Nested
    @DisplayName("Passkeys enabled validation")
    inner class PasskeysEnabledValidation {

        @Test
        fun `passkeys cannot be enabled without relyingPartyId`() {
            val config = validConfig(
                passkeysEnabled = true,
                relyingPartyId = null
            )
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("Passkeys cannot be enabled without a relyingPartyId") }
            assertTrue(e.isNotEmpty(), "Expected error: passkeys enabled without relyingPartyId")
        }

        @Test
        fun `passkeys enabled with relyingPartyId passes`() {
            val config = validConfig(
                passkeysEnabled = true,
                relyingPartyId = "example.com"
            )
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("Passkeys cannot be enabled without a relyingPartyId") }
            assertTrue(e.isEmpty(), "Should pass when relyingPartyId is set")
        }

        @Test
        fun `passkeys disabled without relyingPartyId passes`() {
            val config = validConfig(
                passkeysEnabled = false,
                relyingPartyId = null
            )
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("Passkeys") }
            assertTrue(e.isEmpty(), "Disabled passkeys without relyingPartyId should pass")
        }
    }

    @Nested
    @DisplayName("mixedContentMode validation")
    inner class MixedContentModeValidation {

        @ParameterizedTest(name = "'{0}' should be valid")
        @ValueSource(strings = ["never", "always", "compatibility"])
        fun `valid mixedContentMode values`(mode: String) {
            val config = validConfig(mixedContentMode = mode)
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("mixedContentMode") }
            assertTrue(e.isEmpty(), "Expected no error for mode '$mode'")
        }

        @Test
        fun `invalid mixedContentMode produces error`() {
            val config = validConfig(mixedContentMode = "foo")
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("mixedContentMode must be one of") }
            assertTrue(e.isNotEmpty(), "Expected mixedContentMode error for 'foo'")
            assertTrue(e[0].contains("Got: 'foo'"), "Error message should contain the invalid value")
        }
    }

    @Nested
    @DisplayName("Cross-config uniqueness")
    inner class CrossConfigValidation {

        @Test
        fun `duplicate applicationIds are rejected`() {
            val config = validConfig(appId = "app.webview.duplicate")
            val configs = listOf(
                Pair("app1", config),
                Pair("app2", config)
            )
            val errors = validateMany(configs)
            val dupErrors = errors.filter { it.contains("Duplicate applicationId") }
            assertTrue(dupErrors.isNotEmpty(), "Expected duplicate applicationId error")
            assertTrue(dupErrors.any { it.contains("app.webview.duplicate") }, "Error should name the duplicate ID")
        }

        @Test
        fun `unique applicationIds pass`() {
            val configs = listOf(
                Pair("app1", validConfig(appId = "app.webview.one")),
                Pair("app2", validConfig(appId = "app.webview.two"))
            )
            val errors = validateMany(configs)
            val dupErrors = errors.filter { it.contains("Duplicate applicationId") }
            assertTrue(dupErrors.isEmpty(), "Should pass with unique applicationIds")
        }

        @Test
        fun `label prefix appears in errors`() {
            val config = validConfig(
                appId = "INVALID",
                startUrl = "http://bad.com/"
            )
            val configs = listOf(Pair("myapp", config))
            val errors = validateMany(configs)
            assertTrue(errors.any { it.startsWith("[myapp]") }, "Errors should be prefixed with config label")
        }

        @Test
        fun `empty label has no prefix`() {
            val config = validConfig(appId = "INVALID")
            val configs = listOf(Pair("", config))
            val errors = validateMany(configs)
            assertTrue(errors.none { it.startsWith("[") }, "Empty label should not add prefix bracket")
        }
    }
}
