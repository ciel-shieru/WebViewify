package app.webview.generator.config

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.StringReader
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertNotNull

@DisplayName("ConfigParser")
class ConfigParserTest {

    private val fullConfig = """
        app:
          name: ExampleApp
          applicationId: app.webview.exampleapp
          versionName: 1.0.1
          versionCode: 10001

        site:
          startUrl: https://exampleapp.example.com/
          allowedOrigins:
            - https://exampleapp.example.com
            - https://cdn.exampleapp.example.com
          allowedSchemes:
            - mailto
            - tel

        webView:
          javaScriptEnabled: true
          domStorageEnabled: true
          databaseEnabled: true
          enableDownloads: false
          allowFileAccess: false
          allowContentAccess: false
          mixedContentMode: never
          safeBrowsing: true
          allowThirdPartyCookies: false
          mediaPlaybackRequiresUserGesture: true

        permissions:
          - internet
          - camera

        pushNotifications:
          enabled: false
          mode: web-push
          nativeProvider: none
          registrationEndpoint: null
          allowedOrigins: []

        passkeys:
          enabled: true
          relyingPartyId: exampleapp.example.com

        nativeUi:
          topBar: false
          pullToRefresh: true
          offlineScreen: true

        signing:
          keyAlias: exampleapp-upload
    """.trimIndent()

    private val minimalConfig = """
        app:
          name: Test App
          applicationId: app.webview.test
          versionName: '1.0'
          versionCode: 1

        site:
          startUrl: https://example.com/
          allowedOrigins:
            - https://example.com
    """.trimIndent()

    @Nested
    @DisplayName("Full config parsing")
    inner class FullConfigParsing {

        @Test
        fun `parse full valid config produces correct data class`() {
            val config = ConfigParser.parse(fullConfig)

            assertEquals("ExampleApp", config.app.name)
            assertEquals("app.webview.exampleapp", config.app.applicationId)
            assertEquals("1.0.1", config.app.versionName)
            assertEquals(10001, config.app.versionCode)

            assertEquals("https://exampleapp.example.com/", config.site.startUrl)
            assertEquals(2, config.site.allowedOrigins.size)
            assertEquals("https://exampleapp.example.com", config.site.allowedOrigins[0])
            assertEquals("https://cdn.exampleapp.example.com", config.site.allowedOrigins[1])
            assertEquals(listOf("mailto", "tel"), config.site.allowedSchemes)

            assertEquals(listOf("internet", "camera"), config.permissions)

            assertTrue(config.webView.javaScriptEnabled)
            assertTrue(config.webView.domStorageEnabled)
            assertTrue(config.webView.databaseEnabled)
            assertFalse(config.webView.enableDownloads)
            assertFalse(config.webView.allowFileAccess)
            assertFalse(config.webView.allowContentAccess)
            assertEquals("never", config.webView.mixedContentMode)
            assertTrue(config.webView.safeBrowsing)
            assertFalse(config.webView.allowThirdPartyCookies)
            assertTrue(config.webView.mediaPlaybackRequiresUserGesture)

            assertFalse(config.pushNotifications.enabled)
            assertEquals("web-push", config.pushNotifications.mode)
            assertEquals("none", config.pushNotifications.nativeProvider)
            assertNull(config.pushNotifications.registrationEndpoint)
            assertEquals(emptyList<String>(), config.pushNotifications.allowedOrigins)

            assertTrue(config.passkeys.enabled)
            assertEquals("exampleapp.example.com", config.passkeys.relyingPartyId)

            assertFalse(config.nativeUi.topBar)
            assertTrue(config.nativeUi.pullToRefresh)
            assertTrue(config.nativeUi.offlineScreen)

            assertEquals("exampleapp-upload", config.signing.keyAlias)
        }

        @Test
        fun `parse via Reader produces same result`() {
            val config = ConfigParser.parse(StringReader(fullConfig))
            assertEquals("ExampleApp", config.app.name)
            assertEquals("app.webview.exampleapp", config.app.applicationId)
        }
    }

    @Nested
    @DisplayName("Partial config with defaults")
    inner class PartialConfigWithDefaults {

        @Test
        fun `parse minimal config applies all defaults`() {
            val config = ConfigParser.parse(minimalConfig)

            assertEquals("Test App", config.app.name)
            assertEquals("app.webview.test", config.app.applicationId)
            assertEquals("1.0", config.app.versionName)
            assertEquals(1, config.app.versionCode)

            assertEquals("https://example.com/", config.site.startUrl)
            assertEquals(listOf("https://example.com"), config.site.allowedOrigins)
            assertEquals(emptyList<String>(), config.site.allowedSchemes)

            assertEquals(emptyList<String>(), config.permissions)

            assertTrue(config.webView.javaScriptEnabled)
            assertTrue(config.webView.domStorageEnabled)
            assertFalse(config.webView.databaseEnabled)
            assertFalse(config.webView.enableDownloads)
            assertFalse(config.webView.allowFileAccess)
            assertFalse(config.webView.allowContentAccess)
            assertEquals("never", config.webView.mixedContentMode)
            assertFalse(config.webView.safeBrowsing)
            assertFalse(config.webView.allowThirdPartyCookies)
            assertTrue(config.webView.mediaPlaybackRequiresUserGesture)

            assertFalse(config.pushNotifications.enabled)
            assertEquals("none", config.pushNotifications.mode)
            assertEquals("none", config.pushNotifications.nativeProvider)
            assertNull(config.pushNotifications.registrationEndpoint)
            assertEquals(emptyList<String>(), config.pushNotifications.allowedOrigins)

            assertFalse(config.passkeys.enabled)
            assertNull(config.passkeys.relyingPartyId)

            assertFalse(config.nativeUi.topBar)
            assertTrue(config.nativeUi.pullToRefresh)
            assertTrue(config.nativeUi.offlineScreen)

            assertNull(config.signing.keyAlias)
        }
    }

    @Nested
    @DisplayName("All fields specified — no default overrides")
    inner class AllFieldsSpecified {

        @Test
        fun `explicit values override all defaults`() {
            val config = ConfigParser.parse(fullConfig)

            assertEquals(listOf("internet", "camera"), config.permissions)
            assertTrue(config.webView.enableDownloads == false)
            assertTrue(config.webView.allowFileAccess == false)
            assertEquals("never", config.webView.mixedContentMode)
            assertEquals("web-push", config.pushNotifications.mode)
            assertTrue(config.passkeys.enabled)
            assertNotNull(config.passkeys.relyingPartyId)
            assertEquals("exampleapp-upload", config.signing.keyAlias)
        }
    }

    @Nested
    @DisplayName("Empty or malformed YAML")
    inner class EmptyAndMalformedYaml {

        @Test
        fun `parse empty YAML throws error`() {
            var thrown = false
            try {
                ConfigParser.parse("")
            } catch (e: IllegalArgumentException) {
                thrown = true
            }
            kotlin.test.assertTrue(thrown, "Expected IllegalArgumentException for empty YAML")
        }

        @Test
        fun `parse YAML that is just a scalar throws error`() {
            var thrown = false
            try {
                ConfigParser.parse("just_a_string")
            } catch (e: IllegalArgumentException) {
                thrown = true
            }
            kotlin.test.assertTrue(thrown, "Expected IllegalArgumentException for scalar YAML")
        }

        @Test
        fun `parse YAML missing app section throws error`() {
            val yaml = """
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
            """.trimIndent()

            var hasAppError = false
            try {
                ConfigParser.parse(yaml)
            } catch (e: IllegalArgumentException) {
                hasAppError = e.message!!.contains("app")
            }
            kotlin.test.assertTrue(hasAppError, "Expected error mentioning 'app' section missing")
        }

        @Test
        fun `parse YAML missing site section throws error`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
            """.trimIndent()

            var hasSiteError = false
            try {
                ConfigParser.parse(yaml)
            } catch (e: IllegalArgumentException) {
                hasSiteError = e.message!!.contains("site")
            }
            kotlin.test.assertTrue(hasSiteError, "Expected error mentioning 'site' section missing")
        }

        @Test
        fun `parse YAML with missing required app fields throws error`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
            """.trimIndent()

            var thrown = false
            try {
                ConfigParser.parse(yaml)
            } catch (e: IllegalArgumentException) {
                thrown = true
            }
            kotlin.test.assertTrue(thrown, "Expected error for missing required field")
        }
    }

    @Nested
    @DisplayName("Optional sections omitted")
    inner class OptionalSections {

        @Test
        fun `missing webView section uses defaults`() {
            val config = ConfigParser.parse(minimalConfig)
            assertEquals(WebViewConfig(), config.webView)
        }

        @Test
        fun `missing passkeys section uses defaults`() {
            val config = ConfigParser.parse(minimalConfig)
            assertEquals(PasskeysConfig(), config.passkeys)
        }

        @Test
        fun `missing nativeUi section uses defaults`() {
            val config = ConfigParser.parse(minimalConfig)
            assertEquals(NativeUiConfig(), config.nativeUi)
        }

        @Test
        fun `clearDataAffordance default is false`() {
            val config = ConfigParser.parse(minimalConfig)
            assertFalse(config.nativeUi.clearDataAffordance)
        }

        @Test
        fun `clearDataAffordance true is parsed`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                nativeUi:
                  clearDataAffordance: true
            """.trimIndent()
            val config = ConfigParser.parse(yaml)
            assertTrue(config.nativeUi.clearDataAffordance)
        }

        @Test
        fun `parsing config with 'appLinks' key fails with ADR-0006 message`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                appLinks:
                  enabled: false
            """.trimIndent()
            var thrown = false
            try {
                ConfigParser.parse(yaml)
            } catch (e: IllegalArgumentException) {
                thrown = true
                kotlin.test.assertTrue(e.message!!.contains("appLinks"))
                kotlin.test.assertTrue(e.message!!.contains("ADR-0006"))
            }
            kotlin.test.assertTrue(thrown, "Expected IllegalArgumentException for removed 'appLinks' key")
        }

        @Test
        fun `parsing config with 'customTabs' key fails with ADR-0006 message`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                customTabs:
                  enabled: false
            """.trimIndent()
            var thrown = false
            try {
                ConfigParser.parse(yaml)
            } catch (e: IllegalArgumentException) {
                thrown = true
                kotlin.test.assertTrue(e.message!!.contains("customTabs"))
                kotlin.test.assertTrue(e.message!!.contains("ADR-0006"))
            }
            kotlin.test.assertTrue(thrown, "Expected IllegalArgumentException for removed 'customTabs' key")
        }

        @Test
        fun `missing signing section uses defaults`() {
            val config = ConfigParser.parse(minimalConfig)
            assertEquals(SigningConfig(), config.signing)
        }

        @Test
        fun `missing pushNotifications section uses defaults`() {
            val config = ConfigParser.parse(minimalConfig)
            assertEquals(PushNotificationsConfig(), config.pushNotifications)
        }

        @Test
        fun `missing permissions defaults to empty list`() {
            val config = ConfigParser.parse(minimalConfig)
            assertEquals(emptyList<String>(), config.permissions)
        }

        @Test
        fun `default backgroundActivity is true`() {
            val config = ConfigParser.parse(minimalConfig)
            assertTrue(config.nativeUi.backgroundActivity)
        }

        @Test
        fun `default restoreLastUrlAfterClose is true`() {
            val config = ConfigParser.parse(minimalConfig)
            assertTrue(config.nativeUi.restoreLastUrlAfterClose)
        }

        @Test
        fun `parsing backgroundActivity false produces false`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                nativeUi:
                  backgroundActivity: false
            """.trimIndent()
            val config = ConfigParser.parse(yaml)
            assertFalse(config.nativeUi.backgroundActivity)
        }

        @Test
        fun `parsing restoreLastUrlAfterClose false produces false`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                nativeUi:
                  restoreLastUrlAfterClose: false
            """.trimIndent()
            val config = ConfigParser.parse(yaml)
            assertFalse(config.nativeUi.restoreLastUrlAfterClose)
        }
    }

    @Nested
    @DisplayName("ADR-0025 defaultZoom and defaultFullscreen parsing")
    inner class DefaultZoomFullscreenParsing {

        @Test
        fun `defaultZoom absent yields null`() {
            val config = ConfigParser.parse(minimalConfig)
            assertNull(config.nativeUi.defaultZoom)
        }

        @Test
        fun `defaultFullscreen absent yields null`() {
            val config = ConfigParser.parse(minimalConfig)
            assertNull(config.nativeUi.defaultFullscreen)
        }

        @Test
        fun `defaultZoom with both orientations parsed`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                nativeUi:
                  defaultZoom:
                    vertical: 85
                    horizontal: 67
            """.trimIndent()
            val config = ConfigParser.parse(yaml)
            assertNotNull(config.nativeUi.defaultZoom)
            assertEquals(85, config.nativeUi.defaultZoom.vertical)
            assertEquals(67, config.nativeUi.defaultZoom.horizontal)
        }

        @Test
        fun `defaultFullscreen with both orientations parsed`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                nativeUi:
                  defaultFullscreen:
                    vertical: false
                    horizontal: true
            """.trimIndent()
            val config = ConfigParser.parse(yaml)
            assertNotNull(config.nativeUi.defaultFullscreen)
            assertFalse(config.nativeUi.defaultFullscreen.vertical!!)
            assertTrue(config.nativeUi.defaultFullscreen.horizontal!!)
        }

        @Test
        fun `defaultZoom with only vertical orientation`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                nativeUi:
                  defaultZoom:
                    vertical: 85
            """.trimIndent()
            val config = ConfigParser.parse(yaml)
            assertNotNull(config.nativeUi.defaultZoom)
            assertEquals(85, config.nativeUi.defaultZoom.vertical)
            assertNull(config.nativeUi.defaultZoom.horizontal)
        }

        @Test
        fun `defaultZoom with null values`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                nativeUi:
                  defaultZoom:
                    vertical: null
                    horizontal: ~
            """.trimIndent()
            val config = ConfigParser.parse(yaml)
            assertNotNull(config.nativeUi.defaultZoom)
            assertNull(config.nativeUi.defaultZoom.vertical)
            assertNull(config.nativeUi.defaultZoom.horizontal)
        }

        @Test
        fun `defaultZoom and defaultFullscreen combined`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                nativeUi:
                  defaultZoom:
                    vertical: 85
                    horizontal: 67
                  defaultFullscreen:
                    vertical: false
                    horizontal: true
            """.trimIndent()
            val config = ConfigParser.parse(yaml)
            assertNotNull(config.nativeUi.defaultZoom)
            assertNotNull(config.nativeUi.defaultFullscreen)
            assertEquals(85, config.nativeUi.defaultZoom.vertical)
            assertEquals(67, config.nativeUi.defaultZoom.horizontal)
            assertFalse(config.nativeUi.defaultFullscreen.vertical!!)
            assertTrue(config.nativeUi.defaultFullscreen.horizontal!!)
        }
    }

    @Nested
    @DisplayName("Edge cases")
    inner class EdgeCases {

        @Test
        fun `null string value handled correctly`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                pushNotifications:
                  enabled: false
                  registrationEndpoint: null
            """.trimIndent()
            val config = ConfigParser.parse(yaml)
            assertNull(config.pushNotifications.registrationEndpoint)
        }

        @Test
        fun `quoted null remains a string`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                pushNotifications:
                  enabled: false
                  registrationEndpoint: "null"
            """.trimIndent()
            assertEquals("null", ConfigParser.parse(yaml).pushNotifications.registrationEndpoint)
        }

        @Test
        fun `tilde treated as null`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                pushNotifications:
                  enabled: false
                  registrationEndpoint: ~
            """.trimIndent()
            val config = ConfigParser.parse(yaml)
            assertNull(config.pushNotifications.registrationEndpoint)
        }

        @Test
        fun `versionCode rejects values outside integer range`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 99999999999
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
            """.trimIndent()
            kotlin.test.assertFailsWith<IllegalArgumentException> { ConfigParser.parse(yaml) }
        }

        @Test
        fun `backwards compatible provider field works`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                pushNotifications:
                  enabled: true
                  provider: fcm
            """.trimIndent()
            val config = ConfigParser.parse(yaml)
            assertEquals("fcm", config.pushNotifications.mode)
        }

        @Test
        fun `mode field takes precedence over provider`() {
            val yaml = """
                app:
                  name: Test
                  applicationId: app.webview.test
                  versionName: '1.0'
                  versionCode: 1
                site:
                  startUrl: https://example.com/
                  allowedOrigins:
                    - https://example.com
                pushNotifications:
                  enabled: true
                  mode: web-push
                  provider: fcm
            """.trimIndent()
            val config = ConfigParser.parse(yaml)
            assertEquals("web-push", config.pushNotifications.mode)
        }
    }
}
