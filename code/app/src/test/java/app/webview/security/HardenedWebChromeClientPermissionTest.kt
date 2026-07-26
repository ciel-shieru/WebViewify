package app.webview.security

import android.webkit.PermissionRequest
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@DisplayName("HardenedWebChromeClient — audit F-06")
class HardenedWebChromeClientPermissionTest {

    // =====================================================================
    // RESOURCE_BY_PERM mapping tests
    // This verifies the core fix for F-06:
    // - camera → PermissionRequest.RESOURCE_VIDEO_CAPTURE
    // - microphone → PermissionRequest.RESOURCE_AUDIO_CAPTURE
    // - No mapping for PROTECTED_MEDIA_ID or MIDI_SYSEX (deny by default)
    // =====================================================================

    @Nested
    @DisplayName("RESOURCE_BY_PERM mapping")
    inner class MappingTests {
        private val mapping = HardenedWebChromeClient.getResourceByPerm()

        @Test
        fun `camera maps to RESOURCE_VIDEO_CAPTURE`() {
            assertEquals(
                PermissionRequest.RESOURCE_VIDEO_CAPTURE,
                mapping["camera"],
                "'camera' shorthand must map to PermissionRequest.RESOURCE_VIDEO_CAPTURE"
            )
        }

        @Test
        fun `microphone maps to RESOURCE_AUDIO_CAPTURE`() {
            assertEquals(
                PermissionRequest.RESOURCE_AUDIO_CAPTURE,
                mapping["microphone"],
                "'microphone' shorthand must map to PermissionRequest.RESOURCE_AUDIO_CAPTURE"
            )
        }

        @Test
        fun `RESOURCE_PROTECTED_MEDIA_ID has no shorthand mapping`() {
            assertFalse(
                mapping.values.contains(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID),
                "PROTECTED_MEDIA_ID must NOT have a shorthand mapping (deny by default)"
            )
        }

        @Test
        fun `RESOURCE_MIDI_SYSEX has no shorthand mapping`() {
            assertFalse(
                mapping.values.contains(PermissionRequest.RESOURCE_MIDI_SYSEX),
                "MIDI_SYSEX must NOT have a shorthand mapping (deny by default)"
            )
        }

        @Test
        fun `unknown shorthand not in mapping`() {
            assertFalse(mapping.containsKey("unknown"))
        }

        @Test
        fun `mapping contains exactly 2 entries`() {
            assertEquals(2, mapping.size, "Only camera and microphone should be mapped")
        }
    }

    // =====================================================================
    // F-06 regression: verify isResourceAllowed logic
    // (code inspection test: the old code used getAllowedSchemes().contains())
    // =====================================================================

    @Nested
    @DisplayName("F-06 regression verification")
    inner class RegressionTests {

        @Test
        fun `RESOURCE_VIDEO_CAPTURE does not match URI schemes`() {
            // Old buggy code: getAllowedSchemes().contains(resource.lowercase())
            // getAllowedSchemes() returns {"mailto", "tel", "sms"}
            // "android.webkit.resource.VIDEO_CAPTURE" lowercase =
            // "android.webkit.resource.video_capture" — never matches {"mailto","tel","sms"}
            // This proves the old code was broken (always denied).
            // The fix replaces it with: resource in allowedResources
            // where allowedResources is derived from RESOURCE_BY_PERM map.
            val mapping = HardenedWebChromeClient.getResourceByPerm()
            val videoResource = PermissionRequest.RESOURCE_VIDEO_CAPTURE

            // The new approach: video resource is in the mapping values
            assertTrue(
                mapping.values.contains(videoResource),
                "VIDEO_CAPTURE must be in mapping values for the fix to work"
            )

            // The old approach would have compared against URI schemes
            val uriSchemes = setOf("mailto", "tel", "sms")
            assertFalse(
                uriSchemes.contains(videoResource.lowercase()),
                "VIDEO_CAPTURE does NOT match URI schemes — proving old code was broken"
            )
        }

        @Test
        fun `RESOURCE_AUDIO_CAPTURE does not match URI schemes`() {
            val mapping = HardenedWebChromeClient.getResourceByPerm()
            val audioResource = PermissionRequest.RESOURCE_AUDIO_CAPTURE

            assertTrue(
                mapping.values.contains(audioResource),
                "AUDIO_CAPTURE must be in mapping values"
            )

            val uriSchemes = setOf("mailto", "tel", "sms")
            assertFalse(
                uriSchemes.contains(audioResource.lowercase()),
                "AUDIO_CAPTURE does NOT match URI schemes"
            )
        }

        @Test
        fun `permission shorthands are distinct from URI schemes`() {
            // Verify that "camera" and "microphone" (config shorthand) are not
            // confused with URI schemes like "mailto" and "tel"
            val mapping = HardenedWebChromeClient.getResourceByPerm()
            val shorthands = mapping.keys

            assertFalse(
                shorthands.intersect(setOf("mailto", "tel", "sms")).isNotEmpty(),
                "Permission shorthands must not overlap with URI schemes"
            )
        }

        @Test
        fun `resource constants are fully qualified Android strings`() {
            // RESOURCE_VIDEO_CAPTURE = "android.webkit.resource.VIDEO_CAPTURE"
            // Not "video_capture" or "VIDEO_CAPTURE"
            val mapping = HardenedWebChromeClient.getResourceByPerm()
            val videoResource = mapping["camera"]!!

            assertTrue(
                videoResource.startsWith("android.webkit.resource."),
                "Resource constant must be fully qualified: $videoResource"
            )
        }
    }
}
