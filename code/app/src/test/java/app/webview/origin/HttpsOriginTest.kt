package app.webview.origin

import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HttpsOriginTest {
    @Test fun `dns hostname and label length boundaries`() {
        val label63 = "a".repeat(63)
        val host253 = listOf(label63, label63, label63, "b".repeat(61)).joinToString(".")
        val host254 = listOf(label63, label63, label63, "b".repeat(62)).joinToString(".")
        assertNotNull(HttpsOrigin.parse("https://$host253", configured = true))
        assertNull(HttpsOrigin.parse("https://$host254", configured = true))
        assertNotNull(HttpsOrigin.parse("https://$label63.example", configured = true))
        assertNull(HttpsOrigin.parse("https://${"a".repeat(64)}.example", configured = true))
        assertNull(HttpsOrigin.parse("https://example.com.", configured = true))
    }
}
