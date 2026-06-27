package app.webview.runtime

import android.content.Intent
import android.os.Bundle
import android.content.pm.PackageManager
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import kotlinx.coroutines.flow.collect


import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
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

        customTabsHelper = ChromeCustomTabsHelper()
        webChromeClient = HardenedWebChromeClient(originAllowlist, this, customTabsHelper)
        webViewClient = HardenedWebViewClient(originAllowlist, this)
        webAuthnLoginHandler = WebAuthnLoginHandler()

        enableEdgeToEdge()

        setContent {
            WebViewComposeContent(
                webViewClient = webViewClient!!,
                webChromeClient = webChromeClient,
                originAllowlist = originAllowlist,
                untrustedOriginHandler = untrustedOriginHandler,
                safeBrowsingHelper = safeBrowsingHelper,
                webViewState = webViewState,
                onWebViewReady = { webView ->
                    WebViewHardening.applyHardening(webView)
                    CookiePolicy(webView).applyDefaults()
                    safeBrowsingHelper.enable(webView)
                    webChromeClient.onWebViewAttached(webView)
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

    private fun handlePictureInPictureRectChanged(rect: android.graphics.Rect) {
        isPipMode = rect.width() < rect.height()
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
    val errorState = remember { mutableStateOf<String?>(null) }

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
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    android.webkit.WebView(context).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        webViewClient.setWebView(this)
                        webChromeClient.onWebViewAttached(this)
                        onWebViewReady(this)
                    }
                },
                update = { webView ->
                    webViewClient.setWebView(webView)
                    webChromeClient.onWebViewAttached(webView)
                }
            )
        }

        SnackbarHost(
            hostState = webViewClient.snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp)
        )
    }

    LaunchedEffect(errorState.value) {
        errorState.value?.let { error ->
            webViewClient.snackbarHostState.showSnackbar(error, duration = SnackbarDuration.Long)
            errorState.value = null
        }
    }
}
