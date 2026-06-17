package app.webview.runtime

import app.webview.runtime.R
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import app.webview.security.HardenedWebChromeClient
import app.webview.security.HardenedWebViewClient
import app.webview.security.OriginAllowlist
import app.webview.security.SafeBrowsingHelper
import com.google.android.material.snackbar.Snackbar

class MainActivity : AppCompatActivity() {

    companion object {
        private const val STATE_WEBVIEW = "state_webview"
    }

    private lateinit var webView: WebView
    private lateinit var originAllowlist: OriginAllowlist
    private lateinit var safeBrowsingHelper: SafeBrowsingHelper
    private lateinit var webChromeClient: HardenedWebChromeClient
    private val webViewState = Bundle()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        originAllowlist = OriginAllowlist.getInstance(this)
        safeBrowsingHelper = SafeBrowsingHelper()

        webView = createWebView()
        setContentView(webView)

        applyHardeningSettings(webView.settings)
        setupWebViewClients()
        safeBrowsingHelper.enable(webView)
        webChromeClient.onActivityResumed()

        handleIntent(intent)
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
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(webViewState)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        if (::webView.isInitialized) {
            webView.restoreState(webViewState)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
    }

    override fun onDestroy() {
        safeBrowsingHelper.disable(webView)
        webView.destroy()
        super.onDestroy()
    }

    private fun createWebView(): WebView {
        return WebView(this).apply {
            id = View.generateViewId()
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
    }

    private fun applyHardeningSettings(settings: WebSettings) {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.allowFileAccessFromFileURLs = false
        settings.allowUniversalAccessFromFileURLs = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.mediaPlaybackRequiresUserGesture = true

        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
    }

    private fun setupWebViewClients() {
        val webViewClient = HardenedWebViewClient(originAllowlist, this)
        webChromeClient = HardenedWebChromeClient(originAllowlist, this)
        webView.webViewClient = webViewClient
        webView.webChromeClient = webChromeClient
    }

    private fun handleIntent(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            val uri = intent.data
            val urlString = uri.toString()

            if (originAllowlist.isAllowedForNavigation(urlString)) {
                loadUrl(urlString)
            } else if (originAllowlist.handleExternalScheme(urlString, this)) {
                // Handled by external app (tel:, mailto:, sms:)
            } else {
                showBlockedUrlMessage(urlString)
            }
        } else if (::webView.isInitialized) {
            val startUrl = resources.getString(R.string.start_url)
            if (startUrl.isNotEmpty()) {
                loadUrl(startUrl)
            }
        }
    }

    private fun loadUrl(url: String) {
        webView.loadUrl(url)
    }

    private fun showBlockedUrlMessage(url: String) {
        Snackbar.make(webView, "Blocked navigation to: $url", Snackbar.LENGTH_LONG).show()
    }
}
