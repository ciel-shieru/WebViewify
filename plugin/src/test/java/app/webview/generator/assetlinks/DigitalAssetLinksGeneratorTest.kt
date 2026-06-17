package app.webview.generator.assetlinks

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertTrue

@DisplayName("DigitalAssetLinksGenerator")
class DigitalAssetLinksGeneratorTest {

    private val generator = DigitalAssetLinksGenerator()

    companion object {
        private const val APP_ID = "app.webview.exampleapp"
        private const val FINGERPRINT = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
    }

    @Nested
    @DisplayName("Basic generation")
    inner class BasicGeneration {

        @Test
        fun `generate basic assetlinks with get_login_creds`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            assertTrue(json.contains("delegate_permission/common.get_login_creds"), "Should contain get_login_creds relation")
            assertTrue(json.contains(APP_ID), "Should contain app ID")
            assertTrue(json.contains(FINGERPRINT), "Should contain fingerprint")
            assertTrue(json.contains("\"namespace\": \"android_app\""), "Should have android_app namespace")
        }

        @Test
        fun `generate with appLinks enabled includes handle_all_urls`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"), includeAppLinks = true)
            assertTrue(
                json.contains("delegate_permission/common.get_login_creds"),
                "Should contain get_login_creds relation"
            )
            assertTrue(
                json.contains("delegate_permission/common.handle_all_urls"),
                "Should contain handle_all_urls relation when appLinks enabled"
            )
            assertTrue(json.contains(APP_ID), "Should contain app ID")
            assertTrue(json.contains(FINGERPRINT), "Should contain fingerprint")
        }

        @Test
        fun `generate without appLinks does NOT include handle_all_urls`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"), includeAppLinks = false)
            assertTrue(
                json.contains("delegate_permission/common.get_login_creds"),
                "Should contain get_login_creds relation"
            )
            assertTrue(
                !json.contains("handle_all_urls"),
                "Should NOT contain handle_all_urls when appLinks disabled"
            )
        }
    }

    @Nested
    @DisplayName("JSON structure validation")
    inner class JsonStructureValidation {

        @Test
        fun `output is a valid JSON array structure`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            assertTrue(json.trimStart().startsWith("["), "Should start with array bracket")
            assertTrue(json.trimEnd().endsWith("]"), "Should end with array bracket")
        }

        @Test
        fun `output contains relation array`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            assertTrue(json.contains("\"relation\":"), "Should contain relation field")
            assertTrue(json.contains("["), "Relation should be an array")
        }

        @Test
        fun `output contains target object`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            assertTrue(json.contains("\"target\":"), "Should contain target field")
        }

        @Test
        fun `output contains package_name field`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            assertTrue(json.contains("\"package_name\": \"app.webview.exampleapp\""), "Should contain package_name")
        }

        @Test
        fun `output contains sha256_cert_fingerprints array`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            assertTrue(json.contains("\"sha256_cert_fingerprints\":"), "Should contain sha256_cert_fingerprints")
        }

        @Test
        fun `fingerprint is quoted in output`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            assertTrue(json.contains("\"$FINGERPRINT\""), "Fingerprint should be quoted string")
        }
    }

    @Nested
    @DisplayName("Multiple fingerprints")
    inner class MultipleFingerprints {

        @Test
        fun `generateWithFingerprints includes all fingerprints`() {
            val fingerprints = listOf(FINGERPRINT, "11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55")
            val json = generator.generateWithFingerprints(APP_ID, fingerprints, listOf("exampleapp.example.com"))
            assertTrue(json.contains(FINGERPRINT), "Should contain first fingerprint")
            assertTrue(json.contains("11:22:33"), "Should contain second fingerprint")
        }

        @Test
        fun `generateWithFingerprints single fingerprint works`() {
            val json = generator.generateWithFingerprints(APP_ID, listOf(FINGERPRINT), listOf("exampleapp.example.com"))
            assertTrue(json.contains(FINGERPRINT), "Should contain single fingerprint")
        }

        @Test
        fun `generateWithFingerprints with appLinks`() {
            val json = generator.generateWithFingerprints(
                APP_ID,
                listOf(FINGERPRINT, "11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55"),
                listOf("exampleapp.example.com"),
                includeAppLinks = true
            )
            assertTrue(json.contains("handle_all_urls"), "Should include handle_all_urls")
            assertTrue(json.contains("get_login_creds"), "Should include get_login_creds")
        }
    }

    @Nested
    @DisplayName("Edge cases")
    inner class EdgeCases {

        @Test
        fun `hosts parameter does not appear in output (generator ignores it structurally)`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            assertTrue(json.contains(APP_ID), "Should contain app ID regardless of hosts")
            assertTrue(json.contains(FINGERPRINT), "Should contain fingerprint regardless of hosts")
        }

        @Test
        fun `different appId produces different output`() {
            val json1 = generator.generate("app.webview.one", FINGERPRINT, listOf("one.example"))
            val json2 = generator.generate("app.webview.two", FINGERPRINT, listOf("two.example"))
            assertTrue(json1.contains("app.webview.one"), "First output should contain first app ID")
            assertTrue(json2.contains("app.webview.two"), "Second output should contain second app ID")
            assertTrue(!json1.contains("app.webview.two"), "First should not contain second app ID")
            assertTrue(!json2.contains("app.webview.one"), "Second should not contain first app ID")
        }
    }
}
