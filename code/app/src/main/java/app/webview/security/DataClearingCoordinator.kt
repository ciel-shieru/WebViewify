package app.webview.security

import android.content.Context
import androidx.compose.runtime.mutableStateOf

/** Process-wide barrier and generation for views invalidated by data deletion. */
object DataClearingCoordinator {
    data class State(val active: Boolean = false, val epoch: Long = 0)
    val state = mutableStateOf(State())
    val lastComplete = mutableStateOf<Boolean?>(null)

    // All operations and provider callbacks run on the main thread.
    fun begin(): Long? {
        val current = state.value
        if (current.active) return null
        val epoch = Math.addExact(current.epoch, 1L)
        state.value = State(active = true, epoch = epoch)
        lastComplete.value = null
        return epoch
    }

    fun delete(context: Context, lease: Long) {
        try {
            UserDataManager(context.applicationContext).clearAllWebViewData { complete -> finish(lease, complete) }
        } catch (_: Exception) {
            finish(lease, false)
        }
    }

    fun finish(lease: Long, complete: Boolean) {
        val current = state.value
        if (!current.active || current.epoch != lease) return
        lastComplete.value = complete
        state.value = current.copy(active = false)
    }
}
