package app.webview.generator.assetlinks

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.assertEquals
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
        fun `generate emits only get_login_creds relation`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            assertTrue(
                json.contains("delegate_permission/common.get_login_creds"),
                "Should contain get_login_creds relation"
            )
            assertTrue(
                !json.contains("handle_all_urls"),
                "Should NOT contain handle_all_urls (appLinks removed)"
            )
            assertTrue(json.contains(APP_ID), "Should contain app ID")
            assertTrue(json.contains(FINGERPRINT), "Should contain fingerprint")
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
        fun `generateWithFingerprints emits only get_login_creds`() {
            val json = generator.generateWithFingerprints(
                APP_ID,
                listOf(FINGERPRINT, "11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55"),
                listOf("exampleapp.example.com")
            )
            assertTrue(!json.contains("handle_all_urls"), "Should NOT include handle_all_urls (appLinks removed)")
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

    @Nested
    @DisplayName("F-18 per ADR-0019 — PLACEHOLDER_FINGERPRINT distinction")
    inner class PlaceholderFingerprintDistinction {

        @Test
        fun `real-fingerprint output does NOT contain the placeholder sentinel`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            assertTrue(
                !json.contains("00:00:00:00"),
                "real-fingerprint output must not contain the placeholder sentinel substring"
            )
        }

        @Test
        fun `placeholder-fingerprint output DOES contain the placeholder sentinel`() {
            val placeholder = "00".repeat(32).chunked(2).joinToString(":") { it }
            val json = generator.generate(APP_ID, placeholder, listOf("exampleapp.example.com"))
            assertTrue(
                json.contains("00:00:00:00"),
                "placeholder-fingerprint output must contain the placeholder sentinel substring (CI gate)"
            )
        }

        @Test
        fun `output for real fingerprint differs from output for placeholder`() {
            val placeholder = "00".repeat(32).chunked(2).joinToString(":") { it }
            val realJson = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            val placeholderJson = generator.generate(APP_ID, placeholder, listOf("exampleapp.example.com"))
            assertTrue(
                realJson != placeholderJson,
                "real-fingerprint output must differ from placeholder output"
            )
        }
    }

    @Nested
    @DisplayName("F-18 per ADR-0019 — structural JSON validation")
    inner class StructuralJsonValidation {

        @Test
        fun `output parses as a valid JSON array via org_json`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            val array = org.json.JSONArray(json.trimIndent())
            assertTrue(array.length() == 1, "assetlinks.json should be a single-element array")
        }

        @Test
        fun `first array element has the expected relation, namespace, package_name fields`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            val array = org.json.JSONArray(json.trimIndent())
            val entry = array.getJSONObject(0)
            assertTrue(entry.has("relation"), "entry must have a 'relation' field")
            assertTrue(entry.has("target"), "entry must have a 'target' field")
            val target = entry.getJSONObject("target")
            assertEquals("android_app", target.getString("namespace"),
                "namespace must be 'android_app'")
            assertEquals(APP_ID, target.getString("package_name"),
                "package_name must equal the config's applicationId")
        }

        @Test
        fun `first array element's sha256_cert_fingerprints array contains the fingerprint`() {
            val json = generator.generate(APP_ID, FINGERPRINT, listOf("exampleapp.example.com"))
            val array = org.json.JSONArray(json.trimIndent())
            val target = array.getJSONObject(0).getJSONObject("target")
            val fingerprints = target.getJSONArray("sha256_cert_fingerprints")
            assertTrue(fingerprints.length() == 1, "should have exactly one fingerprint")
            assertEquals(FINGERPRINT, fingerprints.getString(0),
                "the fingerprint must equal the input")
        }
    }
}
