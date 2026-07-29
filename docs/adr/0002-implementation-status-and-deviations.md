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

> **Update (2026-07-28, ADR-0017):** `setAcceptThirdPartyCookies` is no longer
> hardcoded to `false`. The flag now reads `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES`
> from the generated `AppConfig` (audit F-11). When the config enables
> third-party cookies, the generator requires a non-trivial
> `allowThirdPartyCookiesJustification` string per ADR-0001's review-process
> requirement. The default `false` posture is preserved for all 10 shipping
> configs. The flow is:
>
> - **Generation** (`plugin/.../AppGenerator.kt`): the `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES` and `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES_JUSTIFICATION` values are emitted into the generated `AppConfig` (`code/app/src/main/java/app/webview/config/AppConfig.kt`).
> - **Validation** (`plugin/.../ConfigValidator.kt`): `validateThirdPartyCookiesJustification` enforces the non-empty, non-sentinel justification.
> - **Runtime** (`code/app/src/main/java/app/webview/cookie/CookiePolicy.kt`): `applyDefaults()` reads the config and passes it to `setAcceptThirdPartyCookies`.

## Process Model (per ADR-0018)

Per ADR-0001's "no `sharedUserId` — each app is single-process" invariant, the current WebViewify runtime is a single-process app. The process-model contract for a future multi-process component (a background `Service`, a work-manager `WorkRequest`, a `JobIntentService`) is documented in `code/app/src/main/java/app/webview/WebViewHardening.kt`:

- `WebViewHardening.applyDebugSettings(webView, BuildConfig.DEBUG)` is the single explicit WebView-debugging gate, called from `MainActivity.onWebViewReady`. A debug build emits `setWebContentsDebuggingEnabled(true)`; a release build emits `setWebContentsDebuggingEnabled(false)`. `BuildConfig.DEBUG` is compile-time-evaluated, so R8 dead-code-eliminates the unused branch in release (per ADR-0001's `isMinifyEnabled=true` release posture). The release posture is verifiable in CI via `code/app/src/test/java/app/webview/security/WebViewDebuggingTest.kt` (F-12 per [ADR-0018](0018-process-model-baseline-profile-connectivity-resilience.md)).

- `WebViewHardening.applyDataDirectorySuffix(suffix)` and `WebViewHardening.disableWebViewForNonWebViewProcess()` are **documented future-safety helpers** for a non-WebView process. They are **not** invoked from the current single-process app's `Application.onCreate`:
  - `applyDataDirectorySuffix(suffix)` would be called from `Application.onCreate` (or before any `android.webkit` use) in a process that is not the WebView process, to give that process its own isolated WebView data directory.
  - `disableWebViewForNonWebViewProcess()` would be called from `Application.onCreate` in a process that is not the WebView process, to prevent accidental WebView initialization and data-directory conflicts.
  - Calling either from the current WebView process's `Application.onCreate` would be a no-op (the single process *is* the WebView process) and would invite a future misuse (e.g. calling `WebView.disableWebView()` in the WebView-process `Application.onCreate` by mistake, which would break the WebView entirely).
  - If a future ADR introduces a second process **and** does not call one of these helpers, that is a bug in the future ADR, not a residual F-12 gap — F-12's scope is *"the helpers exist but are not documented / not gated correctly"*, not *"all future processes must use them"*.

## Implementation Deviations and Security Gaps

### 1. Missing Config Validation Rules (F-19, F-28)

| ADR Requirement | Implementation Status |
|---|---|
| Reject broad wildcard hosts by default, allow only subdomains of already allowed origin (up to 1 level) | **IMPLEMENTED (ADR-0017)** - `validateWildcardOrigins` in `ConfigValidator.kt` allows `*.exact-host` only when the parent is in `allowedOrigins`; bare `*`/`*.*`/nested wildcards rejected. `HTTPS_ORIGIN_REGEX` updated to accept the `*.prefix` host form. |
| Dangerous permissions must be disabled unless explicitly enabled | **IMPLEMENTED (ADR-0017)** - `validatePermissionsList` in `ConfigValidator.kt` restricts `permissions` entries to the `ManifestGenerator.mapPermissions` shorthand set + literal `android.permission.*`. Typos like `camra` rejected with an actionable error. |
| `pushNotifications.enabled` requires `notifications` permission, supported provider, registration endpoint, and E2E tests | **IMPLEMENTED (ADR-0017)** - `validatePushRequirements` in `ConfigValidator.kt` enforces all four. GMS-only `nativeProvider` values rejected to prevent re-introduction of the F-07/F-32 GMS catalog. |
| Passkeys cannot be enabled unless signing certificate fingerprints are available | **IMPLEMENTED (ADR-0017)** - `validatePasskeysCertAvailable` in `ConfigValidator.kt` fires on release builds (`KEYSTORE_PATH` set or project keystore present) and fails the validation with a reference to ADR-0019. Debug-build context is a no-op. |
| `webView.allowThirdPartyCookies: true` requires a justification string | **IMPLEMENTED (ADR-0017)** - `validateThirdPartyCookiesJustification` enforces length ≥ 10 and rejects sentinel values. |
| `webView.enableDownloads: true` requires a justification string | **IMPLEMENTED (ADR-0017)** - `validateDownloadJustification` mirrors the cookie justification rule. |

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

### 6. Incomplete Push Notification Flow (F-17)

The ADR requires: "Request `POST_NOTIFICATIONS` only as the Android-level permission needed for WebView-rendered web notifications."

> **Update (2026-07-28, ADR-0017):** `PushNotificationManager.requestNotificationPermission(origin, onResult)` now:
> - Stores the actual callback in a `ConcurrentHashMap` (not `null` — pre-fix stored `null`, so `?.invoke(granted)` was a no-op).
> - Accepts an injected `ActivityResultLauncher<String>` via the constructor (from `MainActivity.registerForActivityResult`).
> - Uses `ActivityResultContracts.RequestPermission` to trigger the system dialog (replacing the deprecated `ActivityCompat.requestPermissions` path).
>
> `onRequestPermissionsResult(origin, granted)` now invokes the stored callback with the actual grant result. The map is non-nullable and thread-safe (also closes F-25).
>
> **File**: `code/app/src/main/java/app/webview/push/PushNotificationManager.kt`
>
> The runtime wire-up (instantiation in `MainActivity`, registering the launcher) is ADR-0016's job. ADR-0017's F-17 fix is the prerequisite that makes ADR-0016's wire-up functional.

### 7. Dead Code: `setDataDirectorySuffix()` and `disableWebView()`

The ADR requires:
- "If a future component in another process can instantiate WebView, call `WebView.setDataDirectorySuffix()` before any `android.webkit` use in that process."
- "In non-WebView processes, call `WebView.disableWebView()` at process startup."

Both methods exist and are now documented as future-safety helpers for a non-WebView process. They are **not** invoked from `MainActivity` or elsewhere today because the current app is single-process per ADR-0001. See the §"Process Model" block above for the full documentation.

**File**: `code/app/src/main/java/app/webview/WebViewHardening.kt` (lines 37-49)

> **Update (2026-07-29, ADR-0018):** `WebViewHardening.applyDebugSettings(webView, BuildConfig.DEBUG)` is now invoked from `MainActivity.onWebViewReady`; the other two helpers (`applyDataDirectorySuffix`, `disableWebViewForNonWebViewProcess`) are documented as future-safety per the §"Process Model" block. F-12 (audit) is closed by ADR-0018.

### 8. Placeholder Fingerprint in Asset Links

The ADR requires: "The generated `assetlinks.json` must use the release signing certificate fingerprint that the website will verify."

The implementation's `DigitalAssetLinksGenerator` was using a hardcoded placeholder fingerprint `"00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00"`.

**File**: `plugin/src/main/java/app/webview/generator/WebViewifyPlugin.kt` (was line 143; now `WebViewifyPlugin.Companion.PLACEHOLDER_FINGERPRINT`)

> **Update (2026-07-29, ADR-0019):** The `PLACEHOLDER_FINGERPRINT` constant is now a plugin-level companion-object val referenced by both the generation-time `generateAssetLinks` placeholder fallback and the new `finalizeAssetLinks<Slug>` task's guard. The release `finalizeAssetLinks<Slug>` task depends on `:generated:<slug>:assembleRelease`, reads the signing-cert SHA-256 from the produced APK via `apksigner verify --print-certs` (with a `keytool -printcert -jarfile` fallback), and writes a real-fingerprint `assetlinks.json` to `generated/<slug>/build/assetlinks/release/`. The task hard-fails on the placeholder or a missing keystore. The debug `finalizeAssetLinksDebug<Slug>` task is a soft-fail (placeholder acceptable for dev installs). `scripts/ci/build-release.sh` runs the task and asserts the produced file does not contain the `00:00:00:00` sentinel. F-18 (audit) is closed by ADR-0019.

### 9. Logging of Sensitive Data (Security Concern)

The ADR mentions "leakage through... logs" as in-scope. The implementation logs full URLs, origins, and config values via `Log.d()` / `Log.w()` / `Log.e()` in `HardenedWebViewClient.kt`, `OriginAllowlist.kt`, and `ConfigLoader.kt`.

**Files**: `code/app/src/main/java/app/webview/security/HardenedWebViewClient.kt`, `code/app/src/main/java/app/webview/security/OriginAllowlist.kt`, `code/app/src/main/java/app/webview/config/ConfigLoader.kt`

### 10. Missing Automated JS Bridge Verification

The ADR requires: "No `addJavascriptInterface`" and "No `WebMessagePort`, `postWebMessage`, or `WebViewCompat.addWebMessageListener`."

The codebase does not contain any JS bridge code, but there is no lint rule or runtime check to verify this. Safe by code inspection only.

### 11. WebView Hardening: `enableDownloads` ignored (F-10)

> **Update (2026-07-28, ADR-0017):** `WebViewHardening.applyHardening` now registers a `DownloadListener` iff `WEBVIEW_ENABLE_DOWNLOADS=true`. The listener body re-validates the download URL against `OriginAllowlist` (defence in depth — the request already passed `shouldInterceptRequest`'s origin check, but the download MIME-sniffing path can diverge) and dispatches to `DownloadManager` with `VISIBILITY_VISIBLE` (user sees the download in the system notification shade, not `VISIBILITY_HIDDEN`). When `WEBVIEW_ENABLE_DOWNLOADS=false` (default and the posture for all 10 shipping configs), no listener is registered, so any download attempt is silently blocked.
>
> The opt-in `enableDownloads: true` posture requires a non-trivial `enableDownloadsJustification` string (enforced by `validateDownloadJustification`).
>
> **File**: `code/app/src/main/java/app/webview/WebViewHardening.kt`

## Summary

| Category | Count | Severity |
|---|---|---|
| Missing ADR validations (wildcard hosts, push permissions, passkey certs, third-party cookie/download justification) | 0 (4 closed by ADR-0017) | Medium → closed |
| Security gaps (file chooser always denied, no iframe detection, scheme mismatch) | 3 | High |
| Dead code (setDataDirectorySuffix, disableWebView) | 2 | Low |
| Logging sensitive data | 1 | Medium |
| Missing intent:// config flag | 1 | Low |
| Incomplete push notification flow | 0 (closed by ADR-0017 F-17) | Medium → closed |
| No automated JS bridge verification | 1 | Low |
| HTTP error handling gap | 1 | Low |
| Placeholder fingerprint in assetlinks | 0 (closed by ADR-0019 F-18; `finalizeAssetLinks<Slug>` task + sentinel-gated CI script) | Medium → closed |
| `applyDebugSettings` / `setDataDirectorySuffix` / `disableWebView` never called | 0 (closed by ADR-0018 F-12; the two kept helpers are documented as future-safety per §"Process Model") | Medium → closed |
| `WEBVIEW_ENABLE_DOWNLOADS` config not honoured (downloads silently blocked) | 0 (closed by ADR-0017 F-10) | Medium → closed |
| `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES` config not honoured (hardcoded off) | 0 (closed by ADR-0017 F-11) | Medium → closed |
| `permissionCallbacks` non-thread-safe | 0 (closed by ADR-0017 F-25) | Low → closed |

The implementation is largely aligned with ADR-0001 requirements. ADR-0017 closed the four step-5 config-honouring findings (F-10, F-11, F-17, F-19) plus F-25 and F-28 as side effects. ADR-0018 closed F-12, F-21, F-22 (process-model helpers, baseline profile, `ConnectivityManager` resilience). ADR-0019 closed F-18 (real signing-fingerprint `assetlinks.json` finalization). ADR-0020 closed F-27, F-29, F-30, F-31 (StrictMode, intent naming, state restore, manifest hygiene). ADR-0021 added mild backgrounding: `alwaysRetainTaskState`, `onTrimMemory` GC hints, `pauseTimers`/`resumeTimers`, and SharedPreferences-based process-death state recovery (URL + scroll Y). The most significant remaining concerns are:
1. **File chooser always denied** despite the `enableDownloads` config option (separate from the download listener wired in ADR-0017)
2. **No iframe/popups detection** for permission requests
3. **Permission mapping inconsistency** using URI schemes instead of Android permission strings

## References

- ADR-0001: Secure Lightweight Android WebView Template Apps
- [ADR-0017](0017-honor-config-flags-and-complete-config-validator.md): Honor Config Flags End-to-End and Complete ConfigValidator (F-19's `validatePasskeysCertAvailable` is the validation-time half paired with ADR-0019's runtime half)
- [ADR-0018](0018-process-model-baseline-profile-connectivity-resilience.md): Process-Model Helpers, Baseline Profile, and ConnectivityManager Resilience (closes F-12, F-21, F-22; documents the process-model helpers as future-safety per §"Process Model" above)
- [ADR-0019](0019-real-signing-fingerprint-assetlinks-finalization.md): Real Signing-Fingerprint `assetlinks.json` Finalization (closes F-18; `finalizeAssetLinks<Slug>` task + sentinel-gated CI script)
- [ADR-0020](0020-strictmode-intent-naming-state-restore-test-manifest-hygiene.md): StrictMode, Intent Naming, State Restore, and Test-Only Manifest Hygiene (closes F-27, F-29, F-30, F-31)
- [ADR-0021](0021-mild-backgrounding-activity-retention-state-recovery.md): Mild Backgrounding — Activity Retention and Process-Death State Recovery (`alwaysRetainTaskState`, `onTrimMemory`, `pauseTimers`/`resumeTimers`, SharedPreferences URL+scroll recovery)
- Android Credential Manager: https://developer.android.com/identity/credential-manager
- Android WebView API: https://developer.android.com/reference/android/webkit/WebView
