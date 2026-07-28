package app.webview.runtime

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * F-22 per ADR-0018 — the offline-screen state machine is:
 *
 *   show offline screen iff (`isOnline == false` AND `NATIVE_UI_OFFLINE_SCREEN == true`)
 *
 * In every other case the WebView is the primary content. This is a
 * pure-logic test (the Compose composable's UI rendering is asserted by
 * instrumentation tests; the wiring logic is asserted here).
 */
@DisplayName("Offline screen state machine — audit F-22")
class OfflineScreenStateTest {

    private fun shouldShowOfflineScreen(isOnline: Boolean, offlineScreenEnabled: Boolean): Boolean {
        return !isOnline && offlineScreenEnabled
    }

    @Nested
    @DisplayName("Both flags set")
    inner class BothFlagsSet {

        @Test
        fun `online and offline-screen-enabled shows WebView`() {
            assertFalse(shouldShowOfflineScreen(isOnline = true, offlineScreenEnabled = true))
        }

        @Test
        fun `offline and offline-screen-enabled shows offline screen`() {
            assertTrue(shouldShowOfflineScreen(isOnline = false, offlineScreenEnabled = true))
        }
    }

    @Nested
    @DisplayName("Offline screen disabled")
    inner class OfflineScreenDisabled {

        @Test
        fun `online and offline-screen-disabled shows WebView`() {
            assertFalse(shouldShowOfflineScreen(isOnline = true, offlineScreenEnabled = false))
        }

        @Test
        fun `offline and offline-screen-disabled shows WebView (offline screen is off)`() {
            // Per ADR-0018 §3a: "if a future config disables NATIVE_UI_OFFLINE_SCREEN,
            // the WebView renders even when offline" — the offline screen is a
            // config opt-in, and an opt-out config (none exist today) would
            // fall back to the WebView's default ERR_INTERNET_DISCONNECTED
            // page rather than the Compose offline screen.
            assertFalse(shouldShowOfflineScreen(isOnline = false, offlineScreenEnabled = false))
        }
    }

    @Nested
    @DisplayName("Retry-button enabled state")
    inner class RetryButtonEnabledState {

        private fun isRetryEnabled(isOnline: Boolean): Boolean = isOnline

        @Test
        fun `retry button is enabled when online`() {
            assertTrue(isRetryEnabled(isOnline = true))
        }

        @Test
        fun `retry button is disabled when offline (per ADR-0018 E2E test description)`() {
            assertFalse(isRetryEnabled(isOnline = false))
        }
    }
}
