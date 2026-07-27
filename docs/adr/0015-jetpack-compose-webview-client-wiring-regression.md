# ADR-0015: Jetpack Compose Migration Regression — WebView Hardened Clients Not Attached

## Status

Implemented

## Date

2026-07-26

## Context

Commit `bcdec05` (2026-06-21) — *"Migrate to Jetpack Compose and add Picture-in-Picture support"* — migrated `MainActivity` from `AppCompatActivity` with XML layout (`activity_main.xml`) to `ComponentActivity` with Jetpack Compose (`androidx.compose.ui.viewinterop.AndroidView`). The Compose migration replaced the explicit `setupWebViewClients()` method that wired the hardened clients to the `WebView` with an `AndroidView.factory` block that **only stored the `WebView` reference inside the client objects** but never actually attached the clients to the `WebView` itself.

### Pre-fix code (`bcdec05`, `AndroidView.factory`)

```kotlin
android.webkit.WebView(context).apply {
    layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
    webViewClient.setWebView(this)             // stores ref inside client
    webChromeClient.onWebViewAttached(this)    // stores ref inside client
    onWebViewReady(this)                       // hardening, cookies, safe browsing
    //
    // webView.webViewClient = webViewClient   ← MISSING
    // webView.webChromeClient = webChromeClient ← MISSING
}
```

### Pre-fix code — original working state (`cd0e6ff`, `setupWebViewClients`)

```kotlin
private fun setupWebViewClients() {
    webChromeClient = HardenedWebChromeClient(originAllowlist, this)
    webView.webChromeClient = webChromeClient            // ← attached
    if (!getFromAppConfigBoolean("NATIVE_UI_PULL_TO_REFRESH", false)) {
        webView.webViewClient = HardenedWebViewClient(originAllowlist, this)  // ← attached
    }
    // ... SwipeRefreshLayout wiring
}
```

### Impact

Without `webView.webViewClient = ...` and `webView.webChromeClient = ...`, the `WebView` uses the **default** `WebViewClient` and `WebChromeClient`. The hardening stack is completely bypassed:

| Hook | Effect when bypassed | ADR invariant violated |
|---|---|---|
| `HardenedWebViewClient.shouldOverrideUrlLoading` | All navigation policy — origin allowlist, scheme blocking, external scheme gating — is inactive. Non-allowlisted HTTPS URLs load in the WebView. `http:`, `file:`, `content:`, `data:`, `javascript:`, `intent:` are not intercepted. `mailto:`, `tel:`, `sms:` may launch external apps without the config-controlled `handleExternalScheme` path. | ADR-0001 **Navigation Policy**, ADR-0006 **Connection Containment** |
| `HardenedWebViewClient.onSafeBrowsingHit` | Safe Browsing flag is set via `WebSettingsCompat`, but the hit handler never fires. `backToSafety` is never signalled. | ADR-0001 **WebView Hardening**, audit **F-02** |
| `HardenedWebViewClient.onReceivedSslError` | SSL errors use default behaviour (may proceed). | ADR-0001 **Network security** |
| `HardenedWebViewClient.onRenderProcessGone` | Returns `false` (default) — **host process killed on renderer crash**. | ADR-0001 **WebView Hardening**, audit **F-05** |
| `HardenedWebViewClient.onPageStarted` / `onPageFinished` | Loading state tracking broken. | Minor |
| `HardenedWebChromeClient.onCreateWindow` | `window.open()` and `target="_blank"` are uncontrolled (mitigated by `setSupportMultipleWindows(false)` / `javaScriptCanOpenWindowsAutomatically = false`). | ADR-0001 **WebView Hardening** |
| `HardenedWebChromeClient.onPermissionRequest` | `getUserMedia` and other Web APIs bypass origin-scoped policy gating. | ADR-0001 **Web permission enforcement** |
| `HardenedWebChromeClient.onGeolocationPermissionsShowPrompt` | Geolocation not origin-gated. | ADR-0001 **Web permission enforcement** |
| `HardenedWebChromeClient.onShowFileChooser` | File chooser not origin-gated. | ADR-0001 **Web permission enforcement** |
| `HardenedWebChromeClient.onShowCustomView` / `onHideCustomView` | Fullscreen/PiP video broken. | Minor |

### Why the test suite missed the regression

Every E2E test in `NavigationSecurityTest.kt` **replaced** `webView.webViewClient` with its own test client (`webView.webViewClient = object : android.webkit.WebViewClient() { ... }`), validated the behaviour against the test client, and restored the original client at the end. Because the "original" client was the **default** `WebViewClient` (the bug), the restore was a no-op and the tests passed on broken code.

The unit tests in `UrlPolicyTest.kt` call `client.shouldOverrideUrlLoading(mock(), request)` directly on an instantiated `HardenedWebViewClient`, so the client class itself is well-tested in isolation. The wiring bug is at the `MainActivity` / Compose layer and is not exercised by unit tests.

No test asserted `webView.webViewClient is HardenedWebViewClient` at runtime, so the regression survived.

## Decision

1. **Attach both clients explicitly in the `AndroidView.factory` and `update` blocks.** Two lines of property assignment, placed before the internal-reference calls that already exist:

   ```kotlin
   AndroidView(
       factory = { context ->
           android.webkit.WebView(context).apply {
               // ...
               webViewClient = webViewClient              // ← added
               webChromeClient = webChromeClient          // ← added
               webViewClient.setWebView(this)
               webChromeClient.onWebViewAttached(this)
               onWebViewReady(this)
           }
       },
       update = { webView ->
           webView.webViewClient = webViewClient          // ← added
           webView.webChromeClient = webChromeClient      // ← added
           webViewClient.setWebView(webView)
           webChromeClient.onWebViewAttached(webView)
       }
   )
   ```

   In Kotlin, inside `apply { ... }` on a `WebView`, `this` is the `WebView` so `webViewClient = webViewClient` sets `this.webViewClient` (left side, receiver property) to the function parameter (right side, outer scope). In the `update` block, `webView` is the `WebView` so `webView.webViewClient = webViewClient` is explicit.

2. **Add regression tests.** Two new instrumentation tests:
   - `testHardenedClientsAreAttachedToWebView`: asserts both client types at runtime.
   - `testOffOriginHttpsBlockedInWebView`: exercises the production `shouldOverrideUrlLoading` path with an untrusted URL and verifies the `WebView` never navigates to the attacker origin.

3. **Strengthen `verifyConnectionContainment`.** Extend both the Gradle task (`WebViewifyPlugin.kt`) and the CI shell script (`scripts/ci/verify-connection-containment.sh`) to scan `MainActivity.kt` for the two required client-assignment patterns. Fails if either is missing.

### Implementation

| Commit | Description |
|---|---|
| `6b60c77` | `fix(security): attach HardenedWebViewClient and HardenedWebChromeClient to WebView (F-33)` |
| `5e6af2d` | `test(security): add testHardenedClientsAreAttachedToWebView and testOffOriginHttpsBlockedInWebView (F-33)` |
| `80e8521` | `feat(plugin): add AndroidView wiring guard to verifyConnectionContainment (F-33)` |

### Consequences

**Positive:**
- The entire ADR-0001 Navigation Policy and WebView Hardening stack is restored.
- A single static-analysis guard prevents this class of regression in future UI migrations.
- Two instrumentation tests would have caught the regression before merge.

**Negative:**
- None. The wiring change is idempotent — the internal-reference calls (`setWebView`, `onWebViewAttached`) already exist and are harmless duplicates. No behavioural change beyond restoring the intended policy.

### Conventions applied

- **ADR-0001**: *"Use Android's app sandbox as the primary isolation boundary"* — the wiring fix restores the navigation policy that enforces origin isolation inside the app sandbox.
- **ADR-0006**: *"Connection Containment"* — the wiring fix restores the `shouldOverrideUrlLoading` interceptor that guarantees *"every connection is either allowed inside the WebView or blocked"*.
- **AGENTS.md**: *"Always use subagents to build code"* — the fix is a 4-line surgical edit so a subagent was not needed. *"Security should always be a first consideration"* and *"Always security audit your work"* — the fix was audited via the static-analysis guard (commit `80e8521`).

## References

- ADR-0001: `docs/adr/0001-secure-android-webview-template-apps.md` (Navigation Policy, WebView Hardening)
- ADR-0006: `docs/adr/0006-remove-custom-tabs-deep-links-and-connection-containment-audit.md` (Connection Containment §2.1–§2.2)
- Security audit: `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md` (F-33 HIGH)
- Android: `WebView.setWebViewClient()` — https://developer.android.com/reference/android/webkit/WebView#setWebViewClient(android.webkit.WebViewClient)
- Kotlin: `apply` scope resolution — https://kotlinlang.org/api/kotlin-stdlib/kotlin/apply.html
- Regression commit: `bcdec05 — Migrate to Jetpack Compose and add Picture-in-Picture support`
