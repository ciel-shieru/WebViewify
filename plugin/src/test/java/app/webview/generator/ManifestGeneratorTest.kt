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
}