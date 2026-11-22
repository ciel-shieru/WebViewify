package app.webview.security

import android.content.Context
import android.content.SharedPreferences
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.test.assertTrue
import kotlin.test.assertFalse

@DisplayName("OriginAllowlist hostname matching logic")
class OriginAllowlistTest {

    @BeforeEach
    fun reset() {
        OriginAllowlist.resetInstance()
    }

    private fun buildAllowlist(
        origins: List<String> = emptyList(),
        schemes: Set<String> = emptySet()
    ): OriginAllowlist {
        val prefs: SharedPreferences = mock()
        whenever(prefs.getStringSet("allowed_origins", emptySet()))
            .thenReturn(origins.toSet())
        whenever(prefs.getStringSet("allowed_schemes", emptySet()))
            .thenReturn(schemes)

        val context: Context = mock()
        whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE))
            .thenReturn(prefs)
        whenever(context.applicationContext).thenReturn(context)

        return OriginAllowlist(context)
    }

    @Test
    fun `origin comparison includes effective port and rejects malformed authorities`() {
        val allowlist = buildAllowlist(origins = listOf("https://example.com", "https://*.example.com:8443"))
        assertTrue(allowlist.isAllowedForNavigation("https://example.com:443/path"))
        assertFalse(allowlist.isAllowedForNavigation("https://example.com:8443/path"))
        assertTrue(allowlist.isAllowedForNavigation("https://sub.example.com:8443/path"))
        assertFalse(allowlist.isAllowedForNavigation("https://sub.example.com/path"))
        assertFalse(allowlist.isAllowedForNavigation("https://user@example.com/path"))
        assertFalse(allowlist.isAllowedForNavigation("https://example.com:65536/path"))
        assertFalse(allowlist.isAllowedForNavigation("about:blank#fragment"))
        assertFalse(allowlist.isAllowedForNavigation("https://example.0x/"))
    }

    @Nested
    @DisplayName("isAllowedOrigin - HTTPS matching")
    inner class HttpsMatching {

        @Test
        fun `allowed HTTPS domain returns true`() {
            val allowlist = buildAllowlist(origins = listOf("https://example.com"))
            assertTrue(allowlist.isAllowedOrigin("https://example.com/"))
        }

        @Test
        fun `different domain returns false`() {
            val allowlist = buildAllowlist(origins = listOf("https://example.com"))
            assertFalse(allowlist.isAllowedOrigin("https://different.com/"))
        }

        @Test
        fun `HTTP URL always returns false`() {
            val allowlist = buildAllowlist(origins = listOf("https://example.com"))
            assertFalse(allowlist.isAllowedOrigin("http://example.com/"))
        }

        @Test
        fun `file URL returns false`() {
            val allowlist = buildAllowlist()
            assertFalse(allowlist.isAllowedOrigin("file:///etc/passwd"))
        }

        @Test
        fun `content URL returns false`() {
            val allowlist = buildAllowlist()
            assertFalse(allowlist.isAllowedOrigin("content://com.example.provider/data"))
        }

        @Test
        fun `data URL returns false`() {
            val allowlist = buildAllowlist()
            assertFalse(allowlist.isAllowedOrigin("data:text/html,<script>alert(1)</script>"))
        }

        @Test
        fun `javascript URL returns false`() {
            val allowlist = buildAllowlist()
            assertFalse(allowlist.isAllowedOrigin("javascript:alert(1)"))
        }

        @Test
        fun `intent URL returns false`() {
            val allowlist = buildAllowlist()
            assertFalse(allowlist.isAllowedOrigin("intent://example.com#Intent;scheme=https;end"))
        }

        @Test
        fun `blank URL returns false`() {
            val allowlist = buildAllowlist()
            assertFalse(allowlist.isAllowedOrigin(""))
        }

        @Test
        fun `null-like URL returns false`() {
            val allowlist = buildAllowlist()
            assertFalse(allowlist.isAllowedOrigin("   "))
        }
    }

    @Nested
    @DisplayName("about blank handling")
    inner class AboutBlankHandling {

        @Test
        fun `about blank is allowed per policy`() {
            val allowlist = buildAllowlist()
            assertTrue(allowlist.isAllowedOrigin("about:blank"))
        }

        @Test
        fun `about blank passes navigation check`() {
            val allowlist = buildAllowlist()
            assertTrue(allowlist.isAllowedForNavigation("about:blank"))
        }
    }

    @Nested
    @DisplayName("Wildcard matching")
    inner class WildcardMatching {

        @Test
        fun `wildcard star example com matches sub example com`() {
            val allowlist = buildAllowlist(origins = listOf("https://*.example.com"))
            assertTrue(allowlist.isAllowedOrigin("https://sub.example.com/"))
        }

        @Test
        fun `wildcard star example com matches deep sub example com`() {
            val allowlist = buildAllowlist(origins = listOf("https://*.example.com"))
            assertTrue(allowlist.isAllowedOrigin("https://deep.sub.example.com/"))
        }

        @Test
        fun `wildcard star example com does NOT match exact example com`() {
            val allowlist = buildAllowlist(origins = listOf("https://*.example.com"))
            assertFalse(allowlist.isAllowedOrigin("https://example.com/"))
        }

        @Test
        fun `wildcard matching is case insensitive`() {
            val allowlist = buildAllowlist(origins = listOf("https://*.EXAMPLE.COM"))
            assertTrue(allowlist.isAllowedOrigin("https://sub.example.com/"))
        }

        // F-28 per ADR-0017: the AppGenerator emits the full origin form
        // `https://*.example.com` (not the bare `*.example.com` host form).
        // The runtime must match this. Pre-ADR-0017 the `startsWith("*.")`
        // check used the full pattern, so the AppGenerator-emitted form was
        // rejected at runtime even when the validator accepted it.
        @Test
        fun `wildcard full origin form https star example com matches sub example com`() {
            val allowlist = buildAllowlist(origins = listOf("https://*.example.com"))
            assertTrue(allowlist.isAllowedOrigin("https://sub.example.com/"))
        }

        @Test
        fun `wildcard full origin form matches deep sub example com`() {
            val allowlist = buildAllowlist(origins = listOf("https://*.example.com"))
            assertTrue(allowlist.isAllowedOrigin("https://deep.sub.example.com/"))
        }

        @Test
        fun `wildcard full origin form does NOT match exact example com`() {
            val allowlist = buildAllowlist(origins = listOf("https://*.example.com"))
            assertFalse(allowlist.isAllowedOrigin("https://example.com/"))
        }
    }

    @Nested
    @DisplayName("Port numbers")
    inner class PortNumbers {

        @Test
        fun `URL with different port does not match`() {
            val allowlist = buildAllowlist(origins = listOf("https://example.com"))
            assertFalse(allowlist.isAllowedOrigin("https://example.com:8443/"))
        }
    }

    @Nested
    @DisplayName("Path components stripped")
    inner class PathStripping {

        @Test
        fun `path components are stripped for origin matching`() {
            val allowlist = buildAllowlist(origins = listOf("https://example.com"))
            assertTrue(allowlist.isAllowedOrigin("https://example.com/path/to/page"))
        }

        @Test
        fun `query string does not affect origin matching`() {
            val allowlist = buildAllowlist(origins = listOf("https://example.com"))
            assertTrue(allowlist.isAllowedOrigin("https://example.com/?query=value"))
        }

        @Test
        fun `fragment does not affect origin matching`() {
            val allowlist = buildAllowlist(origins = listOf("https://example.com"))
            assertTrue(allowlist.isAllowedOrigin("https://example.com/#fragment"))
        }
    }

    @Nested
    @DisplayName("Custom allowed schemes")
    inner class CustomAllowedSchemes {

        @Test
        fun `mailto allowed when in allowedSchemes`() {
            val allowlist = buildAllowlist(schemes = setOf("mailto"))
            assertTrue(allowlist.isAllowedOrigin("mailto:test@example.com"))
        }

        @Test
        fun `tel allowed when in allowedSchemes`() {
            val allowlist = buildAllowlist(schemes = setOf("tel"))
            assertTrue(allowlist.isAllowedOrigin("tel:+1234567890"))
        }

        @Test
        fun `scheme not in allowedSchemes returns false`() {
            val allowlist = buildAllowlist(schemes = setOf("mailto"))
            assertFalse(allowlist.isAllowedOrigin("tel:+1234567890"))
        }
    }

    @Nested
    @DisplayName("isAllowedForNavigation")
    inner class NavigationChecks {

        @Test
        fun `https allowed origin passes navigation`() {
            val allowlist = buildAllowlist(origins = listOf("https://example.com"))
            assertTrue(allowlist.isAllowedForNavigation("https://example.com/"))
        }

        @Test
        fun `custom scheme allowed origin fails navigation check`() {
            val allowlist = buildAllowlist(schemes = setOf("mailto"))
            assertFalse(allowlist.isAllowedForNavigation("mailto:test@example.com"))
        }

        @Test
        fun `unallowed domain fails navigation`() {
            val allowlist = buildAllowlist(origins = listOf("https://example.com"))
            assertFalse(allowlist.isAllowedForNavigation("https://evil.com/"))
        }
    }

    @Nested
    @DisplayName("URL pattern matching in allowlist")
    inner class UrlPatternMatching {

        @Test
        fun `full URL pattern matches hostname`() {
            val allowlist = buildAllowlist(origins = listOf("https://login.example.com"))
            assertTrue(allowlist.isAllowedOrigin("https://login.example.com/"))
        }

        @Test
        fun `full URL pattern with HTTPS matches hostname`() {
            val allowlist = buildAllowlist(origins = listOf("https://example.com"))
            assertTrue(allowlist.isAllowedOrigin("https://example.com/"))
        }

        @Test
        fun `full URL pattern with query params matches hostname`() {
            val allowlist = buildAllowlist(origins = listOf("https://login.example.com?redirect"))
            assertTrue(allowlist.isAllowedOrigin("https://login.example.com/"))
        }

        @Test
        fun `hostname-only pattern matches same hostname`() {
            val allowlist = buildAllowlist(origins = listOf("https://login.example.com"))
            assertTrue(allowlist.isAllowedOrigin("https://login.example.com/"))
        }

        @Test
        fun `wildcard pattern matches subdomain`() {
            val allowlist = buildAllowlist(origins = listOf("https://*.example.com"))
            assertTrue(allowlist.isAllowedOrigin("https://login.example.com/"))
        }

        @Test
        fun `full URL wildcard pattern does not match subdomain`() {
            // F-28 per ADR-0017: the pattern `*.https://host` is malformed
            // (it nests `*.` into the scheme), and ConfigValidator rejects
            // it at build time. The runtime falls back to exact-host matching,
            // which does not match the subdomain.
            val allowlist = buildAllowlist(origins = listOf("*.https://login.example.com"))
            assertFalse(allowlist.isAllowedOrigin("https://login.example.com/"))
        }

        @Test
        fun `different domains do not match`() {
            val allowlist = buildAllowlist(origins = listOf("https://office.example.com"))
            assertFalse(allowlist.isAllowedOrigin("https://gmail.com/"))
        }

        @Test
        fun `full URL pattern with different domain does not match`() {
            val allowlist = buildAllowlist(origins = listOf("https://example.com"))
            assertFalse(allowlist.isAllowedOrigin("https://different.com/"))
        }

        @Test
        fun `wildcard full URL pattern does not match different domain`() {
            // F-28 per ADR-0017: same as above — the malformed pattern
            // `*.https://host` is rejected at validation time, and at runtime
            // falls back to exact-host matching, which does not match a
            // different domain.
            val allowlist = buildAllowlist(origins = listOf("*.https://example.com"))
            assertFalse(allowlist.isAllowedOrigin("https://different.com/"))
        }

        @Test
        fun `webapp-e redirect with query params matches allowed origin`() {
            val allowlist = buildAllowlist(origins = listOf(
                "https://webmail.example.com",
                "https://login.example.com"
            ))
            assertTrue(allowlist.isAllowedOrigin("https://login.example.com/common/oauth/v2.0/authorize?client_id=blah"))
        }

        @Test
        fun `redirect with path and query matches hostname only`() {
            val allowlist = buildAllowlist(origins = listOf("https://webmail.example.com"))
            assertTrue(allowlist.isAllowedOrigin("https://webmail.example.com/mail/?query=value"))
        }
    }

    @Nested
    @DisplayName("getters")
    inner class Getters {

        @Test
        fun `getAllowedOrigins returns configured origins`() {
            val allowlist = buildAllowlist(origins = listOf("https://example.com", "https://cdn.example.com"))
            val origins = allowlist.getAllowedOrigins()
            assertTrue(origins.toSet() == setOf("https://example.com", "https://cdn.example.com"))
        }

        @Test
        fun `getAllowedSchemes returns configured schemes`() {
            val allowlist = buildAllowlist(schemes = setOf("mailto", "tel"))
            val schemes = allowlist.getAllowedSchemes()
            assertTrue(schemes == setOf("mailto", "tel"))
        }
    }
}
