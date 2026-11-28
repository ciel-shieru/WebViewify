package app.webview.runtime

import android.os.Build
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.os.Bundle
import android.os.StrictMode
import android.os.StrictMode.ThreadPolicy
import android.os.StrictMode.VmPolicy
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import app.webview.WebViewHardening
import app.webview.cookie.CookiePolicy
import app.webview.config.getFromAppConfigBoolean
import app.webview.config.getFromAppConfigBooleanNullable
import app.webview.config.getFromAppConfigInt
import app.webview.passkeys.PasskeyManager
import app.webview.push.PushNotificationManager
import app.webview.security.HardenedWebChromeClient
import app.webview.security.HardenedWebViewClient
import app.webview.security.OriginAllowlist
import app.webview.security.SafeBrowsingHelper
import app.webview.security.ServiceWorkerPolicy
import app.webview.security.RecoveryUrlStore
import app.webview.security.UserDataManager
import app.webview.ui.SampledBarColors
import app.webview.ui.SystemBarColorSampler
import app.webview.ui.SystemBarSolidOverlay
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class RetainedWebViewState : androidx.lifecycle.ViewModel() {
    var state: Bundle? = null
    var urls: List<String> = emptyList()
}

class MainActivity : ComponentActivity() {

    private lateinit var originAllowlist: OriginAllowlist
    private lateinit var safeBrowsingHelper: SafeBrowsingHelper
    private lateinit var webChromeClient: HardenedWebChromeClient
    private var webViewClient: HardenedWebViewClient? = null
    private val webViewGeneration = mutableStateOf(0)
    private val clearState get() = app.webview.security.DataClearingCoordinator.state.value
    private val pageFailed = mutableStateOf(false)
    private var pendingInitialLoad = false
    private var activityVisible = false
    private var rendererRetryPending = false
    private var rendererRetries = 0
    private val rendererStopped = mutableStateOf(false)
    private val destroyedWebViews = java.util.Collections.newSetFromMap(
        java.util.WeakHashMap<android.webkit.WebView, Boolean>()
    )
    private var samplingJob: kotlinx.coroutines.Job? = null

    private fun releaseWebView(view: android.webkit.WebView, rendererGone: Boolean = false) {
        if (!destroyedWebViews.add(view)) return
        if (managerWebView === view) { managerWebView = null; passkeyManager = null; pushManager = null }
        WebViewHardening.cancelPendingDownload(view)
        webChromeClient.onWebViewDetached(view, rendererGone)
        webViewClient?.detachWebView(view)
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    private fun scheduleBarSample(view: android.webkit.WebView) {
        if (samplingJob?.isActive == true) return
        samplingJob = lifecycleScope.launch {
            delay(300L)
            if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) ||
                webViewClient?.getWebView() !== view || !view.isAttachedToWindow) return@launch
            SystemBarColorSampler.sample(this@MainActivity, view).onSuccess { colors ->
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
                    webViewClient?.getWebView() === view && view.isAttachedToWindow) {
                    sampledColorsState.value = colors
                    applySystemBarAppearance(colors)
                }
            }
        }
    }
    private val retainedState by lazy { androidx.lifecycle.ViewModelProvider(this)[RetainedWebViewState::class.java] }
    private var recoverySaveSuppressed = false
    private var recoveryGeneration = 0
    private var isPipMode = false
    private var isPipEnabled = false
    private var pipTransitionPending = false

    // F-22 per ADR-0018: connectivity state. The `NetworkConnectivityMonitor`
    // owns the `ConnectivityManager.NetworkCallback` registration and the
    // initial `isOnline` value. The Compose `MutableState` mirrors the
    // monitor's `isOnline` so the offline-screen composable observes
    // connectivity across recompositions.
    private val isOnline = mutableStateOf(true)
    private var connectivityMonitor: NetworkConnectivityMonitor? = null
    private var isOfflineScreenEnabled = false

    // F-09 per ADR-0016: opt-in manager state. Held as nullable fields so the
    // idempotency guard in wireOptInManagers can re-wire a fresh instance if
    // a renderer-rebuild path ever recreates the WebView.
    private var managerWebView: android.webkit.WebView? = null
    private var passkeyManager: PasskeyManager? = null
    private var pushManager: PushNotificationManager? = null
    private var userDataManager: UserDataManager? = null
    private var isClearDataAffordanceEnabled = false

    // ADR-0021: mild backgrounding
    private val prefs by lazy { getSharedPreferences("webview_state_recovery", Context.MODE_PRIVATE) }
    private var isBackgroundActivity = true
    private var isRestoreLastUrlAfterClose = true
    private var isPullToRefreshEnabled = false
    private var savedUrlForRecovery: String? = null

    // ADR-0025: per-orientation default zoom and immersive fullscreen
    private var defaultZoomVertical: Int? = null
    private var defaultZoomHorizontal: Int? = null
    private var defaultFullscreenVertical: Boolean? = null
    private var defaultFullscreenHorizontal: Boolean? = null
    private var savedScrollYForRecovery: Int = 0
    private var isProcessDeathRecovery = false

    // ADR-0022: system bar gradient state — sampled colors rendered by
    // SystemBarSolidOverlay. MutableState so Compose observes recomposition.
    private val sampledColorsState = mutableStateOf<SampledBarColors?>(null)
    private var isSystemBarGradientEnabled = false

    // F-17 per ADR-0017: the ActivityResultLauncher for POST_NOTIFICATIONS is
    // registered here and handed to PushNotificationManager at construction
    // time. The result is routed back to the manager's onRequestPermissionsResult
    // for the currently-pending origin.
    private var pendingPushOrigin: String? = null
    private val pushPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val origin = pendingPushOrigin
        pendingPushOrigin = null
        if (origin != null) {
            pushManager?.onRequestPermissionsResult(origin, granted)
        }
    }

    private val webPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result -> webChromeClient.onAndroidPermissionsResult(result) }

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (isPipMode) {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                return
            }
            if (webChromeClient.handleBackButtonFromVideo()) {
                return
            }
            val client = webViewClient
            if (client != null && client.handleBackNavigation()) {

            } else {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // F-29 per ADR-0020: StrictMode for debug builds. Catches main-thread
        // I/O, leaked closable objects, and network calls on the main thread.
        // penaltyLog is non-disruptive (logcat only, no crash).
        // penaltyDropbox and detectLeakedCursors require API 28+ or specific
        // stubs not available at compileSdk 37; omitted until those stubs land.
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .penaltyLog()
                .build())
            StrictMode.setVmPolicy(VmPolicy.Builder()
                .detectLeakedClosableObjects()
                .penaltyLog()
                .build())
        }

        super.onCreate(savedInstanceState)

        originAllowlist = OriginAllowlist.getInstance(this)
        ServiceWorkerPolicy.install(originAllowlist.getSubresourceOrigins())
        safeBrowsingHelper = SafeBrowsingHelper()
        isPipEnabled = getFromAppConfigBoolean("NATIVE_UI_PIP_ENABLED", false)
        isClearDataAffordanceEnabled = getFromAppConfigBoolean("NATIVE_UI_CLEAR_DATA_AFFORDANCE", false)
        isOfflineScreenEnabled = getFromAppConfigBoolean("NATIVE_UI_OFFLINE_SCREEN", true)
        isSystemBarGradientEnabled = getFromAppConfigBoolean("NATIVE_UI_SYSTEM_BAR_GRADIENT", false)
        isBackgroundActivity = getFromAppConfigBoolean("NATIVE_UI_BACKGROUND_ACTIVITY", true)
        isRestoreLastUrlAfterClose = getFromAppConfigBoolean("NATIVE_UI_RESTORE_LAST_URL_AFTER_CLOSE", true)
        isPullToRefreshEnabled = getFromAppConfigBoolean("NATIVE_UI_PULL_TO_REFRESH", true)

        // ADR-0025: per-orientation default zoom and immersive fullscreen
        defaultZoomVertical = getFromAppConfigInt("NATIVE_UI_DEFAULT_ZOOM_VERTICAL")
        defaultZoomHorizontal = getFromAppConfigInt("NATIVE_UI_DEFAULT_ZOOM_HORIZONTAL")
        defaultFullscreenVertical = getFromAppConfigBooleanNullable("NATIVE_UI_DEFAULT_FULLSCREEN_VERTICAL")
        defaultFullscreenHorizontal = getFromAppConfigBooleanNullable("NATIVE_UI_DEFAULT_FULLSCREEN_HORIZONTAL")

        prefs.edit().remove("saved_url").remove("saved_scroll_y").apply()
        val recoveryStore = RecoveryUrlStore(this)
        if (isRestoreLastUrlAfterClose) {
            val record = recoveryStore.read()
            if (record != null && originAllowlist.isAllowedForNavigation(record.url)) {
                savedUrlForRecovery = record.url
                savedScrollYForRecovery = record.scrollY
                isProcessDeathRecovery = true
            } else if (record != null) recoveryStore.clear()
        } else recoveryStore.clear()

        webChromeClient = HardenedWebChromeClient(originAllowlist, this)
        webChromeClient.requestAndroidPermissions = { webPermissionLauncher.launch(it) }
        webViewClient = HardenedWebViewClient(originAllowlist, this, safeBrowsingHelper)
        webViewClient?.onNavigationStarted = {
            recoverySaveSuppressed = false
            pageFailed.value = false
            webChromeClient.onNavigationStarted()
        }
        webViewClient?.setOnNetworkErrorCallback { pageFailed.value = true }
        webViewClient?.onRendererGone = { view ->
            if (webViewClient?.getWebView() === view) {
                val scroll = savedScrollYForRecovery
                val url = (webViewClient?.pageLoadExpectedUrl ?: webViewClient?.getLastObservedUrl()
                    ?: savedUrlForRecovery)?.takeIf(originAllowlist::isAllowedForNavigation)
                releaseWebView(view, rendererGone = true)
                if (url != null) {
                    savedUrlForRecovery = url
                    savedScrollYForRecovery = scroll
                    isProcessDeathRecovery = true
                }
                rendererStopped.value = true
                rendererRetryPending = rendererRetries++ < 1
                resumePendingRenderer()
            } else releaseWebView(view, rendererGone = true)
        }

        // ADR-0022 / ADR-0023: wire the color-sampling callback on page load.
        // PixelCopy requires the Activity context for window-level capture.
        // The 300ms delay lets the compositor finish rendering; bound to
        // lifecycleScope so it auto-cancels on Activity destruction.
        // ADR-0024: scroll sampling is also gated under the same flag, firing
        // on every scroll event with a 300ms debounce. The isFirstPageLoaded
        // guard in HardenedWebViewClient suppresses sampling before first load.
        if (isSystemBarGradientEnabled) {
            webViewClient?.onPageLoadCompleteForSampling = { scheduleBarSample(it) }
            webViewClient?.onScrollForSampling = { view, _ -> scheduleBarSample(view) }
        }

        onBackPressedDispatcher.addCallback(this, backCallback)

        // F-22 per ADR-0018, ADR-0028: start the connectivity monitor only
        // when the offline screen is enabled. The generated manifest auto-derives
        // ACCESS_NETWORK_STATE from nativeUi.offlineScreen, so the permission is
        // present whenever isOfflineScreenEnabled is true. This guard ensures we
        // never call ConnectivityManager.registerDefaultNetworkCallback() when
        // the manifest lacks the permission (which would throw SecurityException).
        if (isOfflineScreenEnabled) {
            connectivityMonitor = NetworkConnectivityMonitor(
                connectivityManager = getSystemService(ConnectivityManager::class.java),
                onConnectivityChanged = { online ->
                    isOnline.value = online
                    if (online) {
                        resumePendingRenderer()
                        if (pendingInitialLoad) loadPendingInitialUrl() else if (pageFailed.value) retryPage()
                    }
                },
            ).also { monitor ->
                monitor.start()
                isOnline.value = monitor.isOnline
            }
        }

        enableEdgeToEdge()

        setContent {
            // ADR-0022: compute system bar heights from the view's root insets
            // — reliable because this runs after Compose has laid out the view tree.
            val viewInsets = androidx.core.view.ViewCompat
                .getRootWindowInsets(LocalView.current)
            val statusBarHeight = viewInsets?.getInsets(WindowInsetsCompat.Type.statusBars())
                ?.top?.let { (it / LocalDensity.current.density).dp } ?: 0.dp
            val navBarHeight = viewInsets?.getInsets(WindowInsetsCompat.Type.navigationBars())
                ?.bottom?.let { (it / LocalDensity.current.density).dp } ?: 0.dp

            val coroutineScope = rememberCoroutineScope()
            val successMessage = stringResource(R.string.clear_site_data_success)
            var showClearDataDialog by remember { mutableStateOf(false) }
            var clearTarget by remember { mutableStateOf<android.webkit.WebView?>(null) }
            val userDataMgr = userDataManager
            val snackbarHostState = webViewClient?.snackbarHostState
            val sampledColors = sampledColorsState.value
            val clearResult = app.webview.security.DataClearingCoordinator.lastComplete.value
            LaunchedEffect(clearResult) {
                if (clearResult != null) {
                    snackbarHostState?.showSnackbar(
                        if (clearResult) successMessage else "Some site data may remain on this WebView provider",
                        duration = SnackbarDuration.Long
                    )
                    app.webview.security.DataClearingCoordinator.lastComplete.value = null
                }
            }

            WebViewComposeContent(
                webViewClient = requireNotNull(webViewClient),
                webViewGeneration = webViewGeneration.value,
                clearingData = clearState.active,
                clearEpoch = clearState.epoch,
                rendererStopped = rendererStopped.value,
                rendererRetryPending = rendererRetryPending,
                onRendererRetry = { rendererRetries = 0; rendererRetryPending = true; resumePendingRenderer() },
                onWebViewRelease = { releaseWebView(it) },
                webChromeClient = webChromeClient,
                originAllowlist = originAllowlist,
                safeBrowsingHelper = safeBrowsingHelper,
                clearDataAffordanceEnabled = isClearDataAffordanceEnabled,
                isOnline = isOnline.value,
                pageFailed = pageFailed.value,
                offlineScreenEnabled = isOfflineScreenEnabled,
                systemBarGradientEnabled = isSystemBarGradientEnabled,
                sampledColors = sampledColors,
                statusBarHeight = statusBarHeight,
                navBarHeight = navBarHeight,
                onRetryLoad = { retryPage() },
                onClearSiteDataRequested = {
                    clearTarget = webViewClient?.getWebView()
                    showClearDataDialog = clearTarget != null
                },
                pullToRefreshEnabled = isPullToRefreshEnabled,
                onRefresh = { webViewClient?.reload() },
                onWebViewReady = { webView ->
                    if (activityVisible && isBackgroundActivity) webView.resumeTimers()
                    WebViewHardening.applyHardening(webView)
                    applyDefaultDisplay(webView)
                    WebViewHardening.applyDebugSettings(webView, BuildConfig.DEBUG)
                    CookiePolicy(webView).applyDefaults()
                    webChromeClient.onWebViewAttached(webView)
                    wireOptInManagers(webView)
                    if (getFromAppConfigBoolean("WEBVIEW_SAFE_BROWSING", false)) {
                        safeBrowsingHelper.enable(webView) { ready ->
                            if (isDestroyed || isFinishing || webViewClient?.getWebView() !== webView) return@enable
                            webViewClient?.setNavigationReady(webView, ready)
                            if (ready) { pendingInitialLoad = true; loadPendingInitialUrl() }
                            else webViewClient?.showSnackbar("Safe Browsing initialization failed")
                        }
                    } else {
                        webViewClient?.setNavigationReady(webView, true)
                        pendingInitialLoad = true
                        loadPendingInitialUrl()
                    }
                }
            )

            val target = clearTarget
            if (showClearDataDialog && userDataMgr != null && target != null) {
                AlertDialog(
                    onDismissRequest = { showClearDataDialog = false },
                    title = { Text(stringResource(R.string.clear_site_data_confirm_title)) },
                    text = { Text(stringResource(R.string.clear_site_data_confirm_message)) },
                    confirmButton = {
                        TextButton(onClick = {
                            showClearDataDialog = false
                            clearTarget = null
                            if (webViewClient?.getWebView() !== target || target in destroyedWebViews) return@TextButton
                            val lease = app.webview.security.DataClearingCoordinator.begin() ?: return@TextButton
                            try {
                                recoveryGeneration++
                                target.stopLoading()
                                recoverySaveSuppressed = true
                                savedUrlForRecovery = null
                                isProcessDeathRecovery = false
                                webViewClient?.pageLoadCompleteCallback = null
                                webViewClient?.pageLoadExpectedUrl = null
                                webViewClient?.onRecoveryCancelled = null
                                RecoveryUrlStore(this@MainActivity).clear()
                                prefs.edit().remove("saved_scroll_y").remove("saved_url").apply()
                                retainedState.state = null
                                retainedState.urls = emptyList()
                                target.clearCache(true)
                                target.clearHistory()
                                target.clearFormData()
                                target.clearSslPreferences()
                                releaseWebView(target)
                                app.webview.security.DataClearingCoordinator.delete(applicationContext, lease)
                            } catch (e: Exception) {
                                app.webview.security.DataClearingCoordinator.finish(lease, false)
                                webViewGeneration.value++
                                if (snackbarHostState != null) {
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(
                                            message = e.message ?: "Failed to clear site data",
                                            duration = SnackbarDuration.Long
                                        )
                                    }
                                }
                            }
                        }) {
                            Text(stringResource(R.string.clear_site_data_confirm_action))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showClearDataDialog = false }) {
                            Text(stringResource(R.string.clear_site_data_confirm_cancel))
                        }
                    }
                )
            }
        }
    }

    /**
     * ADR-0022: apply the dynamic system bar appearance using WindowInsetsControllerCompat.
     * Icon appearance is determined by the luminance of the sampled colors. Contrast
     * enforcement is disabled so the gradient overlay draws without platform scrim
     * interference on API 29+.
     */
    @Suppress("DEPRECATION")
    private fun applySystemBarAppearance(colors: SampledBarColors) {
        val controller = androidx.core.view.WindowInsetsControllerCompat(
            window, window.decorView
        )
        controller.isAppearanceLightStatusBars = colors.topIsLight
        controller.isAppearanceLightNavigationBars = colors.bottomIsLight
        // Disable contrast enforcement so the gradient draws without scrim interference.
        // This is only effective on API 29+. Uses reflection for API 34+ methods.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { ic ->
                try {
                    ic.javaClass.getMethod("setStatusBarContrastEnforced", Boolean::class.javaPrimitiveType)
                        .invoke(ic, false)
                    ic.javaClass.getMethod("setNavigationBarContrastEnforced", Boolean::class.javaPrimitiveType)
                        .invoke(ic, false)
                } catch (_: Exception) {
                    // Ignore if methods are unavailable
                }
            }
        }
    }

    /**
     * ADR-0025: apply per-orientation default zoom and immersive fullscreen.
     * Determines current orientation, applies `setInitialScale()` for zoom and
     * `WindowInsetsControllerCompat.hide()` for fullscreen based on config.
     *
     * Per-config zoom values (1–100) are passed as a percentage to `setInitialScale()`.
     * A value of 0 means "use WebView default" and is used when no zoom config is set.
     */
    @android.annotation.SuppressLint("WrongConstant")
    private fun applyDefaultDisplay(webView: android.webkit.WebView?) {
        val orientation = resources.configuration.orientation
        val isPortrait = orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT

        val zoomPercent = if (isPortrait) defaultZoomVertical else defaultZoomHorizontal
        applyInitialScale(webView?.settings, zoomPercent ?: 0)

        val fullscreen = if (isPortrait) defaultFullscreenVertical else defaultFullscreenHorizontal
        if (fullscreen == true) {
            androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
                .hide(WindowInsetsCompat.Type.systemBars())
        } else if (fullscreen == false) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                window.insetsController?.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    /**
     * Call [android.webkit.WebSettings.setInitialScale] via reflection, since the
     * compileSdk 37 stub does not declare it (despite being documented at API level 1).
     * Falls back to [android.webkit.WebSettings.setDefaultZoom] only when reflection fails.
     */
    @Suppress("DEPRECATION")
    private fun applyInitialScale(settings: android.webkit.WebSettings?, percent: Int) {
        val s = settings ?: return
        try {
            val method = android.webkit.WebSettings::class.java
                .getMethod("setInitialScale", Int::class.javaPrimitiveType!!)
            method.invoke(s, percent)
        } catch (_: Exception) {
            s.setDefaultZoom(
                when (percent) {
                    in 1..66 -> android.webkit.WebSettings.ZoomDensity.FAR
                    else -> android.webkit.WebSettings.ZoomDensity.MEDIUM
                }
            )
        }
    }

    /**
     * F-09 per ADR-0016: wire the three opt-in managers up after the WebView
     * has been hardened. The construction is guarded by nullable-field
     * null-checks so a renderer-rebuild path (per ADR-0010's F-05 fix) can
     * call this helper again with a fresh WebView and get a fresh wiring
     * without leaking the old manager instances.
     */
    private fun wireOptInManagers(webView: android.webkit.WebView) {
        if (managerWebView === webView) return
        managerWebView = webView
        val state = OptInManagerWireUp.wireUp(
            context = this,
            webView = webView,
            pushPermissionLauncher = pushPermissionLauncher,
        )
        passkeyManager = state.passkeyManager
        if (state.pushManager != null) pushManager = state.pushManager
        if (state.userDataManager != null) userDataManager = state.userDataManager

        // F-03 (already fixed per ADR-0011): the passkey manager's
        // initialize() returns Result.success(Unit) early when the
        // PASSKEYS_ENABLED config flag is false, so this never enables
        // WebView WebAuthn for an opt-out app.
        lifecycleScope.launch { passkeyManager?.initialize() }
        lifecycleScope.launch { pushManager?.initialize() }
    }

    override fun onResume() {
        super.onResume()
        pipTransitionPending = false
        webChromeClient.onActivityResumed()
        webViewClient?.getWebView()?.onResume()
        // Re-propagate connectivity state on resume: a background
        // foreground→background→foreground transition can lose the
        // callback registration on some devices, so re-sync the
        // Compose state with the monitor's current value.
        val monitor = connectivityMonitor
        if (monitor != null) {
            isOnline.value = monitor.isOnline
        }
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        webChromeClient.onTopResumedChanged(isTopResumedActivity)
    }

    override fun onPause() {
        webChromeClient.onActivityPaused()
        if (!isInPictureInPictureMode && !pipTransitionPending) webChromeClient.onHideCustomView()
        webViewClient?.getWebView()?.let {
            WebViewHardening.cancelPendingDownload(it)
            if (!isInPictureInPictureMode && !pipTransitionPending) it.onPause()
        }
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        activityVisible = true
        resumePendingRenderer()
        loadPendingInitialUrl()
        if (isBackgroundActivity) {
            webViewClient?.getWebView()?.resumeTimers()
        }
    }

    override fun onUserLeaveHint() {
        pipTransitionPending = isPipEnabled
        saveStateToPrefs()
        super.onUserLeaveHint()
    }

    override fun onStop() {
        activityVisible = false
        if (!isInPictureInPictureMode) {
            if (pipTransitionPending) webViewClient?.getWebView()?.onPause()
            webChromeClient.onHideCustomView()
        }
        pipTransitionPending = false
        webChromeClient.onNavigationStarted()
        super.onStop()
        saveStateToPrefs()
        if (isChangingConfigurations) retainValidatedHistory()
        if (isBackgroundActivity) {
            webViewClient?.getWebView()?.pauseTimers()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
    }

    override fun onLowMemory() {
        super.onLowMemory()
    }

    override fun onDestroy() {
        connectivityMonitor?.stop()
        connectivityMonitor = null
        webViewClient?.getWebView()?.let { releaseWebView(it) }
        super.onDestroy()
    }

    @android.annotation.SuppressLint("WrongConstant")
    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isPipMode = isInPictureInPictureMode
        if (!isInPictureInPictureMode) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                window.insetsController?.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // ADR-0025: re-apply per-orientation display settings on orientation change.
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        webViewClient?.getWebView()?.let { applyDefaultDisplay(it) }
    }

    private fun resumePendingRenderer() {
        if (!rendererRetryPending || !activityVisible || !isOnline.value || clearState.active) return
        rendererRetryPending = false
        rendererStopped.value = false
        webViewGeneration.value++
    }

    private fun loadPendingInitialUrl() {
        val client = webViewClient ?: return
        val view = client.getWebView() ?: return
        if (!pendingInitialLoad || !activityVisible || !isOnline.value || !client.navigationReady) return
        pendingInitialLoad = false
        loadInitialUrl(view)
    }

    private fun retryPage() {
        if (!isOnline.value) return
        pageFailed.value = false
        if (pendingInitialLoad) { loadPendingInitialUrl(); return }
        val destination = webViewClient?.getLastObservedUrl()?.takeIf(originAllowlist::isAllowedForNavigation)
        if (destination != null) loadUrl(destination) else loadStartUrl()
    }

    private fun loadStartUrl() {
        val startUrl = resources.getString(R.string.start_url)
        if (startUrl.isNotEmpty() && isOnline.value) {
            loadUrl(startUrl)
        }
    }

    private fun loadUrl(url: String) {
        webViewClient?.loadUrl(url)
    }

    private fun retainValidatedHistory() {
        val view = webViewClient?.getWebView() ?: return
        val bundle = Bundle()
        val history = view.saveState(bundle) ?: return
        if (history.size !in 1..100) return
        val urls = (0 until history.size).flatMap { index ->
            val item = history.getItemAtIndex(index)
            listOfNotNull(item?.url, item?.originalUrl)
        }
        if (urls.size != history.size * 2 || urls.any { !originAllowlist.isAllowedForNavigation(it) }) return
        val parcel = android.os.Parcel.obtain()
        val size = try { parcel.writeBundle(bundle); parcel.dataSize() } finally { parcel.recycle() }
        if (size > 1_000_000) return
        retainedState.urls = urls
        retainedState.state = bundle
    }

    // Restore only a bounded, validated in-memory projection after provider readiness.
    private fun loadInitialUrl(webView: android.webkit.WebView) {
        val state = retainedState.state
        val urls = retainedState.urls
        retainedState.state = null
        retainedState.urls = emptyList()
        if (state != null && urls.isNotEmpty() && urls.size <= 200 &&
            urls.all(originAllowlist::isAllowedForNavigation) && webView.restoreState(state) != null) return
        if (isProcessDeathRecovery && !savedUrlForRecovery.isNullOrEmpty()) {
            val url = savedUrlForRecovery ?: return
            val generation = recoveryGeneration
            fun consumeRecovery() {
                savedUrlForRecovery = null
                savedScrollYForRecovery = 0
                isProcessDeathRecovery = false
                RecoveryUrlStore(this).clear()
            }
            webViewClient?.pageLoadExpectedUrl = url
            webViewClient?.onRecoveryCancelled = { if (generation == recoveryGeneration) consumeRecovery() }
            webViewClient?.pageLoadCompleteCallback = {
                if (generation == recoveryGeneration && webViewClient?.getWebView() === webView &&
                    webViewClient?.getCurrentUrl() == url) {
                    val scrollY = savedScrollYForRecovery
                    consumeRecovery()
                    if (scrollY > 0) webView.scrollTo(0, scrollY)
                }
            }
            if (isOnline.value) {
                loadUrl(url)
            }
        } else {
            loadStartUrl()
        }
    }

    // ADR-0021: persist last URL + scroll Y so process-death recovery works.
    private fun saveStateToPrefs() {
        if (!isRestoreLastUrlAfterClose) {
            RecoveryUrlStore(this).clear()
            prefs.edit().remove("saved_url").remove("saved_scroll_y").apply()
            return
        }
        if (recoverySaveSuppressed) return
        val url = webViewClient?.getCurrentUrl() ?: return
        val scrollY = webViewClient?.getWebView()?.scrollY ?: 0
        if (!originAllowlist.isAllowedForNavigation(url)) return
        RecoveryUrlStore(this).save(url, scrollY)
    }
}

@Composable
fun WebViewComposeContent(
    webViewClient: HardenedWebViewClient,
    webViewGeneration: Int,
    clearingData: Boolean,
    clearEpoch: Long,
    rendererStopped: Boolean,
    rendererRetryPending: Boolean,
    onRendererRetry: () -> Unit,
    onWebViewRelease: (android.webkit.WebView) -> Unit,
    webChromeClient: HardenedWebChromeClient,
    originAllowlist: OriginAllowlist,
    safeBrowsingHelper: SafeBrowsingHelper,
    clearDataAffordanceEnabled: Boolean,
    isOnline: Boolean,
    pageFailed: Boolean,
    offlineScreenEnabled: Boolean,
    systemBarGradientEnabled: Boolean,
    sampledColors: SampledBarColors?,
    statusBarHeight: Dp,
    navBarHeight: Dp,
    onRetryLoad: () -> Unit,
    onClearSiteDataRequested: () -> Unit,
    pullToRefreshEnabled: Boolean,
    onRefresh: () -> Unit,
    onWebViewReady: (android.webkit.WebView) -> Unit
) {
    val errorState = remember { mutableStateOf<String?>(null) }
    var overflowMenuOpen by remember { mutableStateOf(false) }
    var isRefreshing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        webViewClient.setOnLoadingStateChanged { loading, error ->
            if (error != null) {
                errorState.value = error
            } else {
                errorState.value = null
            }
            if (!loading) {
                isRefreshing = false
            }
        }
        launch {
            webViewClient.snackbarMessages.collect { message ->
                webViewClient.snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Long)
            }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        val refreshState = rememberPullToRefreshState()

        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .windowInsetsPadding(WindowInsets.ime)
                .pullToRefresh(
                    isRefreshing = pullToRefreshEnabled && isRefreshing,
                    state = refreshState,
                    onRefresh = {
                        isRefreshing = true
                        onRefresh()
                    }
                )
        ) {
            if (!clearingData && !rendererStopped) androidx.compose.runtime.key(webViewGeneration, clearEpoch) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        android.webkit.WebView(context).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            this.webViewClient = webViewClient
                            this.webChromeClient = webChromeClient
                            webViewClient.setWebView(this)
                            webChromeClient.onWebViewAttached(this)
                            onWebViewReady(this)
                        }
                    },
                    update = { webView ->
                        webView.webViewClient = webViewClient
                        webView.webChromeClient = webChromeClient
                        webViewClient.setWebView(webView)
                        webChromeClient.onWebViewAttached(webView)
                    },
                    onRelease = onWebViewRelease
                )
            }
            if (rendererStopped && !rendererRetryPending) {
                TextButton(onClick = onRendererRetry) { Text("Retry page") }
            }
            if (offlineScreenEnabled && (!isOnline || pageFailed)) {
                OfflineScreen(onRetry = onRetryLoad, isRetryEnabled = isOnline)
            }
        }

        // ADR-0022: system bar gradient overlay when enabled and colors are sampled.
        if (systemBarGradientEnabled) {
            sampledColors?.let { colors ->
                Box(
                    modifier = Modifier.matchParentSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    SystemBarSolidOverlay(
                        topColor = colors.topColor,
                        bottomColor = colors.bottomColor,
                        statusBarHeight = statusBarHeight,
                        navigationBarHeight = navBarHeight,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        if (clearDataAffordanceEnabled) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(40.dp)
            ) {
                IconButton(onClick = { overflowMenuOpen = true }) {
                    Text(
                        text = "\u22EE",
                        style = MaterialTheme.typography.titleLarge
                    )
                }
                DropdownMenu(
                    expanded = overflowMenuOpen,
                    onDismissRequest = { overflowMenuOpen = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.clear_site_data)) },
                        onClick = {
                            overflowMenuOpen = false
                            onClearSiteDataRequested()
                        }
                    )
                }
            }
        }

        MaterialTheme {
            SnackbarHost(
                hostState = webViewClient.snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .windowInsetsPadding(WindowInsets.ime)
            )
        }
    }

    LaunchedEffect(errorState.value) {
        errorState.value?.let { error ->
            webViewClient.snackbarHostState.showSnackbar(error, duration = SnackbarDuration.Long)
            errorState.value = null
        }
    }
}

/**
 * F-22 per ADR-0018: offline screen shown when the device is offline
 * (`isOnline = false`) and `NATIVE_UI_OFFLINE_SCREEN` is enabled. The
 * retry button is `enabled = isOnline` so it is disabled while still
 * offline (per the audit's E2E test description) — once the
 * `NetworkCallback.onAvailable` fires and `isOnline` flips to true, the
 * button becomes enabled and the offline screen disappears.
 */
@Composable
fun OfflineScreen(
    onRetry: () -> Unit,
    isRetryEnabled: Boolean,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Column(
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.offline_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
            Text(
                text = stringResource(R.string.offline_message),
                style = MaterialTheme.typography.bodyMedium,
            )
            androidx.compose.foundation.layout.Spacer(Modifier.size(20.dp))
            Button(
                onClick = onRetry,
                enabled = isRetryEnabled,
            ) {
                Text(stringResource(R.string.offline_retry))
            }
        }
    }
}
