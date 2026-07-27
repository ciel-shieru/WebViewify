package app.webview.runtime

import android.os.Bundle
import android.content.Intent
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsCompat
import app.webview.WebViewHardening
import app.webview.cookie.CookiePolicy
import app.webview.config.getFromAppConfigBoolean
import app.webview.security.HardenedWebChromeClient
import app.webview.security.HardenedWebViewClient
import app.webview.security.OriginAllowlist
import app.webview.security.SafeBrowsingHelper
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var originAllowlist: OriginAllowlist
    private lateinit var safeBrowsingHelper: SafeBrowsingHelper
    private lateinit var webChromeClient: HardenedWebChromeClient
    private var webViewClient: HardenedWebViewClient? = null
    private val webViewState = Bundle()
    private var isPipMode = false
    private var isPipEnabled = false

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

        webChromeClient = HardenedWebChromeClient(originAllowlist, this)
        webViewClient = HardenedWebViewClient(originAllowlist, this, safeBrowsingHelper)

        onBackPressedDispatcher.addCallback(this, backCallback)

        enableEdgeToEdge()

        setContent {
            WebViewComposeContent(
                webViewClient = webViewClient!!,
                webChromeClient = webChromeClient,
                originAllowlist = originAllowlist,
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
        val startUrl = resources.getString(app.webview.runtime.R.string.start_url)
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
            .consumeWindowInsets(WindowInsets.systemBars)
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
