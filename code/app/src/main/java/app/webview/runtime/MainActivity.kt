package app.webview.runtime

import android.content.Intent
import android.os.Bundle
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import app.webview.config.getFromAppConfigBoolean
import app.webview.runtime.R
import app.webview.WebViewHardening
import app.webview.cookie.CookiePolicy
import app.webview.security.HardenedWebChromeClient
import app.webview.security.HardenedWebViewClient
import app.webview.security.OriginAllowlist
import app.webview.security.SafeBrowsingHelper
import app.webview.security.UntrustedOriginHandler
import com.google.android.material.snackbar.Snackbar

class MainActivity : AppCompatActivity() {

    companion object {
        private const val STATE_WEBVIEW = "state_webview"
    }

    private lateinit var webView: WebView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var originAllowlist: OriginAllowlist
    private lateinit var safeBrowsingHelper: SafeBrowsingHelper
    private lateinit var webChromeClient: HardenedWebChromeClient
    private lateinit var untrustedOriginHandler: UntrustedOriginHandler
    private val webViewState = Bundle()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        originAllowlist = OriginAllowlist.getInstance(this)
        safeBrowsingHelper = SafeBrowsingHelper()
        untrustedOriginHandler = UntrustedOriginHandler(this)

        webView = findViewById(R.id.webview)
        swipeRefresh = findViewById(R.id.swipe_refresh)

        ViewCompat.setOnApplyWindowInsetsListener(swipeRefresh) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                systemBars.left,
                systemBars.top,
                systemBars.right,
                systemBars.bottom
            )
            val layoutParams = view.layoutParams
            val screenHeight = resources.displayMetrics.heightPixels
            layoutParams.height = screenHeight - systemBars.top - systemBars.bottom
            view.layoutParams = layoutParams
            insets
        }

        WebViewHardening.applyHardening(webView)
        CookiePolicy(webView).applyDefaults()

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

    private fun setupWebViewClients() {
        webChromeClient = HardenedWebChromeClient(originAllowlist, this)
        webView.webChromeClient = webChromeClient

        if (!getFromAppConfigBoolean("NATIVE_UI_PULL_TO_REFRESH", false)) {
            webView.webViewClient = HardenedWebViewClient(originAllowlist, this)
            return
        }

        swipeRefresh.setOnRefreshListener {
            webView.reload()
        }

        webView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (!swipeRefresh.isRefreshing && scrollY == 0) {
                swipeRefresh.isEnabled = true
            }
        }

        webView.webViewClient = object : HardenedWebViewClient(
            this@MainActivity.originAllowlist,
            this@MainActivity
        ) {
            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                swipeRefresh.isRefreshing = false
            }
        }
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
