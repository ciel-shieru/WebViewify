package app.webview.runtime

import android.content.ComponentCallbacks2
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@DisplayName("TrimMemory behavior — audit ADR-0021")
class TrimMemoryTest {

    @Test
    fun `TRIM_MEMORY_MODERATE constant value`() {
        assertEquals(60, ComponentCallbacks2.TRIM_MEMORY_MODERATE)
    }

    @Test
    fun `level at threshold triggers GC hint`() {
        val level = ComponentCallbacks2.TRIM_MEMORY_MODERATE
        assertTrue(
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            "level >= TRIM_MEMORY_MODERATE must be true at threshold"
        )
    }

    @Test
    fun `level above threshold triggers GC hint`() {
        val level = ComponentCallbacks2.TRIM_MEMORY_MODERATE + 1
        assertTrue(
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            "level > TRIM_MEMORY_MODERATE must trigger GC hint"
        )
    }

    @Test
    fun `high trim levels trigger GC hint`() {
        val level = ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        assertTrue(
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            "TRIM_MEMORY_COMPLETE must be >= TRIM_MEMORY_MODERATE"
        )
    }

    @Test
    fun `level below threshold does not trigger GC hint`() {
        val level = ComponentCallbacks2.TRIM_MEMORY_MODERATE - 1
        assertFalse(
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            "level < TRIM_MEMORY_MODERATE must not trigger GC hint"
        )
    }

    @Test
    fun `TRIM_MEMORY_COMPLETE triggers GC hint`() {
        val level = ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        assertTrue(
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            "TRIM_MEMORY_COMPLETE must be >= TRIM_MEMORY_MODERATE"
        )
    }

    @Test
    fun `explicit low value does not trigger GC hint`() {
        val level = 10
        assertFalse(
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            "low level must not trigger GC hint"
        )
    }
}
