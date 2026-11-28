package app.webview.security

import android.view.MotionEvent
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class ConfirmationGestureGuardTest {
    @Test fun `obscured event cancels clean gesture and blocks until next down`() {
        val guard = ConfirmationGestureGuard()
        assertEquals(ConfirmationGestureGuard.Decision.FORWARD, guard.decide(MotionEvent.ACTION_DOWN, false))
        assertEquals(ConfirmationGestureGuard.Decision.CANCEL_AND_BLOCK, guard.decide(MotionEvent.ACTION_MOVE, true))
        assertEquals(ConfirmationGestureGuard.Decision.BLOCK, guard.decide(MotionEvent.ACTION_UP, false))
        assertEquals(ConfirmationGestureGuard.Decision.FORWARD, guard.decide(MotionEvent.ACTION_DOWN, false))
        assertEquals(ConfirmationGestureGuard.Decision.FORWARD, guard.decide(MotionEvent.ACTION_UP, false))
    }

    @Test fun `obscured down is blocked without cancel`() {
        val guard = ConfirmationGestureGuard()
        assertEquals(ConfirmationGestureGuard.Decision.BLOCK, guard.decide(MotionEvent.ACTION_DOWN, true))
        assertEquals(ConfirmationGestureGuard.Decision.BLOCK, guard.decide(MotionEvent.ACTION_UP, false))
    }
}
