package app.webview.security

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.test.assertTrue
import kotlin.test.assertFalse

@DisplayName("OriginAllowlist hostname matching logic")
class OriginAllowlistTest {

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

        return OriginAllowlist.getInstance(context).also {
            // Reset singleton for next test
            // Note: In real tests this would need proper isolation;
            // we use the mock context approach to control behavior
        }
    }

    @Nested
    @DisplayName("isAllowedOrigin — HTTPS matching")
    inner class HttpsMatching {

        @Test
        fun `allowed HTTPS domain returns true`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("example.com"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertTrue(allowlist.isAllowedOrigin("https://example.com/"))
        }

        @Test
        fun `different domain returns false`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("example.com"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertFalse(allowlist.isAllowedOrigin("https://different.com/"))
        }

        @Test
        fun `HTTP URL always returns false`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("example.com"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertFalse(allowlist.isAllowedOrigin("http://example.com/"))
        }

        @Test
        fun `file URL returns false`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertFalse(allowlist.isAllowedOrigin("file:///etc/passwd"))
        }

        @Test
        fun `content URL returns false`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertFalse(allowlist.isAllowedOrigin("content://com.example.provider/data"))
        }

        @Test
        fun `data URL returns false`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertFalse(allowlist.isAllowedOrigin("data:text/html,<script>alert(1)</script>"))
        }

        @Test
        fun `javascript URL returns false`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertFalse(allowlist.isAllowedOrigin("javascript:alert(1)"))
        }

        @Test
        fun `intent URL returns false`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertFalse(allowlist.isAllowedOrigin("intent://example.com#Intent;scheme=https;end"))
        }

        @Test
        fun `blank URL returns false`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertFalse(allowlist.isAllowedOrigin(""))
        }

        @Test
        fun `null-like URL returns false`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertFalse(allowlist.isAllowedOrigin("   "))
        }
    }

    @Nested
    @DisplayName("about:blank handling")
    inner class AboutBlankHandling {

        @Test
        fun `about:blank is allowed per policy`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertTrue(allowlist.isAllowedOrigin("about:blank"))
        }

        @Test
        fun `about:blank passes navigation check`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertTrue(allowlist.isAllowedForNavigation("about:blank"))
        }
    }

    @Nested
    @DisplayName("Wildcard matching")
    inner class WildcardMatching {

        @Test
        fun `wildcard *.example.com matches sub.example.com`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("*.example.com"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertTrue(allowlist.isAllowedOrigin("https://sub.example.com/"))
        }

        @Test
        fun `wildcard *.example.com matches deep.sub.example.com`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("*.example.com"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertTrue(allowlist.isAllowedOrigin("https://deep.sub.example.com/"))
        }

        @Test
        fun `wildcard *.example.com does NOT match exact example.com`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("*.example.com"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertFalse(allowlist.isAllowedOrigin("https://example.com/"))
        }

        @Test
        fun `wildcard matching is case insensitive`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("*.EXAMPLE.COM"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertTrue(allowlist.isAllowedOrigin("https://sub.example.com/"))
        }
    }

    @Nested
    @DisplayName("Port numbers")
    inner class PortNumbers {

        @Test
        fun `URL with port number matches when host matches`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("example.com"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertTrue(allowlist.isAllowedOrigin("https://example.com:8443/"))
        }
    }

    @Nested
    @DisplayName("Path components stripped")
    inner class PathStripping {

        @Test
        fun `path components are stripped for origin matching`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("example.com"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertTrue(allowlist.isAllowedOrigin("https://example.com/path/to/page"))
        }

        @Test
        fun `query string does not affect origin matching`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("example.com"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertTrue(allowlist.isAllowedOrigin("https://example.com/?query=value"))
        }

        @Test
        fun `fragment does not affect origin matching`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("example.com"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertTrue(allowlist.isAllowedOrigin("https://example.com/#fragment"))
        }
    }

    @Nested
    @DisplayName("Custom allowed schemes")
    inner class CustomAllowedSchemes {

        @Test
        fun `mailto allowed when in allowedSchemes`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(setOf("mailto"))
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertTrue(allowlist.isAllowedOrigin("mailto:test@example.com"))
        }

        @Test
        fun `tel allowed when in allowedSchemes`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(setOf("tel"))
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertTrue(allowlist.isAllowedOrigin("tel:+1234567890"))
        }

        @Test
        fun `scheme not in allowedSchemes returns false`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(setOf("mailto"))
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertFalse(allowlist.isAllowedOrigin("tel:+1234567890"))
        }
    }

    @Nested
    @DisplayName("isAllowedForNavigation")
    inner class NavigationChecks {

        @Test
        fun `https allowed origin passes navigation`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("example.com"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertTrue(allowlist.isAllowedForNavigation("https://example.com/"))
        }

        @Test
        fun `custom scheme allowed origin fails navigation check`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(setOf("mailto"))
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertFalse(allowlist.isAllowedForNavigation("mailto:test@example.com"))
        }

        @Test
        fun `unallowed domain fails navigation`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("example.com"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            assertFalse(allowlist.isAllowedForNavigation("https://evil.com/"))
        }
    }

    @Nested
    @DisplayName("getters")
    inner class Getters {

        @Test
        fun `getAllowedOrigins returns configured origins`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(setOf("example.com", "cdn.example.com"))
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(emptySet())
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            val origins = allowlist.getAllowedOrigins()
            assertTrue(origins.toSet() == setOf("example.com", "cdn.example.com"))
        }

        @Test
        fun `getAllowedSchemes returns configured schemes`() {
            val prefs: SharedPreferences = mock()
            whenever(prefs.getStringSet("allowed_origins", emptySet())).thenReturn(emptySet())
            whenever(prefs.getStringSet("allowed_schemes", emptySet())).thenReturn(setOf("mailto", "tel"))
            val context: Context = mock()
            whenever(context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)).thenReturn(prefs)
            whenever(context.applicationContext).thenReturn(context)

            val allowlist = OriginAllowlist(context)
            val schemes = allowlist.getAllowedSchemes()
            assertTrue(schemes == setOf("mailto", "tel"))
        }
    }
}
