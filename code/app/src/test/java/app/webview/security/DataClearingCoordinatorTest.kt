package app.webview.security

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DataClearingCoordinatorTest {
    @Test
    fun `completed clear advances persistent epoch and stale completion cannot release a new lease`() {
        val before = DataClearingCoordinator.state.value.epoch
        val first = assertNotNull(DataClearingCoordinator.begin())
        DataClearingCoordinator.finish(first, true)
        val completed = DataClearingCoordinator.state.value
        assertFalse(completed.active)
        assertTrue(completed.epoch > before)
        val second = assertNotNull(DataClearingCoordinator.begin())
        DataClearingCoordinator.finish(first, true)
        assertTrue(DataClearingCoordinator.state.value.active)
        assertEquals(second, DataClearingCoordinator.state.value.epoch)
        DataClearingCoordinator.finish(second, true)
        assertEquals(second, DataClearingCoordinator.state.value.epoch)
        assertFalse(DataClearingCoordinator.state.value.active)
    }
}
