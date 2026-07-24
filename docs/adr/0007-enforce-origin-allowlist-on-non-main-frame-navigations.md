# ADR 0007: Enforce Origin Allowlist on Non-Main-Frame Navigations

Status: Accepted

Date: 2026-07-25

## Context

ADR-0006 performed the connection-containment audit of the hardened WebView runtime and confirmed that every outbound `Intent` or top-level navigation either loads an allowlisted URL inside the WebView or is blocked. The audit enumerated `HardenedWebViewClient.shouldOverrideUrlLoading(view, request)` as Path 1 and tightened it for top-level navigations.

A follow-up review of the Path 1 decision tree found one residual allowlist gap: the modern `shouldOverrideUrlLoading(WebResourceRequest)` overload early-returned `false` for any `request.isForMainFrame == false` (iframe navigations) **before** reaching the origin allowlist. As a result an `<iframe src="https://untrusted.example">` loaded inside the WebView without any `allowedOrigins` check. Blocked schemes (`http`, `file`, `content`, `data`, `javascript`) and `intent://` were still filtered for subframes because those checks precede the `isForMainFrame` branch, but untrusted `https` subframe navigations were neither "allowed by config" nor "blocked". This contradicts the ADR-0001 invariant that the WebView is not a browser and must only load URLs from configured origins.

The same review also found that commit `c3b1b17` (ADR-0006 Phase 1) had removed `import android.content.Intent` together with `onNewIntent(...)`, while `MainActivity.handleIntent(intent: Intent)` retained its `Intent` type annotation. This made `:code:app:compileDebugKotlin` and every `:generated:*:compileDebugKotlin` fail with "Unresolved reference 'Intent'", so the (correct) containment logic was not deliverable. This was a build regression, not a logic defect.

## Decision

1. **Enforce the origin allowlist on non-main-frame navigations.** Remove the `!request.isForMainFrame -> { false }` early-return from `HardenedWebViewClient.shouldOverrideUrlLoading(view, request)`. Non-main-frame navigations now follow the same decision tree as main-frame navigations: blocked scheme / `intent://` / external `mailto`/`tel`/`sms` / `about:blank` / allowlisted HTTPS (load in-WebView) / untrusted HTTPS (block). The deprecated `shouldOverrideUrlLoading(view, url: String)` overload already applies the allowlist to all navigations and is unchanged.
2. **Restore buildability.** Re-add `import android.content.Intent` to `MainActivity` so the runtime template and every generated copy compile. Regenerate all generated app modules from the corrected template.

## Consequences

### Positive
- The "every connection is either allowed by `allowedOrigins` or blocked" invariant now holds for iframe (non-main-frame) navigations in addition to top-level navigations. There is no remaining path in `shouldOverrideUrlLoading` that loads an untrusted HTTPS origin inside the WebView.
- The runtime template and all generated app modules compile, restoring the build pipeline and the instrumentation tests that prove containment at runtime.

### Negative
- Generated apps whose sites embed legitimate third-party iframes (CDN widgets, captchas, OAuth providers, third-party video) must now list those origins in `site.allowedOrigins`, otherwise the iframe will be blocked and the affected feature will break. This is the intended security posture (per-app origin allowlist) but may require config updates before regenerating affected apps.

## Non-Goals
- Filtering subresource connections (XHR/fetch/img/script/css) via `shouldInterceptRequest`. Subresource origin control continues to rely on the website's own CSP and the WebView's mixed-content/scheme settings. A future ADR may address subresource filtering.
- Removing the unused imports flagged in `MainActivity` (out of scope for this change).

## References
- ADR-0001: Secure Lightweight Android WebView Template Apps (`docs/adr/0001-secure-android-webview-template-apps.md`)
- ADR-0006: Remove Chrome Custom Tabs and Deep-Link Callbacks, and Enforce Connection Containment (`docs/adr/0006-remove-custom-tabs-deep-links-and-connection-containment-audit.md`)