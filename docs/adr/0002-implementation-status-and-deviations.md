# ADR 0002: Implementation Status and Deviations from ADR-0001

Status: Proposed

Date: 2026-06-21

## Context

ADR-0001 defined the architectural requirements and security model for the WebViewify project. The codebase has evolved significantly since the ADR was written. This document records all deviations, new features, and security-related fixes implemented beyond the original ADR-0001 specification.

## New Features Beyond ADR-0001

### 1. Native UI Components (`nativeUi` config)

The ADR-0001 config schema example references `nativeUi` with `topBar`, `pullToRefresh`, and `offlineScreen` flags. The implementation adds full support:

- **Pull-to-refresh**: `SwipeRefreshLayout` wrapper around the WebView. When `NATIVE_UI_PULL_TO_REFRESH` is true, the pull-to-refresh gesture reloads the current page. The swipe indicator is positioned correctly via `fitsSystemWindows` on the SwipeRefreshLayout container.
- **Top bar**: Configured via `NATIVE_UI_TOP_BAR` flag.
- **Offline screen**: Configured via `NATIVE_UI_OFFLINE_SCREEN` flag.

**File**: `code/app/src/main/java/app/webview/runtime/MainActivity.kt` (lines 117-140), `code/app/src/main/res/layout/activity_main.xml`

### 2. Zoom Settings (`WEBVIEW_ZOOM_ENABLED`)

ADR-0001 does not mention zoom configuration. The implementation adds:

- `WEBVIEW_ZOOM_ENABLED` config option (default: true)
- When false, sets `loadWithOverviewMode` + `useWideViewPort` to prevent pinch-zoom
- Always hides zoom control overlay

**File**: `code/app/src/main/java/app/webview/WebViewHardening.kt` (lines 24-30)

### 3. Untrusted Origin Handler

The ADR requires prompting users for untrusted HTTPS origins. The implementation adds:

- `UntrustedOriginHandler` class with remembered preferences
- AlertDialog for user choice (open in system browser or block)
- Per-origin decision persistence for current process lifetime

**File**: `code/app/src/main/java/app/webview/security/UntrustedOriginHandler.kt`

### 4. Storage Isolation Verification

The ADR requires no shared storage. The implementation adds runtime verification:

- `StorageIsolation.verifyIsolation()` checks UID, `sharedUserId` field, and data directory path prefix
- Provides diagnostic logging for isolation compliance

**File**: `code/app/src/main/java/app/webview/security/StorageIsolation.kt`

### 5. Safe Browsing Helper

The ADR requires Safe Browsing enablement when supported. The implementation adds:

- Feature detection via reflection (`isSafeBrowsingHitSupported()`)
- `enable()`/`disable()` lifecycle management
- Safe Browsing hit handling by navigating back to safety

**File**: `code/app/src/main/java/app/webview/security/SafeBrowsingHelper.kt`

### 6. Push Notification Capability Probe

The ADR requires runtime capability detection for Web Push. The implementation adds:

- JavaScript-based probe checking `isSecureContext`, `serviceWorker`, `Notification`, `PushManager`, `subscribe`
- `PushNotificationManager.isWebPushSupported()` returns false if probe fails
- `POST_NOTIFICATIONS` permission handling

**File**: `code/app/src/main/java/app/webview/push/PushNotificationManager.kt`

### 7. App Links Support

The ADR requires app-link intent validation. The implementation adds:

- `AppLinksConfig` with `enabled` flag and `hosts` list
- `autoVerify` intent filter generation in manifest
- URL validation against navigation allowlist before loading

**File**: `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt` (lines 17-29)

## Security-Related Fixes Beyond ADR-0001

### 1. Resource Scheme Blocking

The ADR requires blocking `file://`, `content://`, `data:`, `javascript:`, and unknown schemes. The implementation adds:

- `onLoadResource()` override that logs and implicitly blocks `file://`, `content://`, `data:`, `javascript:`, and `http://` resource loads
- Goes beyond top-level navigation blocking to filter embedded resource schemes

**File**: `code/app/src/main/java/app/webview/security/HardenedWebViewClient.kt` (lines 166-181)

### 2. HTTP Auth Request Cancellation

The ADR does not explicitly mention HTTP authentication handling. The implementation adds:

- `onReceivedHttpAuthRequest()` that cancels all HTTP auth requests by default
- Prevents credential leakage through HTTP authentication challenges

**File**: `code/app/src/main/java/app/webview/security/HardenedWebViewClient.kt` (lines 156-164)

### 3. Render Process Crash Recovery

The ADR requires renderer termination handling. The implementation adds:

- `onRenderProcessGone()` that shows a Snackbar message
- Returns `false` to allow Chromium's default recovery mechanism

**File**: `code/app/src/main/java/app/webview/security/HardenedWebViewClient.kt` (lines 144-154)

### 4. Activity-Resumed Guard for Permission Prompts

The ADR requires permission prompts shown only while activity is foregrounded. The implementation adds:

- `isActivityResumed` flag tracked via `onActivityResumed()`/`onActivityPaused()`
- Permission requests denied when activity is not resumed

**File**: `code/app/src/main/java/app/webview/security/HardenedWebChromeClient.kt` (lines 20-28, 62-66, 84-88)

### 5. SSL Error Handling

The ADR requires no silent TLS/SSL error proceeding. The implementation adds:

- `onReceivedSslError()` that calls `handler.cancel()` unconditionally
- Prevents certificate bypass

**File**: `code/app/src/main/java/app/webview/security/HardenedWebViewClient.kt` (lines 126-133)

### 6. Network Security Config

The ADR requires cleartext traffic denial. The implementation adds:

- `network_security_config.xml` with `cleartextTrafficPermitted="false"` on base-config
- Explicit per-domain cleartext exceptions only when configured

**File**: `code/app/src/main/res/xml/network_security_config.xml`

### 7. Cookie Policy Enforcement

The ADR requires no Set-Cookie rewriting. The implementation adds:

- `CookiePolicy.applyDefaults()` only calls `setAcceptCookie(true)` and `setAcceptThirdPartyCookies(webView, false)`
- No JavaScript cookie injection or header rewriting

**File**: `code/app/src/main/java/app/webview/cookie/CookiePolicy.kt`

## Implementation Deviations and Security Gaps

### 1. Missing Config Validation Rules

| ADR Requirement | Implementation Status |
|---|---|
| Reject broad wildcard hosts by default, allow only subdomains of already allowed origin (up to 1 level) | **NOT IMPLEMENTED** - `ConfigValidator.kt` has no wildcard host validation |
| Dangerous permissions must be disabled unless explicitly enabled | **PARTIALLY IMPLEMENTED** - `mapPermissions()` in `ManifestGenerator.kt` allows any permission through |
| `pushNotifications.enabled` requires `notifications` permission, supported provider, registration endpoint, and E2E tests | **NOT IMPLEMENTED** - No validation that push requires notifications permission |
| Passkeys cannot be enabled unless signing certificate fingerprints are available | **NOT IMPLEMENTED** - `validatePasskeysEnabled` only checks for `relyingPartyId`, not certificate availability |

### 2. File Chooser Always Denied (Security Gap)

The ADR states: "No file picker unless a configured app explicitly needs uploads, in which case the Android native multi-profile file picker... must be used."

The implementation's `onShowFileChooser()` always returns `null` (denied) regardless of the `config.webView.enableDownloads` flag. Upload support is never wired through.

**File**: `code/app/src/main/java/app/webview/security/HardenedWebChromeClient.kt` (lines 71-92)

### 3. Missing Iframe/Popup Origin Verification (Security Gap)

The ADR requires: "Permission requests from iframes, popups, untrusted support origins, or pages opened from unverified external intents must be denied unless explicitly configured."

The implementation's `isTrustedOrigin()` only validates the origin against the allowlist. There is no iframe detection or popup origin verification.

**File**: `code/app/src/main/java/app/webview/security/HardenedWebChromeClient.kt`

### 4. Permission Mapping Inconsistency (Security Gap)

The ADR requires: "requests only resources enabled in the app config."

The implementation's `isResourceAllowed()` at line 145 of `HardenedWebChromeClient.kt` checks if the resource string is in `allowedSchemes`, but `allowedSchemes` is a list of URI schemes (e.g., "mailto", "tel"), not Android permission resource strings. Permission requests are not properly scoped to configured permissions.

**File**: `code/app/src/main/java/app/webview/security/HardenedWebChromeClient.kt` (line 146)

### 5. Missing `intent://` URL Config Flag

The ADR requires: "If enabled by config, parse and resolve them defensively, do not forward arbitrary fallback URLs into the WebView."

The implementation's `isIntentScheme()` always returns `true` (blocks), but there is no config flag to enable intent URL parsing.

**File**: `code/app/src/main/java/app/webview/security/HardenedWebViewClient.kt` (lines 187-189)

### 6. Incomplete Push Notification Flow

The ADR requires: "Request `POST_NOTIFICATIONS` only as the Android-level permission needed for WebView-rendered web notifications."

The implementation's `PushNotificationManager.requestNotificationPermission()` checks for the permission but does not actually trigger a runtime permission dialog; it just returns `false`.

**File**: `code/app/src/main/java/app/webview/push/PushNotificationManager.kt` (lines 113-117)

### 7. Dead Code: `setDataDirectorySuffix()` and `disableWebView()`

The ADR requires:
- "If a future component in another process can instantiate WebView, call `WebView.setDataDirectorySuffix()` before any `android.webkit` use in that process."
- "In non-WebView processes, call `WebView.disableWebView()` at process startup."

Both methods exist but are never invoked from `MainActivity` or elsewhere.

**File**: `code/app/src/main/java/app/webview/WebViewHardening.kt` (lines 37-49)

### 8. Placeholder Fingerprint in Asset Links

The ADR requires: "The generated `assetlinks.json` must use the release signing certificate fingerprint that the website will verify."

The implementation's `DigitalAssetLinksGenerator` uses a hardcoded placeholder fingerprint `"00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00"`.

**File**: `plugin/src/main/java/app/webview/generator/WebViewifyPlugin.kt` (line 143)

### 9. Logging of Sensitive Data (Security Concern)

The ADR mentions "leakage through... logs" as in-scope. The implementation logs full URLs, origins, and config values via `Log.d()` / `Log.w()` / `Log.e()` in `HardenedWebViewClient.kt`, `OriginAllowlist.kt`, and `ConfigLoader.kt`.

**Files**: `code/app/src/main/java/app/webview/security/HardenedWebViewClient.kt`, `code/app/src/main/java/app/webview/security/OriginAllowlist.kt`, `code/app/src/main/java/app/webview/config/ConfigLoader.kt`

### 10. Missing Automated JS Bridge Verification

The ADR requires: "No `addJavascriptInterface`" and "No `WebMessagePort`, `postWebMessage`, or `WebViewCompat.addWebMessageListener`."

The codebase does not contain any JS bridge code, but there is no lint rule or runtime check to verify this. Safe by code inspection only.

## Summary

| Category | Count | Severity |
|---|---|---|
| Missing ADR validations (wildcard hosts, push permissions, passkey certs) | 4 | Medium |
| Security gaps (file chooser always denied, no iframe detection, scheme mismatch) | 3 | High |
| Dead code (setDataDirectorySuffix, disableWebView) | 2 | Low |
| Logging sensitive data | 1 | Medium |
| Missing intent:// config flag | 1 | Low |
| Incomplete push notification flow | 1 | Medium |
| No automated JS bridge verification | 1 | Low |
| HTTP error handling gap | 1 | Low |
| Placeholder fingerprint in assetlinks | 1 | Medium |

The implementation is largely aligned with ADR-0001 requirements. The most significant concerns are:

1. **File chooser always denied** despite the `enableDownloads` config option
2. **Missing validation** for wildcard hosts and push notification permission requirements
3. **Hardcoded placeholder fingerprint** in assetlinks generation
4. **No iframe/popups detection** for permission requests
5. **Permission mapping inconsistency** using URI schemes instead of Android permission strings

## References

- ADR-0001: Secure Lightweight Android WebView Template Apps
- Android Credential Manager: https://developer.android.com/identity/credential-manager
- Android WebView API: https://developer.android.com/reference/android/webkit/WebView
