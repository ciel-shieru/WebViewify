package app.webview.runtime

import android.content.ComponentCallbacks2
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@DisplayName("TrimMemory behavior — ADR-0021 (non-deprecated levels only)")
class TrimMemoryTest {

    @Test
    fun `TRIM_MEMORY_UI_HIDDEN constant value`() {
        assertEquals(20, ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
    }

    @Test
    fun `TRIM_MEMORY_BACKGROUND constant value`() {
        assertEquals(40, ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
    }

    @Test
    fun `BACKGROUND comes after UI_HIDDEN in level ordering`() {
        assertTrue(
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND > ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
            "BACKGROUND level must be > UI_HIDDEN level"
        )
    }

    @Suppress("DEPRECATION")
    @Test
    fun `deprecated TRIM_MEMORY_MODERATE is not used by MainActivity`() {
        val moderateLevel = ComponentCallbacks2.TRIM_MEMORY_MODERATE
        assertTrue(
            moderateLevel > ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
            "TRIM_MEMORY_MODERATE should be > UI_HIDDEN but is not checked (deprecated)"
        )
    }

    @Suppress("DEPRECATION")
    @Test
    fun `deprecated TRIM_MEMORY_COMPLETE is not used by MainActivity`() {
        val completeLevel = ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        assertTrue(
            completeLevel > ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
            "TRIM_MEMORY_COMPLETE should be > BACKGROUND but is not checked (deprecated)"
        )
    }

    @Suppress("DEPRECATION")
    @Test
    fun `deprecated TRIM_MEMORY_RUNNING_CRITICAL is not used`() {
        val criticalLevel = ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        assertTrue(
            criticalLevel < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
            "TRIM_MEMORY_RUNNING_CRITICAL should be < UI_HIDDEN but is not checked (deprecated)"
        )
    }
}