package app.webview.generator

/** Checks dexdump instruction lines, not method references or string constants. */
internal object DexBridgePolicy {
    private val invoke = Regex("""^[0-9a-fA-F]+:\s+(?:[0-9a-fA-F]{4}\s+)+\|[0-9a-fA-F]+:\s+invoke-[a-zA-Z0-9/-]+\s+\{[^}]*},\s+(L[^;]+;)\.([^:]+):""")
    private val forbidden = mapOf(
        "Landroid/webkit/WebView;" to setOf("addJavascriptInterface", "postWebMessage", "createWebMessageChannel"),
        "Landroid/webkit/WebMessagePort;" to setOf("postMessage", "setWebMessageCallback"),
        "Landroidx/webkit/WebViewCompat;" to setOf("addWebMessageListener", "postWebMessage", "createWebMessageChannel"),
        "Landroidx/webkit/WebMessagePortCompat;" to setOf("postMessage", "setWebMessageCallback"),
    )

    fun isForbiddenInvocation(line: String): Boolean {
        val match = invoke.find(line) ?: return false
        return match.groupValues[2] in (forbidden[match.groupValues[1]] ?: emptySet())
    }
}
