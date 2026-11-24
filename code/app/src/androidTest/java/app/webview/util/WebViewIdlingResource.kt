package app.webview.util

import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.espresso.idling.CountingIdlingResource

object WebViewIdlingResource {

    private const val RESOURCE_NAME = "WebViewWait"
    private val idlingResource = CountingIdlingResource(RESOURCE_NAME)

    fun getIdlingResource() = idlingResource

    fun increment() {
        idlingResource.increment()
    }

    fun decrement() {
        if (idlingResource.isIdleNow) {
            throw IllegalStateException("decrement called without matching increment")
        }
        idlingResource.decrement()
    }
}

fun WebView.waitForPageLoad(timeoutMs: Long = 10_000): Boolean {
    return waitForPageLoadInternal({ url -> !url.isNullOrEmpty() && !url.startsWith("about:") }, timeoutMs)
}

fun WebView.waitForFinish(timeoutMs: Long = 10_000): Boolean {
    return waitForPageLoadInternal({ true }, timeoutMs)
}

private fun WebView.waitForPageLoadInternal(checker: (String?) -> Boolean, timeoutMs: Long): Boolean {
    WebViewIdlingResource.increment()
    var finished = false
    try {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (checker(url)) {
                finished = true
                break
            }
            // Sleep briefly to avoid busy waiting
            Thread.sleep(100)
        }
    } catch (_: InterruptedException) {
    } finally {
        WebViewIdlingResource.decrement()
    }
    return finished
}

fun loadTestOrigins(context: Context) {
    val prefs = context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)
    prefs.edit().apply {
        putStringSet("allowed_origins", setOf(
            "https://example.com",
            "https://login.example.com",
            "https://cdn.example.com"
        ))
        putStringSet("allowed_schemes", setOf("mailto", "tel", "sms", "camera", "microphone"))
        apply()
    }
}

fun clearTestOrigins(context: Context) {
    val prefs = context.getSharedPreferences("webview_config", Context.MODE_PRIVATE)
    prefs.edit().apply {
        clear()
        apply()
    }
}

fun WebView.evalJS(script: String): String? {
    return evalJSBlocking(script, 8_000)
}

fun WebView.evalJSBlocking(script: String, timeoutMs: Long): String? {
    WebViewIdlingResource.increment()
    var result: String? = null
    var done = false
    try {
        evaluateJavascript("javascript:(function(){try{return $script}catch(e){return '__ERROR__'}})()") { value ->
            synchronized(this) {
                result = value
                done = true
            }
        }
        val start = System.currentTimeMillis()
        while (!done && System.currentTimeMillis() - start < timeoutMs) {
            Thread.sleep(50)
        }
    } catch (_: Exception) {
    } finally {
        WebViewIdlingResource.decrement()
    }
    return result?.trim()
}
