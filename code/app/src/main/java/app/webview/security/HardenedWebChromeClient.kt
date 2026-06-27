package app.webview.security

import android.content.Context
import android.net.Uri
import android.util.Log
import android.view.View
import app.webview.config.getFromAppConfigList
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout

class HardenedWebChromeClient(
    private val originAllowlist: OriginAllowlist,
    private val context: Context,
    private val customTabsHelper: ChromeCustomTabsHelper = ChromeCustomTabsHelper()
) : WebChromeClient() {

    companion object {
        private const val TAG = "HardenedWebChromeClient"
    }

    private var isActivityResumed: Boolean = false
    private var customView: View? = null
    private var customViewCallback: CustomViewCallback? = null
    private var videoContainer: FrameLayout? = null
    private var webView: WebView? = null

    fun onWebViewAttached(webView: WebView) {
        this.webView = webView
    }

    fun onActivityResumed() {
        isActivityResumed = true
    }

    fun onActivityPaused() {
        isActivityResumed = false
    }

    override fun onPermissionRequest(request: PermissionRequest) {
        val origin = request.origin.toString()

        if (!isTrustedOrigin(origin)) {
            Log.w(TAG, "Permission denied for untrusted origin: $origin")
            request.deny()
            return
        }

        val allowedResources = request.resources.filter { resource ->
            isResourceAllowed(resource)
        }

        if (allowedResources.isEmpty()) {
            Log.w(TAG, "No allowed resources for origin: $origin")
            request.deny()
        } else {
            request.grant(allowedResources.toTypedArray())
        }
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String,
        callback: android.webkit.GeolocationPermissions.Callback
    ) {
        if (!isTrustedOrigin(origin)) {
            Log.w(TAG, "Geolocation denied for untrusted origin: $origin")
            callback.invoke(origin, false, false)
            return
        }

        if (!isActivityResumed) {
            Log.w(TAG, "Geolocation denied - activity not resumed")
            callback.invoke(origin, false, false)
            return
        }

        callback.invoke(origin, true, false)
    }

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<android.net.Uri?>>,
        fileChooserParams: android.webkit.WebChromeClient.FileChooserParams
    ): Boolean {
        val origin = webView.url?.let { android.net.Uri.parse(it).host } ?: ""

        if (!isTrustedOrigin("https://$origin")) {
            Log.w(TAG, "File chooser denied for untrusted origin: $origin")
            (filePathCallback as ValueCallback<Array<android.net.Uri>? >).onReceiveValue(null)
            return true
        }

        if (!isActivityResumed) {
            Log.w(TAG, "File chooser denied - activity not resumed")
            (filePathCallback as ValueCallback<Array<android.net.Uri>? >).onReceiveValue(null)
            return true
        }

        (filePathCallback as ValueCallback<Array<android.net.Uri>? >).onReceiveValue(null)
        return true
    }

    override fun onCreateWindow(
        view: WebView,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: android.os.Message
    ): Boolean {
        if (isUserGesture) {
            val allowedLoginUrls = getFromAppConfigList("CUSTOM_TABS_ALLOWED_LOGIN_URLS") ?: emptyList()
            for (allowedUrl in allowedLoginUrls) {
                if (view.url?.contains(allowedUrl, ignoreCase = true) == true) {
                    if (customTabsHelper.isCustomTabAvailable(context)) {
                        val toolbarColor = context.resources.getColor(android.R.color.holo_blue_dark)
                        customTabsHelper.launchCustomTab(context, view.url!!, "Login", toolbarColor)
                        Log.d(TAG, "Launched Custom Tab for login URL: ${view.url}")
                        return true
                    }
                }
            }
        }

        if (!isUserGesture) {
            val allowedLoginUrls = getFromAppConfigList("CUSTOM_TABS_ALLOWED_LOGIN_URLS") ?: emptyList()
            for (allowedUrl in allowedLoginUrls) {
                if (view.url?.contains(allowedUrl, ignoreCase = true) == true) {
                    Log.d(TAG, "Allowing login URL to load in WebView: ${view.url}")
                    return false
                }
            }
        }

        Log.w(TAG, "Blocked window creation")
        return true
    }

    override fun onJsAlert(
        view: WebView,
        url: String,
        message: String,
        result: android.webkit.JsResult
    ): Boolean {
        return super.onJsAlert(view, url, message, result)
    }

    override fun onJsConfirm(
        view: WebView,
        url: String,
        message: String,
        result: android.webkit.JsResult
    ): Boolean {
        return super.onJsConfirm(view, url, message, result)
    }

    override fun onJsPrompt(
        view: WebView,
        url: String,
        message: String,
        defaultValue: String,
        result: android.webkit.JsPromptResult
    ): Boolean {
        return super.onJsPrompt(view, url, message, defaultValue, result)
    }

    override fun onProgressChanged(view: WebView, newProgress: Int) {
        super.onProgressChanged(view, newProgress)
        when (newProgress) {
            in 0..10 -> showProgressBar()
            in 11..99 -> showProgressBar()
            100 -> hideProgressBar()
        }
    }

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }

        customView = view
        customViewCallback = callback

        val activity = context as? android.app.Activity ?: return
        val decorView = activity.window.decorView as FrameLayout

        videoContainer = FrameLayout(context)
        videoContainer?.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        videoContainer?.addView(view, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        decorView.addView(videoContainer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        decorView.findViewById<android.webkit.WebView>(android.R.id.content)?.visibility = android.view.View.GONE
    }

    override fun onHideCustomView() {
        val activity = context as? android.app.Activity ?: return
        val decorView = activity.window.decorView as FrameLayout

        customViewCallback?.onCustomViewHidden()
        customViewCallback = null

        videoContainer?.let { container ->
            decorView.removeView(container)
            videoContainer = null
        }
        customView = null

        decorView.findViewById<android.webkit.WebView>(android.R.id.content)?.visibility = android.view.View.VISIBLE
    }

    override fun getVideoLoadingProgressView(): View? {
        return null
    }

    fun handleBackButtonFromVideo(): Boolean {
        if (customView != null) {
            customViewCallback?.onCustomViewHidden()
            customView = null
            customViewCallback = null
            videoContainer = null
            return true
        }
        return false
    }

    private fun isTrustedOrigin(origin: String): Boolean {
        return originAllowlist.isAllowedOrigin(origin) && isActivityResumed
    }

    private fun isResourceAllowed(resource: String): Boolean {
        return originAllowlist.getAllowedSchemes().contains(resource.lowercase())
    }

    private fun showProgressBar() {
    }

    private fun hideProgressBar() {
    }
}
