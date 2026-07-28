package app.webview.runtime

import android.os.Bundle
import android.content.Intent
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import app.webview.WebViewHardening
import app.webview.cookie.CookiePolicy
import app.webview.config.getFromAppConfigBoolean
import app.webview.passkeys.PasskeyManager
import app.webview.push.PushNotificationManager
import app.webview.security.HardenedWebChromeClient
import app.webview.security.HardenedWebViewClient
import app.webview.security.OriginAllowlist
import app.webview.security.SafeBrowsingHelper
import app.webview.security.UserDataManager
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var originAllowlist: OriginAllowlist
    private lateinit var safeBrowsingHelper: SafeBrowsingHelper
    private lateinit var webChromeClient: HardenedWebChromeClient
    private var webViewClient: HardenedWebViewClient? = null
    private val webViewState = Bundle()
    private var isPipMode = false
    private var isPipEnabled = false

    // F-09 per ADR-0016: opt-in manager state. Held as nullable fields so the
    // idempotency guard in wireOptInManagers can re-wire a fresh instance if
    // a renderer-rebuild path ever recreates the WebView.
    private var passkeyManager: PasskeyManager? = null
    private var pushManager: PushNotificationManager? = null
    private var userDataManager: UserDataManager? = null
    private var isClearDataAffordanceEnabled = false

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
                val wv = client.getWebView()
                if (wv != null) {
                    wv.post { wv.goBack() }
                }
            } else {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        originAllowlist = OriginAllowlist.getInstance(this)
        safeBrowsingHelper = SafeBrowsingHelper()
        isPipEnabled = getFromAppConfigBoolean("NATIVE_UI_PIP_ENABLED", false)
        isClearDataAffordanceEnabled = getFromAppConfigBoolean("NATIVE_UI_CLEAR_DATA_AFFORDANCE", false)

        webChromeClient = HardenedWebChromeClient(originAllowlist, this)
        webViewClient = HardenedWebViewClient(originAllowlist, this, safeBrowsingHelper)

        onBackPressedDispatcher.addCallback(this, backCallback)

        enableEdgeToEdge()

        setContent {
            val coroutineScope = rememberCoroutineScope()
            val successMessage = stringResource(R.string.clear_site_data_success)
            var showClearDataDialog by remember { mutableStateOf(false) }
            val userDataMgr = userDataManager
            val webViewRef = webViewClient?.getWebView()
            val snackbarHostState = webViewClient?.snackbarHostState

            WebViewComposeContent(
                webViewClient = webViewClient!!,
                webChromeClient = webChromeClient,
                originAllowlist = originAllowlist,
                safeBrowsingHelper = safeBrowsingHelper,
                webViewState = webViewState,
                clearDataAffordanceEnabled = isClearDataAffordanceEnabled,
                onClearSiteDataRequested = { showClearDataDialog = true },
                onWebViewReady = { webView ->
                    WebViewHardening.applyHardening(webView)
                    WebViewHardening.applyDebugSettings(webView, BuildConfig.DEBUG)
                    CookiePolicy(webView).applyDefaults()
                    safeBrowsingHelper.enable(webView)
                    webChromeClient.onWebViewAttached(webView)
                    wireOptInManagers(webView)
                    handleIntent(intent)
                }
            )

            if (showClearDataDialog && userDataMgr != null && webViewRef != null) {
                AlertDialog(
                    onDismissRequest = { showClearDataDialog = false },
                    title = { Text(stringResource(R.string.clear_site_data_confirm_title)) },
                    text = { Text(stringResource(R.string.clear_site_data_confirm_message)) },
                    confirmButton = {
                        TextButton(onClick = {
                            showClearDataDialog = false
                            try {
                                userDataMgr.clearAllWebViewData(webViewRef)
                                if (snackbarHostState != null) {
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(
                                            message = successMessage,
                                            duration = SnackbarDuration.Long
                                        )
                                    }
                                }
                            } catch (e: Exception) {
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
     * F-09 per ADR-0016: wire the three opt-in managers up after the WebView
     * has been hardened. The construction is guarded by nullable-field
     * null-checks so a renderer-rebuild path (per ADR-0010's F-05 fix) can
     * call this helper again with a fresh WebView and get a fresh wiring
     * without leaking the old manager instances.
     */
    private fun wireOptInManagers(webView: android.webkit.WebView) {
        if (passkeyManager != null && pushManager != null && (!isClearDataAffordanceEnabled || userDataManager != null)) {
            return
        }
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
        webChromeClient.onActivityResumed()
    }

    override fun onPause() {
        webChromeClient.onActivityPaused()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webViewClient?.saveState(outState)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
    }

    override fun onLowMemory() {
        super.onLowMemory()
    }

    override fun onDestroy() {
        webViewClient?.getWebView()?.let { safeBrowsingHelper.disable(it) }
        webViewClient?.getWebView()?.destroy()
        super.onDestroy()
    }

    override fun onPictureInPictureRequested(): Boolean {
        return isPipEnabled
    }

    @android.annotation.SuppressLint("NewApi", "WrongConstant")
    private fun handlePictureInPictureRectChanged(rect: android.graphics.Rect) {
        isPipMode = rect.width() < rect.height()
        if (!isPipMode) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                window.insetsController?.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    private fun handleIntent(intent: Intent) {
        val startUrl = resources.getString(R.string.start_url)
        if (startUrl.isNotEmpty()) {
            loadUrl(startUrl)
        }
    }

    private fun loadUrl(url: String) {
        webViewClient?.loadUrl(url)
    }
}

@Composable
fun WebViewComposeContent(
    webViewClient: HardenedWebViewClient,
    webChromeClient: HardenedWebChromeClient,
    originAllowlist: OriginAllowlist,
    safeBrowsingHelper: SafeBrowsingHelper,
    webViewState: Bundle,
    clearDataAffordanceEnabled: Boolean,
    onClearSiteDataRequested: () -> Unit,
    onWebViewReady: (android.webkit.WebView) -> Unit
) {
    val errorState = remember { mutableStateOf<String?>(null) }
    var overflowMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        webViewClient.setOnLoadingStateChanged { loading, error ->
            if (error != null) {
                errorState.value = error
            } else {
                errorState.value = null
            }
        }
        launch {
            webViewClient.snackbarMessages.collect { message ->
                webViewClient.snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Long)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.ime)
        ) {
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
                }
            )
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
