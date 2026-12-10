package app.webview.security

import android.app.AlertDialog
import android.view.MotionEvent
import android.view.Window

/** Tracks a gesture across the whole window so an obscured move or up cancels it. */
internal class ConfirmationGestureGuard {
    internal enum class Decision { FORWARD, CANCEL_AND_BLOCK, BLOCK }
    private var active = false
    private var blocked = false

    fun decide(action: Int, obscured: Boolean): Decision {
        if (action == MotionEvent.ACTION_DOWN) {
            active = false
            blocked = false
        }
        if (blocked) return Decision.BLOCK
        if (obscured) {
            blocked = true
            val cancel = active
            active = false
            return if (cancel) Decision.CANCEL_AND_BLOCK else Decision.BLOCK
        }
        when (action) {
            MotionEvent.ACTION_DOWN -> active = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> active = false
        }
        return Decision.FORWARD
    }
}

/** Install on one dialog window and return an identity-safe restoration callback. */
internal fun installConfirmationTouchGuard(window: Window): () -> Unit {
    val previous = window.callback
    val gesture = ConfirmationGestureGuard()
    val guarded = object : Window.Callback by previous {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            val obscured = event.flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or
                MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0
            return when (gesture.decide(event.actionMasked, obscured)) {
                ConfirmationGestureGuard.Decision.FORWARD -> previous.dispatchTouchEvent(event)
                ConfirmationGestureGuard.Decision.BLOCK -> true
                ConfirmationGestureGuard.Decision.CANCEL_AND_BLOCK -> {
                    val cancel = MotionEvent.obtain(event)
                    try {
                        cancel.action = MotionEvent.ACTION_CANCEL
                        previous.dispatchTouchEvent(cancel)
                    } finally {
                        cancel.recycle()
                    }
                    true
                }
            }
        }
    }
    window.callback = guarded
    return { if (window.callback === guarded) window.callback = previous }
}

internal fun guardConfirmationTouches(dialog: AlertDialog) {
    dialog.window?.let { installConfirmationTouchGuard(it) }
}
