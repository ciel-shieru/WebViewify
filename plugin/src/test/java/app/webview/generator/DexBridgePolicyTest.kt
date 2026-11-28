package app.webview.generator

import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DexBridgePolicyTest {
    @Test
    fun `rejects bridge invocations across Android and AndroidX owners`() {
        val calls = listOf(
            "Landroid/webkit/WebView;.addJavascriptInterface",
            "Landroid/webkit/WebView;.postWebMessage",
            "Landroid/webkit/WebView;.createWebMessageChannel",
            "Landroid/webkit/WebMessagePort;.postMessage",
            "Landroid/webkit/WebMessagePort;.setWebMessageCallback",
            "Landroidx/webkit/WebViewCompat;.addWebMessageListener",
            "Landroidx/webkit/WebViewCompat;.postWebMessage",
            "Landroidx/webkit/WebViewCompat;.createWebMessageChannel",
            "Landroidx/webkit/WebMessagePortCompat;.postMessage",
            "Landroidx/webkit/WebMessagePortCompat;.setWebMessageCallback",
        )
        calls.forEach { call ->
            assertTrue(DexBridgePolicy.isForbiddenInvocation("001000: 0000 |0004: invoke-virtual/range {v0 .. v1}, $call:()V // method@0001"), call)
        }
    }

    @Test
    fun `ignores declarations strings and unrelated calls`() {
        assertFalse(DexBridgePolicy.isForbiddenInvocation("name          : 'addJavascriptInterface'"))
        assertFalse(DexBridgePolicy.isForbiddenInvocation("000001: 0000 |0000: const-string v0, \"|0004: invoke-static {v0}, Landroid/webkit/WebView;.addJavascriptInterface:()V\""))
        assertFalse(DexBridgePolicy.isForbiddenInvocation("000001: 0000 |0000: invoke-virtual {v0}, Landroid/webkit/WebView;.loadUrl:(Ljava/lang/String;)V"))
        assertFalse(DexBridgePolicy.isForbiddenInvocation("000001: 0000 |0000: invoke-static {v0}, Lexample/Other;.postMessage:()V"))
    }
}
