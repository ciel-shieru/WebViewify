package app.webview.generator

import app.webview.generator.WebViewifyPlugin.Companion.PLACEHOLDER_FINGERPRINT
import app.webview.generator.WebViewifyPlugin.Companion.PLACEHOLDER_SENTINEL
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.gradle.api.GradleException
import app.webview.generator.config.AppConfig
import app.webview.generator.config.SiteConfig
import app.webview.generator.config.WebViewAppConfig
import java.io.File
import kotlin.test.assertFailsWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * F-18 per ADR-0019 — verify the `finalizeAssetLinks<Slug>` task's
 * inputs and outputs.
 *
 * - `PLACEHOLDER_FINGERPRINT` / `PLACEHOLDER_SENTINEL` constants exist
 *   in the plugin's companion object and have the expected values
 *   (the sentinel is the substring the CI script greps for).
 * - `parseApksignerOutput` and `parseKeytoolOutput` extract the
 *   SHA-256 fingerprint from fixture output strings.
 * - The `DigitalAssetLinksGenerator`'s output for a real fingerprint
 *   differs from its output for the placeholder.
 */
@DisplayName("AssetLinks finalization — audit F-18 (ADR-0019)")
class AssetLinksFinalizationTest {

    companion object {
        private const val APP_ID = "app.webview.exampleapp"
        private const val REAL_FINGERPRINT = "AB:CD:EF:01:23:45:67:89:AB:CD:EF:01:23:45:67:89:AB:CD:EF:01:23:45:67:89:AB:CD:EF:01:23:45:67:89"
    }

    @TempDir
    lateinit var metadataDir: File

    @Test
    fun `release metadata selects exactly the configured unsplit artifact`() {
        val config = WebViewAppConfig(AppConfig("Fixture", "app.webview.fixture", "1.0", 1), SiteConfig("https://example.com/", listOf("https://example.com")))
        File(metadataDir, "fixture.apk").writeText("fixture")
        val metadata = """{"artifactType":{"type":"APK"},"applicationId":"app.webview.fixture","variantName":"release","elements":[{"type":"SINGLE","filters":[],"attributes":[],"versionCode":1,"versionName":"1.0","outputFile":"fixture.apk"}]}"""
        val file = File(metadataDir, "output-metadata.json")
        file.writeText(metadata)
        assertEquals("fixture.apk", WebViewifyPlugin().selectReleaseApk(metadataDir, config).name)
        file.writeText(metadata.replace("\"versionCode\":1", "\"versionCode\":2"))
        assertFailsWith<GradleException> { WebViewifyPlugin().selectReleaseApk(metadataDir, config) }
        file.writeText(metadata.replace("\"filters\":[]", "\"filters\":[{}]"))
        assertFailsWith<GradleException> { WebViewifyPlugin().selectReleaseApk(metadataDir, config) }
        file.writeText(metadata.replace("fixture.apk", "../fixture.apk"))
        assertFailsWith<GradleException> { WebViewifyPlugin().selectReleaseApk(metadataDir, config) }
    }

    @Nested
    @DisplayName("PLACEHOLDER_FINGERPRINT constant")
    inner class PlaceholderFingerprint {

        @Test
        fun `placeholder is 95 chars (32 bytes hex + 31 colons)`() {
            // 32 bytes * 2 hex chars = 64 hex chars + 31 colons = 95 chars.
            assertEquals(95, PLACEHOLDER_FINGERPRINT.length,
                "PLACEHOLDER_FINGERPRINT must be 95 chars (64 hex + 31 colons)")
        }

        @Test
        fun `placeholder is all zeros`() {
            assertEquals(
                "00".repeat(32).chunked(2).joinToString(":") { it },
                PLACEHOLDER_FINGERPRINT
            )
        }

        @Test
        fun `placeholder contains the sentinel substring`() {
            assertTrue(PLACEHOLDER_FINGERPRINT.contains(PLACEHOLDER_SENTINEL),
                "PLACEHOLDER_FINGERPRINT must contain the PLACEHOLDER_SENTINEL substring")
        }
    }

    @Nested
    @DisplayName("parseApksignerOutput")
    inner class ParseApksigner {

        @Test
        fun `extracts the SHA-256 digest from a real apksigner output`() {
            val output = """
                Verifies
                Verified using v1 scheme (JAR signing): true
                Verified using v2 scheme (APK Signature Scheme v2): true
                Verified using v3 scheme (APK Signature Scheme v3): true
                Number of signers: 1
                Signer #1 certificate DN: CN=Android Debug, O=Android, C=US
                Signer #1 certificate SHA-256 digest: $REAL_FINGERPRINT
                Signer #1 certificate SHA-1 digest: a0:a1:a2:a3:a4:a5:a6:a7:a8:a9:b0:b1:b2:b3:b4:b5:b6:b7:b8:b9
                Signer #1 certificate MD5 digest: 0a:0b:0c:0d:0e:0f:10:11:12:13:14:15:16:17:18:19:1a:1b
            """.trimIndent()
            val fingerprint = WebViewifyPlugin().parseApksignerOutput(output)
            assertNotNull(fingerprint, "must extract the SHA-256 digest")
            assertEquals(REAL_FINGERPRINT.lowercase(), fingerprint)
        }

        @Test
        fun `extracts digest from build tools 37 scheme-specific output`() {
            val output = "Number of signers: 1\nV2 Signer: certificate SHA-256 digest: $REAL_FINGERPRINT"
            assertEquals(REAL_FINGERPRINT.lowercase(), WebViewifyPlugin().parseApksignerOutput(output))
        }

        @Test
        fun `rejects different certificate digests across signing schemes`() {
            val other = "11:".repeat(31) + "11"
            val output = "Number of signers: 1\nV2 Signer: certificate SHA-256 digest: $REAL_FINGERPRINT\n" +
                "V3 Signer: certificate SHA-256 digest: $other"
            assertEquals(null, WebViewifyPlugin().parseApksignerOutput(output))
        }

        @Test
        fun `rejects multiple signers`() {
            val output = "Number of signers: 2\nSigner #1 certificate SHA-256 digest: $REAL_FINGERPRINT\n" +
                "Signer #2 certificate SHA-256 digest: $REAL_FINGERPRINT"
            assertEquals(null, WebViewifyPlugin().parseApksignerOutput(output))
        }

        @Test
        fun `returns null for an empty output`() {
            assertEquals(null, WebViewifyPlugin().parseApksignerOutput(""))
        }

        @Test
        fun `returns null for an output without SHA-256 digest line`() {
            val output = "Verified using v1 scheme (JAR signing): true"
            assertEquals(null, WebViewifyPlugin().parseApksignerOutput(output))
        }
    }

    @Nested
    @DisplayName("parseKeytoolOutput")
    inner class ParseKeytool {

        @Test
        fun `extracts the SHA-256 digest from a real keytool output`() {
            val output = """
                Signer #1:
                X.509 certificate:
                Version: 3
                SerialNumber: 1234567890
                IssuerDN: CN=Android Debug,O=Android,C=US
                StartDate: ...
                ValidTo: ...
                SubjectDN: CN=Android Debug,O=Android,C=US
                PublicKey: ...
                SignatureAlgorithm: SHA256withRSA, OID = 1.2.840.113549.1.1.11
                Certificate fingerprints:
                  SHA1:  A0:A1:A2:A3:A4:A5:A6:A7:A8:A9:B0:B1:B2:B3:B4:B5:B6:B7:B8:B9
                  SHA256: $REAL_FINGERPRINT
                  MD5:    0A:0B:0C:0D:0E:0F:10:11:12:13:14:15:16:17:18:19:1A:1B
                  SHA512: ...
            """.trimIndent()
            val fingerprint = WebViewifyPlugin().parseKeytoolOutput(output)
            assertNotNull(fingerprint, "must extract the SHA256 digest")
            assertEquals(REAL_FINGERPRINT.lowercase(), fingerprint)
        }

        @Test
        fun `returns null for an empty output`() {
            assertEquals(null, WebViewifyPlugin().parseKeytoolOutput(""))
        }

        @Test
        fun `returns null for an output without SHA256 line`() {
            val output = "Signer #1: ..."
            assertEquals(null, WebViewifyPlugin().parseKeytoolOutput(output))
        }
    }

    @Nested
    @DisplayName("DigitalAssetLinksGenerator output differs between real and placeholder")
    inner class GeneratorOutputDiffers {

        private val generator = app.webview.generator.assetlinks.DigitalAssetLinksGenerator()

        @Test
        fun `output for real fingerprint differs from output for placeholder`() {
            val realJson = generator.generate(APP_ID, REAL_FINGERPRINT)
            val placeholderJson = generator.generate(APP_ID, PLACEHOLDER_FINGERPRINT)
            assertFalse(realJson == placeholderJson,
                "output for real fingerprint must differ from output for placeholder")
        }

        @Test
        fun `real-fingerprint output does NOT contain the placeholder sentinel`() {
            val realJson = generator.generate(APP_ID, REAL_FINGERPRINT)
            assertFalse(realJson.contains(PLACEHOLDER_SENTINEL),
                "real-fingerprint output must not contain the placeholder sentinel")
        }

        @Test
        fun `placeholder output DOES contain the placeholder sentinel`() {
            val placeholderJson = generator.generate(APP_ID, PLACEHOLDER_FINGERPRINT)
            assertTrue(placeholderJson.contains(PLACEHOLDER_SENTINEL),
                "placeholder output must contain the placeholder sentinel (CI gate)")
        }
    }
}
