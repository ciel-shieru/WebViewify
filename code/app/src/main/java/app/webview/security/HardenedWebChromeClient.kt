package app.webview.security

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.net.toUri
import android.view.View
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import app.webview.config.getFromAppConfigList
import app.webview.config.getFromAppConfigString

open class HardenedWebChromeClient(
    private val originAllowlist: OriginAllowlist,
    private val context: Context,
    @get:VisibleForTesting internal val permissionShorthands: List<String> = getFromAppConfigList("PERMISSIONS") ?: emptyList(),
    private val startUrl: String = getFromAppConfigString("START_URL", "")
) : WebChromeClient() {

    companion object {
        private const val TAG = "HardenedWebChromeClient"

        /** Maps app-config permission shorthand (matching ManifestGenerator.mapPermissions) to PermissionRequest.RESOURCE_* constants. */
        @Suppress("unused")
        private val RESOURCE_BY_PERM: Map<String, String> = mapOf(
            "camera" to PermissionRequest.RESOURCE_VIDEO_CAPTURE,
            "microphone" to PermissionRequest.RESOURCE_AUDIO_CAPTURE
        )

        @VisibleForTesting
        internal fun getResourceByPerm(): Map<String, String> = RESOURCE_BY_PERM
    }

    private val allowedResources: Set<String> = permissionShorthands.mapNotNull { RESOURCE_BY_PERM[it] }.toSet()
    private var isActivityResumed: Boolean = false
    private var customView: View? = null
    private var customViewCallback: CustomViewCallback? = null
    private var videoContainer: FrameLayout? = null
    private var webView: WebView? = null

    fun onWebViewAttached(webView: WebView) {
        if (this.webView !== webView) cancelPending()
        this.webView = webView
    }

    fun onWebViewDetached(view: WebView? = webView) {
        if (view == null || view !== webView) return
        cancelPending()
        webView = null
    }

    // Set by the host activity; the launcher is registered before it starts.
    var requestAndroidPermissions: ((Array<String>) -> Unit)? = null
    private data class Pending(
        val origin: String,
        val key: Any,
        val view: WebView,
        val permissions: Array<String>,
        val finish: (Boolean) -> Unit
    )
    private val geolocationKey = Any()
    private var pending: Pending? = null
    private var dialog: android.app.AlertDialog? = null
    private var inFlight: Pending? = null
    private var launchedPermissions: Set<String> = emptySet()
    private var completedSystemResult: Pair<Pending, Boolean>? = null
    private var isTopResumed = android.os.Build.VERSION.SDK_INT < 29
    private var timeoutHandler: android.os.Handler? = null
    private var timeoutTask: Runnable? = null
    @VisibleForTesting internal var consentPresenter: ((String, (Boolean) -> Unit) -> Unit)? = null

    fun onActivityResumed() {
        isActivityResumed = true
        completeSystemRequest()
    }

    fun onActivityPaused() {
        isActivityResumed = false
        if (inFlight !== pending) cancelPending()
    }

    fun onTopResumedChanged(top: Boolean) {
        isTopResumed = top
        if (top) completeSystemRequest() else if (inFlight !== pending) cancelPending()
    }

    fun onNavigationStarted() = cancelPending()

    private fun cancelPending(notify: Boolean = true) {
        dialog?.dismiss()
        dialog = null
        val old = pending
        pending = null
        timeoutTask?.let { timeoutHandler?.removeCallbacks(it) }
        timeoutTask = null
        completedSystemResult = null
        if (notify) old?.finish?.invoke(false)
    }

    private fun sameOrigin(a: String, b: String): Boolean {
        fun origin(value: String): Triple<String, String, Int>? { return try {
            val uri = java.net.URI(value)
            val host = uri.host ?: return null
            if (!uri.scheme.equals("https", true) || uri.rawUserInfo != null || uri.port !in -1..65535 || uri.port == 0) return null
            Triple("https", host.lowercase(java.util.Locale.ROOT), if (uri.port == -1) 443 else uri.port)
        } catch (_: Exception) { null } }
        return origin(a)?.let { it == origin(b) } == true
    }

    private fun eligible(p: Pending): Boolean = isActivityResumed && isTopResumed && sameOrigin(p.origin, startUrl) && webView === p.view && p.view.isShown &&
        p.view.url?.let { sameOrigin(p.origin, it) } == true &&
        originAllowlist.isAllowedOrigin(p.origin)

    private fun beginConsent(origin: String, key: Any, permissions: Array<String>, label: String, finish: (Boolean) -> Unit) {
        val view = webView
        val activity = context as? android.app.Activity
        if (pending != null || inFlight != null || view == null || activity == null) { finish(false); return }
        val p = Pending(origin, key, view, permissions, finish)
        if (!eligible(p)) { finish(false); return }
        pending = p
        try {
            val presenter = consentPresenter
            if (presenter != null) {
                presenter(label) { accepted -> onConsent(p, accepted) }
                return
            }
            val uri = java.net.URI(p.origin)
            val host = uri.host.lowercase(java.util.Locale.ROOT)
            val port = if (uri.port == -1 || uri.port == 443) "" else ":${uri.port}"
            val prompt = android.app.AlertDialog.Builder(activity)
                .setMessage("Allow https://$host$port to use $label?")
                .setNegativeButton(android.R.string.cancel) { _, _ -> onConsent(p, false) }
                .setPositiveButton(android.R.string.ok) { _, _ -> onConsent(p, true) }
                .setOnCancelListener { onConsent(p, false) }
                .create()
            dialog = prompt
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            val timeout = Runnable { if (pending === p) cancelPending() }
            timeoutHandler = handler
            timeoutTask = timeout
            handler.postDelayed(timeout, 60_000)
            prompt.show()
            for (which in listOf(android.app.AlertDialog.BUTTON_POSITIVE, android.app.AlertDialog.BUTTON_NEGATIVE)) {
                prompt.getButton(which).apply {
                    filterTouchesWhenObscured = true
                    setOnTouchListener { _, event ->
                        event.flags and (android.view.MotionEvent.FLAG_WINDOW_IS_OBSCURED or
                            android.view.MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0
                    }
                }
            }
        } catch (_: Exception) { cancelPending() }
    }

    private fun onConsent(p: Pending, accepted: Boolean) {
        if (pending !== p) return
        dialog = null
        if (!accepted || !eligible(p)) { cancelPending(); return }
        val missing = p.permissions.filter { androidx.core.content.ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            timeoutTask?.let { timeoutHandler?.removeCallbacks(it) }
            timeoutTask = null
            pending = null
            p.finish(true)
            return
        }
        val launcher = requestAndroidPermissions
        if (launcher == null) { cancelPending(); return }
        try {
            val requested = if (android.Manifest.permission.ACCESS_FINE_LOCATION in missing &&
                android.Manifest.permission.ACCESS_COARSE_LOCATION in p.permissions) {
                (missing + android.Manifest.permission.ACCESS_COARSE_LOCATION).distinct().toTypedArray()
            } else missing.toTypedArray()
            inFlight = p
            launchedPermissions = requested.toSet()
            launcher(requested)
        } catch (_: Exception) {
            inFlight = null
            launchedPermissions = emptySet()
            cancelPending()
        }
    }

    fun onAndroidPermissionsResult(result: Map<String, Boolean>) {
        val launched = inFlight ?: return
        val approved = launchedPermissions.isNotEmpty() && launchedPermissions.all { result[it] == true }
        inFlight = null
        launchedPermissions = emptySet()
        if (pending !== launched) return
        completedSystemResult = launched to approved
        completeSystemRequest()
    }

    private fun completeSystemRequest() {
        if (!isActivityResumed || !isTopResumed) return
        val (p, approved) = completedSystemResult ?: return
        completedSystemResult = null
        if (pending !== p) return
        val granted = approved && eligible(p) && p.permissions.all {
            androidx.core.content.ContextCompat.checkSelfPermission(context, it) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        timeoutTask?.let { timeoutHandler?.removeCallbacks(it) }
        timeoutTask = null
        pending = null
        p.finish(granted)
    }

    override fun onPermissionRequest(request: PermissionRequest) {
        val resources = request.resources
        if (resources.isEmpty() || resources.any { it !in allowedResources }) { request.deny(); return }
        val permissions = resources.map { resource ->
            when (resource) {
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> android.Manifest.permission.CAMERA
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> android.Manifest.permission.RECORD_AUDIO
                else -> { request.deny(); return }
            }
        }.distinct().toTypedArray()
        val label = when {
            permissions.size > 1 -> "camera and microphone"
            permissions[0] == android.Manifest.permission.CAMERA -> "camera"
            else -> "microphone"
        }
        beginConsent(request.origin.toString(), request, permissions, label) { granted ->
            if (granted) request.grant(resources) else request.deny()
        }
    }

    override fun onPermissionRequestCanceled(request: PermissionRequest) {
        if (pending?.key === request) cancelPending(notify = false)
    }

    override fun onGeolocationPermissionsShowPrompt(origin: String, callback: android.webkit.GeolocationPermissions.Callback) {
        val permissions = mutableListOf<String>()
        if ("coarse_location" in permissionShorthands) permissions.add(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        if ("fine_location" in permissionShorthands) permissions.add(android.Manifest.permission.ACCESS_FINE_LOCATION)
        if (permissions.isEmpty()) { callback.invoke(origin, false, false); return }
        beginConsent(origin, geolocationKey, permissions.toTypedArray(), "location") { granted -> callback.invoke(origin, granted, false) }
    }

    override fun onGeolocationPermissionsHidePrompt() {
        if (pending?.key === geolocationKey) cancelPending(notify = false)
    }

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<android.net.Uri?>>,
        fileChooserParams: android.webkit.WebChromeClient.FileChooserParams
    ): Boolean {
        val origin = webView.url?.toUri()?.host ?: ""

        if (!isTrustedOrigin("https://$origin")) {
            Log.w(TAG, "File chooser denied for untrusted origin")
            filePathCallback.onReceiveValue(null)
            return true
        }

        if (!isActivityResumed) {
            Log.w(TAG, "File chooser denied - activity not resumed")
            filePathCallback.onReceiveValue(null)
            return true
        }

        filePathCallback.onReceiveValue(null)
        return true
    }

    override fun onCreateWindow(
        view: WebView,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: android.os.Message
    ): Boolean {
        Log.w(TAG, "Blocked window creation (isDialog=$isDialog, isUserGesture=$isUserGesture)")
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

    private fun isResourceAllowed(resource: String): Boolean = resource in allowedResources

    private fun showProgressBar() {
    }

    private fun hideProgressBar() {
    }
}
