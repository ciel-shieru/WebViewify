package app.webview.generator

import app.webview.generator.config.AppConfig
import app.webview.generator.config.NativeUiConfig
import app.webview.generator.config.SiteConfig
import app.webview.generator.config.WebViewAppConfig
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@DisplayName("ManifestGenerator — audit F-08")
class ManifestGeneratorTest {

    private fun configWithPip(pipEnabled: Boolean): WebViewAppConfig {
        return WebViewAppConfig(
            app = AppConfig("Test", "app.webview.test", "1.0", 1),
            site = SiteConfig(
                startUrl = "https://example.com/",
                allowedOrigins = listOf("https://example.com")
            ),
            nativeUi = NativeUiConfig(pipEnabled = pipEnabled)
        )
    }

    @Test
    fun `provider metadata and external queries follow explicit configuration`() {
        val base = configWithPip(false)
        val off = ManifestGenerator().generate(base)
        assertTrue(off.contains("android.webkit.WebView.EnableSafeBrowsing\" android:value=\"false"))
        assertTrue(off.contains("android.webkit.WebView.MetricsOptOut\" android:value=\"true"))
        assertFalse(off.contains("<queries>"))
        val enabled = base.copy(
            webView = base.webView.copy(safeBrowsing = true),
            site = base.site.copy(allowedSchemes = listOf("tel", "sms"))
        )
        val on = ManifestGenerator().generate(enabled)
        assertTrue(on.contains("android.webkit.WebView.EnableSafeBrowsing\" android:value=\"true"))
        assertTrue(on.contains("android.intent.action.DIAL"))
        assertTrue(on.contains("android.intent.action.SENDTO"))
        assertTrue(on.contains("android:scheme=\"smsto\""))
        assertFalse(on.contains("android:scheme=\"mailto\""))
    }

    @Nested
    @DisplayName("when nativeUi.pipEnabled = true")
    inner class PipEnabled {
        @Test
        @DisplayName("emits android:supportsPictureInPicture=\"true\"")
        fun `emits supportsPictureInPicture true`() {
            val manifest = ManifestGenerator().generate(configWithPip(pipEnabled = true))

            assertTrue(
                manifest.contains("android:supportsPictureInPicture=\"true\""),
                "Generated manifest must declare supportsPictureInPicture when pipEnabled=true:\n$manifest"
            )
        }

        @Test
        @DisplayName("emits android:resizeableActivity=\"true\"")
        fun `emits resizeableActivity true`() {
            val manifest = ManifestGenerator().generate(configWithPip(pipEnabled = true))

            assertTrue(
                manifest.contains("android:resizeableActivity=\"true\""),
                "Generated manifest must declare resizeableActivity when pipEnabled=true:\n$manifest"
            )
        }

        @Test
        @DisplayName("does NOT emit the legacy android:pictureInPictureMode attribute")
        fun `does not emit legacy pictureInPictureMode`() {
            val manifest = ManifestGenerator().generate(configWithPip(pipEnabled = true))

            assertFalse(
                manifest.contains("android:pictureInPictureMode"),
                "Generated manifest must NOT emit the invalid android:pictureInPictureMode attribute:\n$manifest"
            )
        }

        @Test
        @DisplayName("emits the picture_in_picture uses-feature declaration")
        fun `emits uses-feature for picture_in_picture`() {
            val manifest = ManifestGenerator().generate(configWithPip(pipEnabled = true))

            assertTrue(
                manifest.contains("<uses-feature android:name=\"android.software.picture_in_picture\""),
                "Generated manifest must declare the picture_in_picture uses-feature:\n$manifest"
            )
        }
    }

    @Nested
    @DisplayName("hardware acceleration")
    inner class HardwareAcceleration {
        @Test
        @DisplayName("emits android:hardwareAccelerated=\"true\" on the application element")
        fun `emits hardwareAccelerated true`() {
            val manifest = ManifestGenerator().generate(configWithPip(pipEnabled = false))

            assertTrue(
                manifest.contains("android:hardwareAccelerated=\"true\""),
                "Generated manifest must declare hardwareAccelerated=true:\n$manifest"
            )
        }
    }

    @Nested
    @DisplayName("when nativeUi.pipEnabled = false (default)")
    inner class PipDisabled {
        @Test
        @DisplayName("does NOT emit any PiP-related activity attribute")
        fun `no pip attributes when disabled`() {
            val manifest = ManifestGenerator().generate(configWithPip(pipEnabled = false))

            assertFalse(manifest.contains("android:supportsPictureInPicture=\"true\""), manifest)
            assertFalse(manifest.contains("android:resizeableActivity=\"true\""), manifest)
            assertFalse(manifest.contains("android:pictureInPictureMode"), manifest)
        }

        @Test
        @DisplayName("does NOT emit the picture_in_picture uses-feature declaration")
        fun `no uses-feature when disabled`() {
            val manifest = ManifestGenerator().generate(configWithPip(pipEnabled = false))

            assertFalse(
                manifest.contains("<uses-feature android:name=\"android.software.picture_in_picture\""),
                "Generated manifest must NOT declare picture_in_picture uses-feature when pipEnabled=false:\n$manifest"
            )
        }
    }

    @Nested
    @DisplayName("task state retention")
    inner class TaskStateRetention {
        @Test
        @DisplayName("emits android:alwaysRetainTaskState=\"true\"")
        fun `emits alwaysRetainTaskState true`() {
            val manifest = ManifestGenerator().generate(configWithPip(pipEnabled = false))

            assertTrue(
                manifest.contains("android:alwaysRetainTaskState=\"true\""),
                "Generated manifest must declare alwaysRetainTaskState=true:\n$manifest"
            )
        }
    }

    // =====================================================================
    // ADR-0028: No assumed permissions
    // =====================================================================
    @Nested
    @DisplayName("ADR-0028: permission declarations")
    inner class PermissionDeclarations {

        @Test
        @DisplayName("empty permissions + offlineScreen=true auto-derives ACCESS_NETWORK_STATE only")
        fun `offlineScreen auto-derives network state`() {
            val manifest = ManifestGenerator().generate(
                WebViewAppConfig(
                    app = AppConfig("Test", "app.webview.test", "1.0", 1),
                    site = SiteConfig(
                        startUrl = "https://example.com/",
                        allowedOrigins = listOf("https://example.com")
                    ),
                    permissions = emptyList(),
                    nativeUi = NativeUiConfig(offlineScreen = true)
                )
            )

            assertTrue(
                manifest.contains("android.permission.ACCESS_NETWORK_STATE"),
                "Generated manifest must auto-derive ACCESS_NETWORK_STATE when offlineScreen=true:\n$manifest"
            )
            assertFalse(
                manifest.contains("android.permission.INTERNET"),
                "Generated must NOT declare INTERNET when permissions list is empty:\n$manifest"
            )
        }

        @Test
        @DisplayName("empty permissions + offlineScreen=false emits no permissions")
        fun `no permissions when all empty`() {
            val manifest = ManifestGenerator().generate(
                WebViewAppConfig(
                    app = AppConfig("Test", "app.webview.test", "1.0", 1),
                    site = SiteConfig(
                        startUrl = "https://example.com/",
                        allowedOrigins = listOf("https://example.com")
                    ),
                    permissions = emptyList(),
                    nativeUi = NativeUiConfig(offlineScreen = false)
                )
            )

            assertFalse(
                manifest.lineSequence().any { "<uses-permission" in it && "tools:node=\"remove\"" !in it },
                "Generated manifest must declare no permissions:\n$manifest"
            )
        }

        @Test
        @DisplayName("internet in permissions emits INTERNET")
        fun `internet permission declared`() {
            val manifest = ManifestGenerator().generate(
                WebViewAppConfig(
                    app = AppConfig("Test", "app.webview.test", "1.0", 1),
                    site = SiteConfig(
                        startUrl = "https://example.com/",
                        allowedOrigins = listOf("https://example.com")
                    ),
                    permissions = listOf("internet"),
                    nativeUi = NativeUiConfig(offlineScreen = false)
                )
            )

            assertTrue(
                manifest.contains("android.permission.INTERNET"),
                "Generated manifest must declare INTERNET from permissions list:\n$manifest"
            )
        }

        @Test
        @DisplayName("camera in permissions plus offlineScreen=true emits both")
        fun `permission and derived permission combined`() {
            val manifest = ManifestGenerator().generate(
                WebViewAppConfig(
                    app = AppConfig("Test", "app.webview.test", "1.0", 1),
                    site = SiteConfig(
                        startUrl = "https://example.com/",
                        allowedOrigins = listOf("https://example.com")
                    ),
                    permissions = listOf("internet", "camera"),
                    nativeUi = NativeUiConfig(offlineScreen = true)
                )
            )

            assertTrue(
                manifest.contains("android.permission.INTERNET"),
                "Generated manifest must declare INTERNET:\n$manifest"
            )
            assertTrue(
                manifest.contains("android.permission.CAMERA"),
                "Generated manifest must declare CAMERA:\n$manifest"
            )
            assertTrue(
                manifest.contains("android.permission.ACCESS_NETWORK_STATE"),
                "Generated manifest must auto-derive ACCESS_NETWORK_STATE:\n$manifest"
            )
        }

        @Test
        @DisplayName("ACCESS_NETWORK_STATE not duplicated when in both permissions and offlineScreen")
        fun `network state not duplicated`() {
            val manifest = ManifestGenerator().generate(
                WebViewAppConfig(
                    app = AppConfig("Test", "app.webview.test", "1.0", 1),
                    site = SiteConfig(
                        startUrl = "https://example.com/",
                        allowedOrigins = listOf("https://example.com")
                    ),
                    permissions = listOf("network_state"),
                    nativeUi = NativeUiConfig(offlineScreen = true)
                )
            )

            val count = manifest.split("android.permission.ACCESS_NETWORK_STATE").size - 1
            assertTrue(
                count == 1,
                "Generated manifest must contain exactly one ACCESS_NETWORK_STATE, found $count:\n$manifest"
            )
        }
    }
}