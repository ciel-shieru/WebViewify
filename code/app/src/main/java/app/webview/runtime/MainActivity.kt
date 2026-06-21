package app.webview.runtime

import android.content.Intent
import android.os.Bundle
import android.content.pm.PackageManager
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.pulltorefresh.PullRefreshIndicator
import androidx.compose.material3.pulltorefresh.PullRefreshRefreshIndicator
import androidx.compose.material3.pulltorefresh.pullRefresh
import androidx.compose.material3.pulltorefresh.rememberPullRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import app.webview.config.CUSTOM_TABS_ALLOWED_LOGIN_URLS
import app.webview.config.CUSTOM_TABS_ENABLED
import app.webview.config.getFromAppConfigBoolean
import app.webview.WebViewHardening
import app.webview.cookie.CookiePolicy
import app.webview.security.ChromeCustomTabsHelper
import app.webview.security.HardenedWebChromeClient
import app.webview.security.HardenedWebViewClient
import app.webview.security.OriginAllowlist
import app.webview.security.SafeBrowsingHelper
import app.webview.security.UntrustedOriginHandler
import app.webview.security.WebAuthnLoginHandler
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    companion object {
        private const val STATE_WEBVIEW = "state_webview"
    }

    private lateinit var originAllowlist: OriginAllowlist
    private lateinit var safeBrowsingHelper: SafeBrowsingHelper
    private lateinit var webChromeClient: HardenedWebChromeClient
    private lateinit var untrustedOriginHandler: UntrustedOriginHandler
    private val webViewState = Bundle()
    private var isPipEnabled = false
    private var isPipMode = false
    private lateinit var webAuthnLoginHandler: WebAuthnLoginHandler
    private lateinit var customTabsHelper: ChromeCustomTabsHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        originAllowlist = OriginAllowlist.getInstance(this)
        safeBrowsingHelper = SafeBrowsingHelper()
        untrustedOriginHandler = UntrustedOriginHandler(this)
        isPipEnabled = getFromAppConfigBoolean("NATIVE_UI_PIP_ENABLED", false)

        webChromeClient = HardenedWebChromeClient(originAllowlist, this)
        webViewClient = HardenedWebViewClient(originAllowlist, this)
        webAuthnLoginHandler = WebAuthnLoginHandler()
        customTabsHelper = ChromeCustomTabsHelper()

        enableEdgeToEdge()

        setContent {
            WebViewComposeContent(
                webViewClient = webViewClient,
                webChromeClient = webChromeClient,
                originAllowlist = originAllowlist,
                untrustedOriginHandler = untrustedOriginHandler,
                safeBrowsingHelper = safeBrowsingHelper,
                webViewState = webViewState,
                onWebViewReady = { webView ->
                    WebViewHardening.applyHardening(webView)
                    CookiePolicy(webView).applyDefaults()
                    safeBrowsingHelper.enable(webView)
                    webChromeClient.onActivityResumed()
                    handleIntent(intent)
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        webChromeClient.onActivityResumed()
    }

    override fun onPause() {
        webChromeClient.onActivityPaused()
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onBackPressed() {
        if (isPipMode) {
            super.onBackPressed()
        } else {
            val webChromeClient = this.webChromeClient
            if (webChromeClient != null && webChromeClient.handleBackButtonFromVideo()) {
                return
            }
            val webViewClient = this.webViewClient
            if (webViewClient != null) {
                webViewClient.handleBackNavigation()
            } else {
                super.onBackPressed()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::webViewClient.isInitialized) {
            webViewClient.saveState(outState)
        }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
    }

    override fun onLowMemory() {
        super.onLowMemory()
    }

    override fun onDestroy() {
        safeBrowsingHelper.disable(webViewClient?.getWebView())
        webViewClient?.getWebView()?.destroy()
        super.onDestroy()
    }

    override fun onPictureInPictureRequested(): Boolean {
        return isPipEnabled
    }

    override fun onPictureInPictureStateChanged(state: PictureInPictureParams) {
        super.onPictureInPictureStateChanged(state)
        isPipMode = state.bounds != null && state.bounds.width() < state.bounds.height()
        if (!isPipMode) {
            window.insetsController?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private var webViewClient: HardenedWebViewClient? = null
    private var webView: android.webkit.WebView? = null

    private fun handleIntent(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            val uri = intent.data
            val urlString = uri.toString()

            if (webAuthnLoginHandler.isWebAuthnUrl(urlString)) {
                customTabsHelper.launchCustomTab(this, urlString, "Login", android.graphics.Color.parseColor("#1976D2"))
            } else if (originAllowlist.isAllowedForNavigation(urlString)) {
                loadUrl(urlString)
            } else if (originAllowlist.handleExternalScheme(urlString, this)) {
            } else {
                showBlockedUrlMessage(urlString)
            }
        } else {
            val startUrl = resources.getString(app.webview.runtime.R.string.start_url)
            if (startUrl.isNotEmpty()) {
                loadUrl(startUrl)
            }
        }
    }

    private fun loadUrl(url: String) {
        webViewClient?.loadUrl(url)
    }

    private fun showBlockedUrlMessage(url: String) {
        webViewClient?.showSnackbar("Blocked navigation to: $url")
    }
}

@Composable
fun WebViewComposeContent(
    webViewClient: HardenedWebViewClient,
    webChromeClient: HardenedWebChromeClient,
    originAllowlist: OriginAllowlist,
    untrustedOriginHandler: UntrustedOriginHandler,
    safeBrowsingHelper: SafeBrowsingHelper,
    webViewState: Bundle,
    onWebViewReady: (android.webkit.WebView) -> Unit
) {
    var isLoading by mutableStateOf(true)
    var errorState by mutableStateOf<String?>(null)
    var isRefreshing by mutableStateOf(false)
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val pullRefreshState = rememberPullRefreshState(
        refreshing = isRefreshing,
        onRefresh = {
            webViewClient?.reload()
            isRefreshing = false
        }
    )

    LaunchedEffect(webViewClient) {
        webViewClient.setOnLoadingStateChanged { loading, error ->
            isLoading = loading
            if (error != null) {
                errorState = error
            } else {
                errorState = null
            }
        }
        webViewClient.setOnRefreshStateChanged { refreshing ->
            isRefreshing = refreshing
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pullRefresh(pullRefreshState)
            .windowInsetsPadding(WindowInsetsCompat.Type.systemBars())
    ) {
        AndroidView(
            factory = { context ->
                android.webkit.WebView(context).apply {
                    webViewClient.setWebView(this)
                    webChromeClient.onWebViewAttached(this)
                    onWebViewReady(this)
                    webView = this@WebViewComposeContent.webView
                }
            },
            update = { webView ->
                webViewClient.setWebView(webView)
                webChromeClient.onWebViewAttached(webView)
            }
        )

        if (isLoading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                color = MaterialTheme.colorScheme.primary
            )
        }

        errorState?.let { error ->
            LaunchedEffect(error) {
                snackbarHostState.showSnackbar(error, duration = SnackbarDuration.Long)
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pullRefresh(pullRefreshState)
        ) {
            if (isRefreshing) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .align(androidx.compose.foundation.layout.Alignment.Center)
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        coroutineScope.launch {
            snackbarHostState.showSnackbar("Ready")
        }
    }
}
