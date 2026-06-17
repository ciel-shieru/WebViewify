package app.webview.security

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView

class HardenedWebChromeClient(
    private val originAllowlist: OriginAllowlist,
    private val context: Context
) : WebChromeClient() {

    companion object {
        private const val TAG = "HardenedWebChromeClient"
    }

    private var isActivityResumed: Boolean = false

    fun onActivityResumed() {
        isActivityResumed = true
    }

    fun onActivityPaused() {
        isActivityResumed = false
    }

    override fun onPermissionRequest(request: PermissionRequest) {
        val origin = request.origin.toString()
        val resources = request.resources

        if (!isTrustedOrigin(origin)) {
            Log.w(TAG, "Permission denied for untrusted origin: $origin")
            request.deny()
            return
        }

        val allowedResources = resources.filter { resource ->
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

    private fun isTrustedOrigin(origin: String): Boolean {
        return originAllowlist.isAllowedOrigin(origin) && isActivityResumed
    }

    private fun isResourceAllowed(resource: String): Boolean {
        return originAllowlist.getAllowedSchemes().contains(resource.lowercase())
    }

    private fun showProgressBar() {
        // Progress bar implementation would go here
    }

    private fun hideProgressBar() {
        // Progress bar hide implementation would go here
    }
}
