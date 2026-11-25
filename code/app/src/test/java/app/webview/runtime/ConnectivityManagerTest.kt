package app.webview.runtime

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.os.Handler
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * F-22 per ADR-0018 — verify the `NetworkConnectivityMonitor` wires the
 * `ConnectivityManager.NetworkCallback` correctly and propagates the
 * `isOnline` flag in response to network changes.
 *
 * The test is a pure JVM Mockito test: it mocks `ConnectivityManager`,
 * captures the registered `NetworkCallback`, and exercises its
 * `onAvailable` / `onLost` / `onUnavailable` directly. The monitor's
 * `Handler` is replaced with a synchronous executor so the post-back
 * to the main thread runs inline.
 */
@DisplayName("NetworkConnectivityMonitor — audit F-22")
class ConnectivityManagerTest {

    private lateinit var mockConnectivityManager: ConnectivityManager
    private var restoredCount: Int = 0
    private lateinit var monitor: NetworkConnectivityMonitor
    private var capturedCallback: ConnectivityManager.NetworkCallback? = null

    /**
     * Synchronous-handler shim. The production handler posts to the main
     * looper; in the test we want the post to run inline so we can
     * assert the effect synchronously.
     */
    private fun synchronousHandler(): Handler {
        val handler = mock<Handler>()
        whenever(handler.post(any())).thenAnswer { invocation ->
            val runnable = invocation.arguments[0] as Runnable
            runnable.run()
            true
        }
        return handler
    }

    @BeforeEach
    fun setUp() {
        mockConnectivityManager = mock()
        whenever(mockConnectivityManager.activeNetwork).thenReturn(null)
        restoredCount = 0
        monitor = NetworkConnectivityMonitor(
            connectivityManager = mockConnectivityManager,
            mainHandler = synchronousHandler(),
            onConnectivityRestored = { restoredCount++ },
        )
        monitor.start()
        // Capture the registered callback for direct invocation.
        capturedCallback = argumentCaptor<ConnectivityManager.NetworkCallback>().apply {
            verify(mockConnectivityManager).registerDefaultNetworkCallback(capture())
        }.firstValue
    }

    @AfterEach
    fun tearDown() {
        monitor.stop()
    }

    @Nested
    @DisplayName("Registration")
    inner class Registration {

        @Test
        fun `start registers a NetworkCallback via registerDefaultNetworkCallback`() {
            // setup in @BeforeEach already triggered the registration; assert
            // the exact call shape.
            verify(mockConnectivityManager).registerDefaultNetworkCallback(any<ConnectivityManager.NetworkCallback>())
        }

        @Test
        fun `start initialises isOnline from activeNetwork`() {
            // Default mock: activeNetwork returns null, so isOnline should be false.
            assert(!monitor.isOnline) { "isOnline must be false when activeNetwork is null" }
        }

        @Test
        fun `start with activeNetwork sets isOnline true`() {
            whenever(mockConnectivityManager.activeNetwork).thenReturn(mock<Network>())
            val onlineMonitor = NetworkConnectivityMonitor(
                connectivityManager = mockConnectivityManager,
                mainHandler = synchronousHandler(),
            )
            onlineMonitor.start()
            assert(onlineMonitor.isOnline) { "isOnline must be true when activeNetwork is non-null" }
        }
    }

    @Nested
    @DisplayName("State transitions")
    inner class StateTransitions {

        @Test
        fun `onAvailable flips isOnline to true and invokes onConnectivityRestored`() {
            // Force initial offline state.
            monitor.forceOffline()
            val network = mock<Network>()
            capturedCallback!!.onAvailable(network)
            assert(monitor.isOnline) { "isOnline must be true after onAvailable" }
            assert(restoredCount == 1) { "onConnectivityRestored must be invoked exactly once (got $restoredCount)" }
        }

        @Test
        fun `onLost flips isOnline to false when activeNetwork is null`() {
            whenever(mockConnectivityManager.activeNetwork).thenReturn(null)
            val network = mock<Network>()
            capturedCallback!!.onAvailable(network)
            assert(monitor.isOnline)
            capturedCallback!!.onLost(network)
            assert(!monitor.isOnline) { "isOnline must be false after onLost when activeNetwork is null" }
        }

        @Test
        fun `onLost marks the reported network offline even if activeNetwork is stale`() {
            val lost = mock<Network>()
            whenever(mockConnectivityManager.activeNetwork).thenReturn(lost)
            capturedCallback!!.onAvailable(lost)
            capturedCallback!!.onLost(lost)
            assert(!monitor.isOnline)
        }

        @Test
        fun `onLost keeps a replacement active network online`() {
            val lost = mock<Network>()
            val replacement = mock<Network>()
            capturedCallback!!.onAvailable(lost)
            capturedCallback!!.onAvailable(replacement)
            capturedCallback!!.onLost(lost)
            assert(monitor.isOnline)
        }

        @Test
        fun `onUnavailable flips isOnline to false when activeNetwork is null`() {
            whenever(mockConnectivityManager.activeNetwork).thenReturn(null)
            val network = mock<Network>()
            capturedCallback!!.onAvailable(network)
            capturedCallback!!.onLost(network)
            capturedCallback!!.onUnavailable()
            assert(!monitor.isOnline) { "isOnline must be false after onUnavailable when activeNetwork is null" }
        }

        @Test
        fun `onUnavailable does NOT flip isOnline when activeNetwork is still available`() {
            val activeNetwork = mock<Network>()
            whenever(mockConnectivityManager.activeNetwork).thenReturn(activeNetwork)
            capturedCallback!!.onAvailable(activeNetwork)
            assert(monitor.isOnline)
            capturedCallback!!.onUnavailable()
            assert(monitor.isOnline) { "isOnline must stay true when activeNetwork is still available after onUnavailable" }
        }

        @Test
        fun `forceOffline is idempotent and does not invoke onConnectivityRestored`() {
            monitor.forceOffline()
            monitor.forceOffline()
            assert(restoredCount == 0) { "forceOffline must not invoke onConnectivityRestored" }
        }
    }

    @Nested
    @DisplayName("Lifecycle")
    inner class Lifecycle {

        @Test
        fun `stop unregisters the NetworkCallback`() {
            monitor.stop()
            verify(mockConnectivityManager).unregisterNetworkCallback(any<ConnectivityManager.NetworkCallback>())
        }

        @Test
        fun `stop is idempotent`() {
            monitor.stop()
            monitor.stop()
            verify(mockConnectivityManager, org.mockito.Mockito.times(1))
                .unregisterNetworkCallback(any<ConnectivityManager.NetworkCallback>())
        }

        @Test
        fun `null ConnectivityManager is tolerated`() {
            val nullMonitor = NetworkConnectivityMonitor(
                connectivityManager = null,
                mainHandler = synchronousHandler(),
            )
            nullMonitor.start()
            assert(nullMonitor.isOnline) { "isOnline must default to true when no ConnectivityManager" }
            nullMonitor.stop()
        }
    }
}
