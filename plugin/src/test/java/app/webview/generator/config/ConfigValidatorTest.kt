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
        permissions: List<String> = emptyList(),
        pushNotifications: PushNotificationsConfig = PushNotificationsConfig(),
        webView: WebViewConfig = WebViewConfig(mixedContentMode = mixedContentMode),
        nativeUi: NativeUiConfig = NativeUiConfig(),
        subresourceOrigins: List<String>? = null,
    ) = WebViewAppConfig(
        app = AppConfig("Test", appId, "1.0", 1),
        site = SiteConfig(startUrl, allowedOrigins, subresourceOrigins = subresourceOrigins),
        webView = webView,
        permissions = permissions,
        pushNotifications = pushNotifications,
        passkeys = PasskeysConfig(passkeysEnabled, relyingPartyId),
        nativeUi = nativeUi
    )

    private fun validateSingle(config: WebViewAppConfig) = ConfigValidator.validate(config)
    private fun validateMany(configs: List<Pair<String, WebViewAppConfig>>) =
        ConfigValidator.validate(configs)

    @Test
    fun `origins enforce ports and wildcard parents on the same effective port`() {
        assertTrue(validateSingle(validConfig(startUrl = "https://example.com:8443/"))
            .any { it.contains("startUrl host must be in allowedOrigins") })
        assertTrue(validateSingle(validConfig(allowedOrigins = listOf("https://example.com", "https://*.example.com:8443")))
            .any { it.contains("Wildcard origin") })
        assertTrue(validateSingle(validConfig(allowedOrigins = listOf("https://example.com:65536")))
            .any { it.contains("allowedOrigins entry") })
        assertTrue(validateSingle(validConfig(allowedOrigins = listOf("https://example.com:0")))
            .any { it.contains("allowedOrigins entry") })
        assertTrue(validateSingle(validConfig(startUrl = "https://example.com:443/", allowedOrigins = listOf("https://example.com")))
            .none { it.contains("startUrl host must be in allowedOrigins") })
    }

    @Test
    fun `malformed wildcard origins return validation errors without throwing`() {
        for (origin in listOf("https://*.example.com:", "https://*.example.com:99999", "https://*.*.example.com")) {
            assertTrue(validateSingle(validConfig(allowedOrigins = listOf("https://example.com", origin)))
                .any { it.contains("allowedOrigins") })
            assertTrue(validateSingle(validConfig(subresourceOrigins = listOf(origin)))
                .any { it.contains("subresourceOrigins") })
        }
        assertTrue(validateSingle(validConfig(allowedOrigins = listOf("https://example.0x")))
            .any { it.contains("allowedOrigins entry") })
        assertTrue(validateSingle(validConfig(startUrl = "https://example.com:/"))
            .any { it.contains("startUrl") })
    }

    @Test
    fun `wildcard parents must be below a public suffix`() {
        val suffixWildcard = validConfig(allowedOrigins = listOf("https://example.com", "https://com", "https://*.com"))
        assertTrue(validateSingle(suffixWildcard).any { it.contains("public suffix") })
        val subresourceWildcard = validConfig(subresourceOrigins = listOf("https://com", "https://*.com"))
        assertTrue(validateSingle(subresourceWildcard).any { it.contains("public suffix") })
        val scoped = validConfig(allowedOrigins = listOf("https://example.com", "https://*.example.com"),
            startUrl = "https://a.b.example.com/")
        assertTrue(validateSingle(scoped).none { it.contains("public suffix") || it.contains("startUrl host") })
    }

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
        fun `mixed content requires substantive justification`() {
            val invalid = validateSingle(validConfig(webView = WebViewConfig(mixedContentMode = "always")))
            assertTrue(invalid.any { it.contains("mixedContentJustification") })
            val valid = validateSingle(validConfig(webView = WebViewConfig(
                mixedContentMode = "always", mixedContentJustification = "Legacy content requires compatibility"
            )))
            assertTrue(valid.none { it.contains("mixedContentJustification") })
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

    // =====================================================================
    // F-19 §4a / F-28 per ADR-0017: validateWildcardOrigins
    // =====================================================================
    @Nested
    @DisplayName("Wildcard origin validation (F-19 §4a, F-28)")
    inner class WildcardOriginValidation {

        @Test
        fun `wildcard subdomain of allowed parent passes`() {
            val config = validConfig(
                startUrl = "https://example.com/",
                allowedOrigins = listOf("https://example.com", "https://*.example.com")
            )
            val errors = validateSingle(config)
            val wildErrors = errors.filter { it.contains("Wildcard") }
            assertTrue(wildErrors.isEmpty(), "Should pass when parent host is in allowedOrigins, got: $wildErrors")
        }

        @Test
        fun `bare wildcard host passes through regex but is flagged by validator`() {
            // The regex accepts https://*.host; the validator must still require
            // the non-wildcard parent to be in allowedOrigins.
            val config = validConfig(
                startUrl = "https://example.com/",
                allowedOrigins = listOf("https://example.com", "https://*.com")
            )
            val errors = validateSingle(config)
            val wildErrors = errors.filter { it.contains("Wildcard") && it.contains("requires its non-wildcard parent") }
            assertTrue(wildErrors.isNotEmpty(), "Expected wildcard-requires-parent error")
            assertTrue(wildErrors.any { it.contains("com") }, "Error should name the parent host")
        }

        @Test
        fun `wildcard origin with parent in allowedOrigins is accepted`() {
            val config = validConfig(
                allowedOrigins = listOf("https://example.com", "https://*.example.com")
            )
            val errors = validateSingle(config)
            assertTrue(errors.none { it.contains("Wildcard") }, "Should accept wildcard with parent in allowedOrigins")
        }
    }

    // =====================================================================
    // F-19 §4b per ADR-0017: validatePermissionsList
    // =====================================================================
    @Nested
    @DisplayName("Permissions list validation (F-19 §4b)")
    inner class PermissionsListValidation {

        @Test
        fun `known permission shorthand passes`() {
            val config = validConfig(permissions = listOf("internet", "camera"))
            val errors = validateSingle(config)
            val permErrors = errors.filter { it.contains("Unknown permission") }
            assertTrue(permErrors.isEmpty(), "Expected no permission errors, got: $permErrors")
        }

        @Test
        fun `fine location requires coarse location`() {
            val errors = validateSingle(validConfig(permissions = listOf("fine_location")))
            assertTrue(errors.any { it.contains("fine_location requires coarse_location") })
        }

        @Test
        fun `notification permission is rejected without a consumer`() {
            val errors = validateSingle(validConfig(permissions = listOf("notifications")))
            assertTrue(errors.any { it.contains("Unknown permission shorthand") })
        }

        @Test
        fun `literal android permission is rejected`() {
            val config = validConfig(permissions = listOf("android.permission.CAMERA"))
            val errors = validateSingle(config)
            val permErrors = errors.filter { it.contains("Unknown permission") }
            assertTrue(permErrors.isNotEmpty(), "Expected literal permission to be rejected")
        }

        @Test
        fun `typo permission shorthand is rejected with actionable error`() {
            val config = validConfig(permissions = listOf("camra"))
            val errors = validateSingle(config)
            val permErrors = errors.filter { it.contains("Unknown permission shorthand") }
            assertTrue(permErrors.isNotEmpty(), "Expected typo permission error")
            assertTrue(permErrors[0].contains("camra"), "Error should name the typo value")
            assertTrue(permErrors[0].contains("Known shorthands"), "Error should list known shorthands")
        }

        @Test
        fun `empty string permission is rejected`() {
            val config = validConfig(permissions = listOf(""))
            val errors = validateSingle(config)
            val permErrors = errors.filter { it.contains("Unknown permission") }
            assertTrue(permErrors.isNotEmpty(), "Expected empty-string permission error")
        }
    }

    // =====================================================================
    // F-19 §4c per ADR-0017: validatePushRequirements
    // =====================================================================
    @Nested
    @DisplayName("Push requirements validation (F-19 §4c)")
    inner class PushRequirementsValidation {

        @Test
        fun `web-push is rejected until a transport exists`() {
            val config = validConfig(
                permissions = listOf("internet", "notifications"),
                pushNotifications = PushNotificationsConfig(enabled = true, mode = "web-push")
            )
            val errors = validateSingle(config)
            val pushErrors = errors.filter { it.contains("pushNotifications") }
            assertTrue(pushErrors.any { it.contains("no web or native push transport") }, "Expected unsupported transport error")
        }

        @Test
        fun `push enabled is rejected without a transport`() {
            val config = validConfig(
                permissions = listOf("internet"),
                pushNotifications = PushNotificationsConfig(enabled = true, mode = "web-push")
            )
            val errors = validateSingle(config)
            val pushErrors = errors.filter { it.contains("no web or native push transport") }
            assertTrue(pushErrors.isNotEmpty(), "Expected unsupported-transport error")
        }

        @Test
        fun `push enabled with unsupported mode is rejected`() {
            val config = validConfig(
                permissions = listOf("internet", "notifications"),
                pushNotifications = PushNotificationsConfig(enabled = true, mode = "fcm-legacy")
            )
            val errors = validateSingle(config)
            val pushErrors = errors.filter { it.contains("pushNotifications.mode must be one of") }
            assertTrue(pushErrors.isNotEmpty(), "Expected invalid-mode error")
        }

        @Test
        fun `push native mode without registrationEndpoint is rejected`() {
            val config = validConfig(
                permissions = listOf("internet", "notifications"),
                pushNotifications = PushNotificationsConfig(
                    enabled = true,
                    mode = "native",
                    nativeProvider = "unifiedpush",
                    registrationEndpoint = null
                )
            )
            val errors = validateSingle(config)
            val pushErrors = errors.filter { it.contains("registrationEndpoint") }
            assertTrue(pushErrors.isNotEmpty(), "Expected missing-endpoint error")
        }

        @Test
        fun `push native mode with GMS provider is rejected`() {
            val config = validConfig(
                permissions = listOf("internet", "notifications"),
                pushNotifications = PushNotificationsConfig(
                    enabled = true,
                    mode = "native",
                    nativeProvider = "fcm",
                    registrationEndpoint = "https://example.com/push"
                )
            )
            val errors = validateSingle(config)
            val pushErrors = errors.filter { it.contains("nativeProvider 'fcm' is not allowed") }
            assertTrue(pushErrors.isNotEmpty(), "Expected GMS-provider rejection")
            assertTrue(pushErrors[0].contains("ADR-0010"), "Error should reference ADR-0010")
        }

        @Test
        fun `native push is rejected until a transport exists`() {
            val config = validConfig(
                permissions = listOf("internet", "notifications"),
                pushNotifications = PushNotificationsConfig(
                    enabled = true,
                    mode = "native",
                    nativeProvider = "unifiedpush",
                    registrationEndpoint = "https://example.com/push"
                )
            )
            val errors = validateSingle(config)
            val pushErrors = errors.filter { it.contains("pushNotifications") }
            assertTrue(pushErrors.any { it.contains("no web or native push transport") }, "Expected unsupported transport error")
        }

        @Test
        fun `push disabled skips push requirements`() {
            val config = validConfig(
                permissions = listOf("internet"),
                pushNotifications = PushNotificationsConfig(enabled = false, mode = "none")
            )
            val errors = validateSingle(config)
            val pushErrors = errors.filter { it.contains("pushNotifications") }
            assertTrue(pushErrors.isEmpty(), "Disabled push should not trigger any push errors")
        }
    }

    // =====================================================================
    // F-19 §4d per ADR-0017: validatePasskeysCertAvailable
    // =====================================================================
    @Nested
    @DisplayName("Passkeys cert available (F-19 §4d)")
    inner class PasskeysCertAvailableValidation {

        @Test
        fun `passkeys disabled skips cert check`() {
            val config = validConfig(passkeysEnabled = false, relyingPartyId = null)
            val errors = validateSingle(config)
            val certErrors = errors.filter { it.contains("signing keystore") }
            assertTrue(certErrors.isEmpty(), "Passkeys disabled should skip cert check, got: $certErrors")
        }

        @Test
        fun `passkeys enabled without keystore in dev context is a no-op`() {
            // Debug-build gate: no KEYSTORE_PATH env, no project keystore.
            // The rule must NOT fire (release-build-only).
            val config = validConfig(passkeysEnabled = true, relyingPartyId = "example.com")
            val errors = validateSingle(config)
            val certErrors = errors.filter { it.contains("signing keystore") }
            assertTrue(certErrors.isEmpty(),
                "Passkeys enabled with no release-build keystore context should be a no-op, got: $certErrors")
        }
    }

    // =====================================================================
    // F-19 §4e per ADR-0017: validateDownloadJustification
    // F-11 §2 per ADR-0017: validateThirdPartyCookiesJustification
    // =====================================================================
    @Nested
    @DisplayName("Justification validation (F-10 §1b, F-11 §2)")
    inner class JustificationValidation {

        @Test
        fun `enableDownloads true with non-trivial justification passes`() {
            val config = validConfig(
                webView = WebViewConfig(enableDownloads = true, enableDownloadsJustification = "User explicitly requested PDF download for offline reading")
            )
            val errors = validateSingle(config)
            val justErrors = errors.filter { it.contains("enableDownloadsJustification") }
            assertTrue(justErrors.isEmpty(), "Expected no justification errors, got: $justErrors")
        }

        @Test
        fun `enableDownloads true without justification is rejected`() {
            val config = validConfig(
                webView = WebViewConfig(enableDownloads = true)
            )
            val errors = validateSingle(config)
            val justErrors = errors.filter { it.contains("enableDownloadsJustification") }
            assertTrue(justErrors.isNotEmpty(), "Expected missing-justification error")
        }

        @Test
        fun `enableDownloads true with sentinel justification is rejected`() {
            val config = validConfig(
                webView = WebViewConfig(enableDownloads = true, enableDownloadsJustification = "placeholder placeholder")
            )
            val errors = validateSingle(config)
            val justErrors = errors.filter { it.contains("forbidden sentinel") }
            assertTrue(justErrors.isNotEmpty(), "Expected sentinel-justification error")
        }

        @Test
        fun `enableDownloads true with too-short justification is rejected`() {
            val config = validConfig(
                webView = WebViewConfig(enableDownloads = true, enableDownloadsJustification = "ok")
            )
            val errors = validateSingle(config)
            val justErrors = errors.filter { it.contains("at least 10 characters") }
            assertTrue(justErrors.isNotEmpty(), "Expected too-short justification error")
        }

        @Test
        fun `allowThirdPartyCookies true with non-trivial justification passes`() {
            val config = validConfig(
                webView = WebViewConfig(allowThirdPartyCookies = true, allowThirdPartyCookiesJustification = "Federated login requires third-party cookies for OAuth flow")
            )
            val errors = validateSingle(config)
            val justErrors = errors.filter { it.contains("allowThirdPartyCookiesJustification") }
            assertTrue(justErrors.isEmpty(), "Expected no justification errors, got: $justErrors")
        }

        @Test
        fun `allowThirdPartyCookies true without justification is rejected`() {
            val config = validConfig(
                webView = WebViewConfig(allowThirdPartyCookies = true)
            )
            val errors = validateSingle(config)
            val justErrors = errors.filter { it.contains("allowThirdPartyCookiesJustification") }
            assertTrue(justErrors.isNotEmpty(), "Expected missing-justification error")
        }

        @Test
        fun `allowThirdPartyCookies false skips justification check`() {
            val config = validConfig(
                webView = WebViewConfig(allowThirdPartyCookies = false)
            )
            val errors = validateSingle(config)
            val justErrors = errors.filter { it.contains("allowThirdPartyCookiesJustification") }
            assertTrue(justErrors.isEmpty(), "Third-party cookies disabled should skip justification check")
        }
    }

    // =====================================================================
    // ADR-0025: validateDefaultZoom
    // =====================================================================
    @Nested
    @DisplayName("ADR-0025: defaultZoom validation")
    inner class DefaultZoomValidation {

        @Test
        fun `defaultZoom absent skips validation`() {
            val config = validConfig()
            val errors = validateSingle(config)
            val zoomErrors = errors.filter { it.contains("defaultZoom") }
            assertTrue(zoomErrors.isEmpty(), "Absent defaultZoom should pass validation")
        }

        @Test
        fun `defaultZoom with valid range passes`() {
            val config = validConfig(
                webView = WebViewConfig(),
            ).copy(nativeUi = NativeUiConfig(
                defaultZoom = OrientationZoomConfig(vertical = 85, horizontal = 67)
            ))
            val errors = validateSingle(config)
            val zoomErrors = errors.filter { it.contains("defaultZoom") }
            assertTrue(zoomErrors.isEmpty(), "Valid zoom range should pass, got: $zoomErrors")
        }

        @Test
        fun `defaultZoom at boundary 1 passes`() {
            val config = validConfig().copy(nativeUi = NativeUiConfig(
                defaultZoom = OrientationZoomConfig(vertical = 1, horizontal = 1)
            ))
            val errors = validateSingle(config)
            val zoomErrors = errors.filter { it.contains("defaultZoom") }
            assertTrue(zoomErrors.isEmpty(), "Zoom at boundary 1 should pass")
        }

        @Test
        fun `defaultZoom at boundary 100 passes`() {
            val config = validConfig().copy(nativeUi = NativeUiConfig(
                defaultZoom = OrientationZoomConfig(vertical = 100, horizontal = 100)
            ))
            val errors = validateSingle(config)
            val zoomErrors = errors.filter { it.contains("defaultZoom") }
            assertTrue(zoomErrors.isEmpty(), "Zoom at boundary 100 should pass")
        }

        @Test
        fun `defaultZoom zero is rejected`() {
            val config = validConfig().copy(nativeUi = NativeUiConfig(
                defaultZoom = OrientationZoomConfig(vertical = 0)
            ))
            val errors = validateSingle(config)
            val zoomErrors = errors.filter { it.contains("defaultZoom.vertical") }
            assertTrue(zoomErrors.isNotEmpty(), "Zoom value 0 should be rejected")
        }

        @Test
        fun `defaultZoom above 100 is rejected`() {
            val config = validConfig().copy(nativeUi = NativeUiConfig(
                defaultZoom = OrientationZoomConfig(horizontal = 101)
            ))
            val errors = validateSingle(config)
            val zoomErrors = errors.filter { it.contains("defaultZoom.horizontal") }
            assertTrue(zoomErrors.isNotEmpty(), "Zoom value 101 should be rejected")
        }

        @Test
        fun `defaultZoom negative is rejected`() {
            val config = validConfig().copy(nativeUi = NativeUiConfig(
                defaultZoom = OrientationZoomConfig(vertical = -5, horizontal = -1)
            ))
            val errors = validateSingle(config)
            val zoomErrors = errors.filter { it.contains("defaultZoom") }
            assertTrue(zoomErrors.isNotEmpty(), "Negative zoom should be rejected")
        }

        @Test
        fun `defaultZoom only invalid vertical is rejected`() {
            val config = validConfig().copy(nativeUi = NativeUiConfig(
                defaultZoom = OrientationZoomConfig(vertical = 200, horizontal = 50)
            ))
            val errors = validateSingle(config)
            val vertErrors = errors.filter { it.contains("defaultZoom.vertical") }
            val horizErrors = errors.filter { it.contains("defaultZoom.horizontal") }
            assertTrue(vertErrors.isNotEmpty(), "Invalid vertical should be rejected")
            assertTrue(horizErrors.isEmpty(), "Valid horizontal should not be rejected")
        }
    }

    // =====================================================================
    // ADR-0026: subresourceOrigins validation
    // =====================================================================
    @Nested
    @DisplayName("ADR-0026: subresourceOrigins validation")
    inner class SubresourceOriginValidation {

        @Test
        fun `absent subresourceOrigins skips validation`() {
            val config = validConfig(subresourceOrigins = null)
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("subresourceOrigins") }
            assertTrue(e.isEmpty(), "Absent subresourceOrigins should pass validation, got: $e")
        }

        @Test
        fun `empty subresourceOrigins (block-all mode) passes validation`() {
            val config = validConfig(subresourceOrigins = emptyList())
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("subresourceOrigins") }
            assertTrue(e.isEmpty(), "Empty subresourceOrigins should pass validation, got: $e")
        }

        @Test
        fun `valid subresourceOrigins list passes`() {
            val config = validConfig(subresourceOrigins = listOf("https://cdn.example.com"))
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("subresourceOrigins") }
            assertTrue(e.isEmpty(), "Valid subresourceOrigins should pass, got: $e")
        }

        @Test
        fun `valid subresourceOrigins with wildcard passes when parent present`() {
            val config = validConfig(subresourceOrigins = listOf(
                "https://cdn.example.com",
                "https://*.cdn.example.com"
            ))
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("subresourceOrigins") || it.contains("Wildcard") }
            assertTrue(e.isEmpty(), "Valid wildcard subresourceOrigins should pass, got: $e")
        }

        @Test
        fun `http subresourceOrigin is rejected`() {
            val config = validConfig(subresourceOrigins = listOf("http://evil.com"))
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("subresourceOrigins entry must be an HTTPS origin") }
            assertTrue(e.isNotEmpty(), "HTTP subresourceOrigin should be rejected")
        }

        @Test
        fun `subresourceOrigin with path is rejected`() {
            val config = validConfig(subresourceOrigins = listOf("https://cdn.example.com/assets"))
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("subresourceOrigins entry must be an HTTPS origin") }
            assertTrue(e.isNotEmpty(), "Path in subresourceOrigin should be rejected")
        }

        @Test
        fun `wildcard subresourceOrigin without parent is rejected`() {
            val config = validConfig(subresourceOrigins = listOf("https://*.cdn.example.com"))
            val errors = validateSingle(config)
            val e = errors.filter { it.contains("requires its non-wildcard parent") }
            assertTrue(e.isNotEmpty(), "Wildcard without parent should be rejected")
        }
    }
}
