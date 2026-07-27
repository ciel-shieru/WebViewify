# ADR-0017: Honor Config Flags End-to-End and Complete ConfigValidator (F-10 remaining, F-11, F-17, F-19)

## Status

Accepted

## Date

2026-07-28

## Context

The Android 17 / GrapheneOS security audit dated 2026-07-25
(`docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`)
records four inter-related findings in the **config-honouring** and
**validation** layer. The audit's §"Recommended Remediation Order"
groups them at **step 5** — *"honour config flags end-to-end; fix
push permission flow; complete `ConfigValidator`"*. They share a
common theme: the config schema generates flags into `AppConfig`
that the runtime either ignores, mis-honours, or fails to validate,
so a config author cannot rely on a documented flag actually doing
what ADR-0001 says it does.

Two earlier ADRs already closed adjacent audit findings:

- **ADR-0010** closed the `safeBrowsing` half of F-10
  (`WebViewHardening.applyHardening` now honours
  `WEBVIEW_SAFE_BROWSING` via `WebSettingsCompat.setSafeBrowsingEnabled`).
- **ADR-0011** closed F-03 (`PasskeyManager.initialize()` return bug)
  and F-06 (`isResourceAllowed` resource mapping), leaving the
  passkey opt-in path safe for ADR-0016's wire-up.

This ADR closes the four remaining open findings in the step-5
cluster:

| ID | Title | File(s) | Status before ADR-0017 |
|----|-------|---------|------------------------|
| **F-10** (remaining)| `applyHardening` ignores `allowThirdPartyCookies` + `enableDownloads` config | `WebViewHardening.kt:10-31` | `[~]` partially closed by ADR-0010 (only `safeBrowsing` half) |
| **F-11** | `CookiePolicy.applyDefaults` hardcodes third-party cookies off, ignores config | `cookie/CookiePolicy.kt:8-12` | `[ ]` open |
| **F-17** | `PushNotificationManager` permission callback flow broken (callbacks stored as `null`) | `push/PushNotificationManager.kt:113-122,140` | `[ ]` open |
| **F-19** | `ConfigValidator` missing wildcard-host, push-requirements, permissions-list, passkey-cert rules | `plugin/.../config/ConfigValidator.kt` | `[ ]` open |

### Dependency cluster

The four findings form a tight dependency cluster:

- **F-11** and **F-10's `allowThirdPartyCookies` half** are the same
  fix in two places: `CookiePolicy.applyDefaults` must read the
  `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES` config value and pass it to
  `CookieManager.setAcceptThirdPartyCookies`. ADR-0001 adds a
  review-process requirement: any config enabling third-party
  cookies must carry an explicit justification string, which F-19's
  validator enforces.
- **F-17** must be repaired before ADR-0016's push wire-up is
  functional. F-17's `permissionCallbacks[origin] = null` bug makes
  the grant path a no-op; ADR-0016's `PushNotificationManager`
  construction depends on the repaired callback flow.
- **F-19's `validatePushRequirements`** is the validation-time guard
  that catches invalid push configs (missing `notifications`
  permission, unsupported `mode`, missing `registrationEndpoint`)
  before they reach the broken runtime path. It is the
  *precondition* that makes F-17's runtime fix safely ship.
- **F-19's `validatePasskeysCertAvailable`** ties into ADR-0019's
  `assetlinks.json` real-fingerprint finalisation task: a
  passkey-enabled release build must have a real fingerprint in
  `assetlinks.json`, not the `00:00:...` placeholder.

The four are therefore shipped as a single security-fix batch with
one ADR documenting the cluster, mirroring ADR-0010's batched
pattern for F-02/F-04/F-05/F-07.

### Current state — verbatim source excerpts

#### F-10 (remaining) — `WebViewHardening.applyHardening` ignores two flags

`code/app/src/main/java/app/webview/security/WebViewHardening.kt`
applies `WEBVIEW_JAVASCRIPT_ENABLED`,
`WEBVIEW_DOM_STORAGE_ENABLED`, `WEBVIEW_DATABASE_ENABLED`,
`WEBVIEW_ALLOW_FILE_ACCESS`,
`WEBVIEW_ALLOW_CONTENT_ACCESS`,
`WEBVIEW_MEDIA_PLAYBACK_REQUIRES_USER_GESTURE`,
`WEBVIEW_ZOOM_ENABLED`, `WEBVIEW_MIXED_CONTENT_MODE`, and — post
ADR-0010 — `WEBVIEW_SAFE_BROWSING` via
`WebSettingsCompat.setSafeBrowsingEnabled`. It does **not** read
`WEBVIEW_ALLOW_THIRD_PARTY_COOKIES` or `WEBVIEW_ENABLE_DOWNLOADS`,
both of which are generated into `AppConfig` by `AppGenerator.kt`.

`WEBVIEW_ALLOW_THIRD_PARTY_COOKIES` is honoured by
`CookiePolicy.applyDefaults` (see F-11 below), not by
`applyHardening` itself. `WEBVIEW_ENABLE_DOWNLOADS` has no consumer
today: no `DownloadListener` is registered, so downloads are
silently blocked regardless of config — the opposite of the
documented opt-in posture.

#### F-11 — `CookiePolicy.applyDefaults` hardcodes third-party cookies off

`code/app/src/main/java/app/webview/cookie/CookiePolicy.kt` line
8-12:

```kotlin
fun applyDefaults(webView: WebView) {
    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    cookieManager.setAcceptThirdPartyCookies(webView, false)  // hardcoded
    cookieManager.flush()
}
```

The `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES` config value is never read.
ADR-0001's config schema documents `allowThirdPartyCookies: false`
as the default and says *"If `allowThirdPartyCookies: true` is ever
configured, the generator must require an explicit justification"*.
Neither the read nor the justification check exists today.

#### F-17 — `PushNotificationManager` permission callback stored as `null`

`code/app/src/main/java/app/webview/push/PushNotificationManager.kt`
lines 113-122, 140:

```kotlin
fun requestNotificationPermission(origin: String): Boolean {
    permissionCallbacks[origin] = null          // <-- null, not the callback
    return false
}

fun onRequestPermissionsResult(origin: String, granted: Boolean) {
    permissionCallbacks.remove(origin)?.invoke(granted)  // ?.invoke is a no-op
}

private val permissionCallbacks = mutableMapOf<String, ((Boolean) -> Unit)?>()  // nullable type, not thread-safe
```

`requestNotificationPermission` stores `null` instead of the actual
callback; `onRequestPermissionsResult`'s `?.invoke` becomes a
no-op on the stored `null`. The
`registerNotificationPermissionRequest`'s callback never receives
`true` (or `false`) — the permission flow is dead. Compounding
this, the map is a `mutableMapOf` (not thread-safe — see F-25,
addressed here by switching to `ConcurrentHashMap`), and the
runtime never invokes `ActivityCompat.requestPermissions` to
actually trigger the system permission dialog.

#### F-19 — `ConfigValidator` missing four validation rules

`plugin/src/main/java/app/webview/generator/config/ConfigValidator.kt`
validates `applicationId`, `startUrl`, `allowedOrigins`,
`startUrl-in-origins`, `relyingPartyId-in-origins`,
`passkeys-enabled-implies-rpId`, `mixedContentMode`. It does
**not** validate:

1. **Wildcard origin hosts** — ADR-0001: *"Reject broad wildcard
   hosts by default, but allow if the wildcard is for all subdomains
   of an already allowed origin, up to 1 level"*. Today
   `HTTPS_ORIGIN_REGEX` requires the host to start with
   `[a-zA-Z0-9]`, so `https://*.example.com` is rejected at
   validation time, yet `OriginAllowlist.matchesHostname` has
   `startsWith("*.")` wildcard-handling code (audit F-28) that can
   never be reached via a validated config. The feature is
   half-implemented and inconsistent.
2. **`permissions` list contents** — any string passes through to
   `<uses-permission>`; typos like `camra` silently become a no-op
   manifest entry, and `ManifestGenerator.mapPermissions` falls
   through to the literal `android.permission.camra` (unknown to
   the framework).
3. **`pushNotifications.enabled` requirements** — if `enabled: true`,
   the config must also list `notifications` in `permissions`, set
   `mode` to a supported value (`none|web-push|native`), and (for
   `native`) provide a `registrationEndpoint` + a non-GMS
   `nativeProvider`. None of this is checked today.
4. **Passkeys requiring a signing cert fingerprint** — ADR-0001
   requires the generated `assetlinks.json` to use the release
   signing-cert fingerprint. Today `WebViewifyPlugin.kt:229`
   hardcodes `placeholderFingerprint = "00:00:..."` (audit F-18,
   closed by ADR-0019). A passkey-enabled release build must fail
   if the real fingerprint is unavailable.

## Decision

Four atomic fix clusters, one per finding. Each is small,
well-scoped, and unit-tested. They ship in a single security-fix
batch under the `[SECURITY]` prefix (matching ADR-0010's batched
pattern), with this ADR documenting the bundle.

### 1. F-10 (remaining) — Honour `allowThirdPartyCookies` + wire `enableDownloads`

#### 1a. `allowThirdPartyCookies` → `CookiePolicy.applyDefaults`

In `CookiePolicy.applyDefaults`, read the config flag and pass it
to `setAcceptThirdPartyCookies`:

```kotlin
fun applyDefaults(webView: WebView) {
    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    val allowThirdParty = getFromAppConfigBoolean("WEBVIEW_ALLOW_THIRD_PARTY_COOKIES", false)
    cookieManager.setAcceptThirdPartyCookies(webView, allowThirdParty)
    cookieManager.flush()
}
```

This reconciles F-10 (remaining) and F-11 in a single edit. The
default `false` preserves the current posture for all 10 shipping
configs (none set `allowThirdPartyCookies: true`). The
`getFromAppConfigBoolean` reflection path continues to work on JVM
unit tests via its `catch (e: Exception) { null }` fallback (per
ADR-0010).

#### 1b. `enableDownloads` → `DownloadListener` registration

In `WebViewHardening.applyHardening`, after the existing `WebSettings`
calls, register a `DownloadListener` iff
`getFromAppConfigBoolean("WEBVIEW_ENABLE_DOWNLOADS", false)` is
`true`:

```kotlin
if (getFromAppConfigBoolean("WEBVIEW_ENABLE_DOWNLOADS", false)) {
    webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
        // Validate the URL against allowedOrigins before dispatching.
        // Use DownloadManager with a confirm UI (AlertDialog) per ADR-0001
        // "no download free-for-all".
    }
}
```

ADR-0001's *"the generator must require an explicit justification"*
posture for downloads is enforced by F-19's
`validatePushRequirements`-style validator (a new
`validateDownloadJustification` rule — see below). When
`enableDownloads: false` (the default and the posture for all 10
current configs), no `DownloadListener` is registered, so any
download attempt is silently blocked — matching the today's
behaviour.

The `DownloadListener` body must validate the download URL against
`allowedOrigins` before dispatching to `DownloadManager` (defence
in depth — the request already passed `shouldInterceptRequest`'s
origin check, but the download MIME sniffing path can diverge).
DownloadManager requests use `Visibility.Visible` so the user sees
the download in the system notification shade, not
`Visibility.HIDDEN` (no silent downloads).

### 2. F-11 — Justification requirement + `allowThirdPartyCookiesJustification` field

Introduce a new optional config field
`webView.allowThirdPartyCookiesJustification: String` (default `null`).
ADR-0001's config schema block gets the new field documented. When
`allowThirdPartyCookies: true`, `ConfigValidator` (see F-19 §3
below) requires the justification string to be non-empty and
non-trivial (e.g., length ≥ 10, not equal to a sentinel like `"test"`
or `"none"`). The justification is emitted into the generated
`AppConfig` as `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES_JUSTIFICATION` for
audit-trail visibility in release builds (it is logged once at
`onWebViewReady` in release, then never — per F-13's
log-PII-free posture closed by ADR-0010).

Reconcile ADR-0002's *"third-party cookies off"* wording with the
new honoured-config posture: ADR-0002 §"Cookie Policy" must say
*"third-party cookies are off by default and require an explicit
justification to enable"*, pointing at this ADR.

### 3. F-17 — Repair `PushNotificationManager` permission callback flow

Three coordinated edits in
`code/app/src/main/java/app/webview/push/PushNotificationManager.kt`:

#### 3a. Store the actual callback

Change `requestNotificationPermission` to accept the callback as
a parameter and store it (not `null`):

```kotlin
fun requestNotificationPermission(
    origin: String,
    onResult: (Boolean) -> Unit,
): Boolean {
    permissionCallbacks[origin] = onResult
    // Trigger the real system permission request:
    permissionLauncher?.launch(Manifest.permission.POST_NOTIFICATIONS)
    return true
}
```

`permissionLauncher` is an `ActivityResultLauncher<String>` injected
via the constructor (from `MainActivity.registerForActivityResult`).
This avoids the deprecated `ActivityCompat.requestPermissions`
fragment-identifier path and uses the modern
`ActivityResultContracts.RequestPermission` contract.

#### 3b. Route the result via the launcher callback

In `MainActivity`, the launcher callback invokes
`pushManager?.onRequestPermissionsResult(origin, granted)` with the
actual grant result. `onRequestPermissionsResult` removes the
callback from the map and invokes it (no longer a `?.invoke` no-op).

#### 3c. Thread-safe, non-nullable map (also closes F-25 prematurely)

```kotlin
private val permissionCallbacks =
    java.util.concurrent.ConcurrentHashMap<String, (Boolean) -> Unit>()
```

The map becomes non-nullable in its value type (no more
`((Boolean) -> Unit)?`) and thread-safe (`ConcurrentHashMap`). This
also closes audit F-25 (LOW) "in advance" — but F-25 is tracked in
the audit's Step-8 low-severity cleanup, so ADR-0017's audit-trail
paperwork only flips F-17 in the Developer Checklist; F-25 stays
open until the Step-8 batch flips it (otherwise the audit summary
table would double-count the closure).

### 4. F-19 — Four new `ConfigValidator` rules

Add four new validation methods to
`plugin/src/main/java/app/webview/generator/config/ConfigValidator.kt`.
Each is a pure-function rule that appends to the existing `errors`
list on failure and is unit-tested in `ConfigValidatorTest.kt`.

#### 4a. `validateWildcardOrigins`

- Allow `https://*.exact-host` where the non-wildcard host
  (`exact-host`) is itself in `allowedOrigins`. This is ADR-0001's
  *"up to 1 level"* rule.
- Disallow bare `*`, `*.*`, or wildcards nested more than one level
  (`*.*.example.com`).
- Disallow wildcard-hosts whose non-wildcard parent is *not* in
  `allowedOrigins` (prevents `https://*.com` style broadening).
- Adjust `HTTPS_ORIGIN_REGEX` to optionally accept the `*.prefix`
  host form, **and** update `OriginAllowlist.matchesHostname`'s
  `startsWith("*.")` branch (audit F-28) to consume the validated
  wildcard — closing the half-implemented-wildcard inconsistency in
  the same change.

#### 4b. `validatePermissionsList`

- Restrict entries to (i) the `ManifestGenerator.mapPermissions`
  shorthand set (`internet`, `network_state`, `microphone`,
  `camera`, `notifications`, `coarse_location`, `fine_location`)
  plus (ii) literal `android.permission.*` values.
- Reject unknown bare strings (e.g. `camra`, `internet_state`)
  with an actionable error: *"Unknown permission shorthand 'camra'.
  Known shorthands: internet, network_state, microphone, camera,
  notifications, coarse_location, fine_location. Or use a literal
  'android.permission.<NAME>'."*
- This prevents the silent no-op manifest entry bug where a typo
  becomes `android.permission.camra`.

#### 4c. `validatePushRequirements`

- If `pushNotifications.enabled: true`:
  - Require `notifications` in `permissions` (the `POST_NOTIFICATIONS`
    runtime permission).
  - Require `mode` ∈ `{none, web-push, native}`.
  - If `mode: native`, require `registrationEndpoint: String` (non-empty
    URL) and `nativeProvider` ∈ a non-GMS allowlist (`{unifiedpush}`
    for now; extensible via future ADR).
  - Reject `mode: native` with a GMS provider (defense against a
    future re-introduction of the F-07/F-32 catalog entries).
- Push validation errors are reported with the config field path
  (`pushNotifications.mode`) for actionable diagnostics.

#### 4d. `validatePasskeysCertAvailable`

- If `passkeys.enabled: true` and the build is a **release** build
  (gate via Gradle's `BuildType` — the rule is a no-op for debug
  builds):
  - Require a real signing-cert fingerprint to be available. The
    check is: either `KEYSTORE_PATH` env var points at an existing
    keystore **or** `generated/<slug>/build/signing.jks` exists.
  - If neither, fail with: *"Passkeys enabled but no signing keystore
    available. Passkeys require the release signing-cert fingerprint
    in assetlinks.json (per ADR-0019). Set KEYSTORE_PATH or place a
    keystore at generated/<slug>/build/signing.jks."*
  - This is a hard-validation-time prerequisite for ADR-0019's
    `finalizeAssetLinks` task, which regenerates `assetlinks.json`
    with the real fingerprint after `assembleRelease`. The two ADRs
    together guarantee that a passkey-enabled release build cannot
    ship with the `00:00:...` placeholder.

#### 4e. `validateDownloadJustification` (new, tied to F-10 §1b)

- If `webView.enableDownloads: true`, require a non-empty
  `webView.enableDownloadsJustification: String` (new optional
  field, mirroring `allowThirdPartyCookiesJustification`).
- Reuse the same "length ≥ 10, not a sentinel" rule as
  `allowThirdPartyCookiesJustification`.

### 5. ADR-0002 documentation reconciliation

ADR-0002 §"Cookie Policy" and §"WebView Hardening" must be updated
to reflect that `allowThirdPartyCookies` and `enableDownloads` are
now honoured, third-party cookies require a justification, and
downloads require a justification + origin-validating
`DownloadListener`. The doc update ships as a separate commit from
the code fix (per the audit's *"Reconcile ADR-0002's wording"*
remediation note in F-04's resolution, which ADR-0010 already
applied for `onLoadResource`).

## Test Strategy

### Unit tests — `code/app/src/test/` (JVM)

- **`CookiePolicyTest.kt`** (new): Assert
  `setAcceptThirdPartyCookies(webView, true)` is called when
  `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES=true`, and `(webView, false)`
  when `false` or absent. Use Mockito to mock `CookieManager`
  (the `open` class posture per ADR-0010).

- **`WebViewHardeningDownloadTest.kt`** (new): Assert a
  `DownloadListener` is registered iff
  `WEBVIEW_ENABLE_DOWNLOADS=true`. When `false`, assert
  `setDownloadListener` is never called. The listener body's
  origin-validation is unit-tested by feeding a non-allowlisted
  download URL and asserting no `DownloadManager` request is
  queued.

- **`PushNotificationManagerPermissionTest.kt`** (new, extends
  ADR-0016's unit-tests): Assert `requestNotificationPermission`
  stores the callback (not `null`), launches the system permission
  request via the injected `ActivityResultLauncher`, and
  `onRequestPermissionsResult` invokes the stored callback with
  the grant result. Two cases: granted → callback receives `true`;
  denied → callback receives `false`.

### Unit tests — `plugin/src/test/` (JVM)

- **`ConfigValidatorTest.kt`** (extend): Four new `@Nested` test
  classes, one per new rule, each with positive + negative cases:

  - `ValidateWildcardOriginsTest`: `*.exact-host` allowed when
    parent in `allowedOrigins`; `*` rejected; `*.*` rejected;
    `*.example.com` rejected when `example.com` not in
    `allowedOrigins`; nested `*.*.example.com` rejected.
  - `ValidatePermissionsListTest`: known shorthand accepted;
    `android.permission.CAMERA` accepted; `camra` rejected with
    actionable error; empty string rejected.
  - `ValidatePushRequirementsTest`: `enabled: true` + `notifications`
    + `web-push` accepted; `enabled: true` without `notifications` in
    `permissions` rejected; `mode: native` without
    `registrationEndpoint` rejected; `mode: native` + a GMS
    `nativeProvider` rejected.
  - `ValidatePasskeysCertAvailableTest`: `passkeys.enabled: true` +
    a real keystore at `KEYSTORE_PATH` accepted; without a keystore
    in a release buildType, rejected; in debug buildType, the rule
    is a no-op (accepted).
  - `ValidateDownloadJustificationTest`: `enableDownloads: true` +
    non-empty justification accepted; without justification
    rejected; short sentinel (`"test"`) rejected.

### Instrumentation tests — `code/app/src/androidTest/`

- **`testThirdPartyCookiesHonouredByConfig`** (new): Configure a test
  app with `allowThirdPartyCookies: true` + a justification, load a
  page that sets a third-party cookie, and assert
  `CookieManager.getAcceptThirdPartyCookies(webView)` returns
  `true`. Repeat with `false` and assert `false`.

- **`testDownloadBlockedWhenDisabled`** (new): With
  `enableDownloads: false`, click a download link, assert no
  `DownloadManager` request is queued (use the test
  `DownloadManager` shadow / shadow-`DownloadManager`).

- **`testPushPermissionGrantdDenyPaths`** (new, depends on
  ADR-0016's wire-up): Grant and deny the `POST_NOTIFICATIONS`
  system dialog, assert the
  `PushNotificationManager` callback fires with the correct grant
  result.

## Consequences

### Positive

- **F-10 (remaining) closed.** `allowThirdPartyCookies` and
  `enableDownloads` config flags now have runtime effect.
- **F-11 closed.** `CookiePolicy.applyDefaults` honours
  `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES`; the justification requirement
  makes the opt-in explicit and auditable.
- **F-17 closed.** The push permission callback flow is functional;
  the grant path fires; the map is thread-safe. ADR-0016's push
  wire-up is unblocked.
- **F-19 closed.** `ConfigValidator` catches wildcard-host broadening,
  permission typos, invalid push configs, and passkey-enabled
  releases without a signing cert — all at validation time, before
  the broken runtime path can be exercised.
- **F-28 closed in passing.** The
  `validateWildcardOrigins` rule and the `OriginAllowlist.matchesHostname`
  `startsWith("*.")` branch reconcile to a single, consistent
  wildcard behaviour.
- **No behaviour change for shipping apps.** None of the 10 configs
  sets `allowThirdPartyCookies: true`, `enableDownloads: true`, or
  `pushNotifications.enabled: true`. The fixes activate the
  documented opt-in features correctly and leave the non-opted-in
  posture intact.

### Negative

- **Two new config fields.** `webView.allowThirdPartyCookiesJustification`
  and `webView.enableDownloadsJustification` require
  `WebViewConfig` data-class updates, `AppGenerator.kt`
  inline-template updates, `settings.gradle.kts`
  `bootstrapGeneratedBuildFile` updates (dual-template sync per
  ADR-0005), `ConfigValidator` rules, and config-schema
  documentation. This is the cost of the opt-in-justification
  posture.
- **`PushNotificationManager` constructor gains a launcher parameter.**
  The `ActivityResultLauncher<String>` injection widens the
  constructor signature. The existing call site (ADR-0016's
  wire-up) passes it; JVM unit tests pass a mock launcher.
- **`validatePasskeysCertAvailable` is release-build-only.** Debug
  builds and JVM unit tests skip the rule (the no-op gate). A
  debug-build + `passkeys.enabled: true` config is permitted to
  ship with the `00:00:...` placeholder until ADR-0019's
  `finalizeAssetLinks` task regenerates `assetlinks.json` for
  release builds. ADR-0019 is the follow-up that closes the
  placeholder hole.
- **Wildcards status.** Allowing `*.example.com` wildcards is a
  new feature, not just a bug fix. Config authors can now broaden
  the allowlist by one level; the validator guards against
  over-broadening. The threat-model implications (a user-pinned
  origin gaining a subdomain-wide wildcard) are recorded in the
  ADR-0001 update as a soft guidance, not a hard rule.

## Follow-Up Work

The following are explicitly out of scope of ADR-0017 but are
tracked here so ADR-0017 readers can find the downstream work:

- **ADR-0016** — Passkey/Push/UserData runtime wiring. ADR-0017's
  F-17 fix is the prerequisite that makes ADR-0016's push wire-up
  functional. The two ADRs ship together or in sequence (ADR-0017
  first).
- **ADR-0019** — Real signing-fingerprint `assetlinks.json`
  finalisation task (F-18). ADR-0017's
  `validatePasskeysCertAvailable` rule is the validation-time guard
  that makes ADR-0019's runtime task meaningful: together they
  guarantee passkey-enabled releases cannot ship with the
  placeholder.
- **F-24 follow-up** — Replace `ConfigLoader` reflection with a typed
  `ConfigSource`. ADR-0017's `getFromAppConfigBoolean` calls go
  through the reflection path until F-24 lands.
- **F-25 follow-up** — ADR-0017's `permissionCallbacks` becomes
  `ConcurrentHashMap`, which is also the fix for F-25 (LOW). The
  audit-trail paperwork flips F-17 only in ADR-0017's commit; F-25
  is flipped in the Step-8 low-severity batch to avoid double-counting.
- **androidTest hygiene** — Repair the broken
  `compileDebugAndroidTestKotlin` errors flagged in ADR-0011's
  Follow-Up Work. Several of the new E2E tests above depend on a
  compiling androidTest source set.

## Implementation Plan

Each step is an atomic Conventional Commit. Per the session
instruction, ADR-0017 is committed **without** the code changes;
the code changes ship in a subsequent PR (which may bundle
ADR-0016's wire-up as its dependent). The plan below records the
commits that the follow-up PR will produce.

1. **This ADR** — `docs(adr): add ADR-0017 — honor config flags end-to-end and complete ConfigValidator (F-10/F-11/F-17/F-19)`.
   Status: `Accepted`. Committed now.
2. *(Deferred to follow-up PR.)*
3. **F-11 fix** — `fix(security): [SECURITY] close audit F-11 per ADR-0017 — CookiePolicy honours allowThirdPartyCookies config`.
   Touches `code/app/src/main/java/app/webview/cookie/CookiePolicy.kt`
   and adds `code/app/src/test/java/app/webview/cookie/CookiePolicyTest.kt`.
4. **F-10 (remaining) fix** — `fix(security): [SECURITY] close audit F-10 remaining per ADR-0017 — DownloadListener registration honours enableDownloads config`.
   Touches `code/app/src/main/java/app/webview/security/WebViewHardening.kt`
   and adds `code/app/src/test/java/app/webview/security/WebViewHardeningDownloadTest.kt`.
5. **F-17 fix** — `fix(security): [SECURITY] close audit F-17 per ADR-0017 — PushNotificationManager permission callback flow + thread-safe map`.
   Touches `code/app/src/main/java/app/webview/push/PushNotificationManager.kt`
   and adds `code/app/src/test/java/app/webview/push/PushNotificationManagerPermissionTest.kt`.
6. **F-19 fix** — `fix(security): [SECURITY] close audit F-19 per ADR-0017 — four new ConfigValidator rules`.
   Touches `plugin/src/main/java/app/webview/generator/config/ConfigValidator.kt`
   and extends `plugin/src/test/java/app/webview/generator/config/ConfigValidatorTest.kt`.
7. **Config schema** — `feat(config): add allowThirdPartyCookiesJustification + enableDownloadsJustification + wildcard + push nativeProvider fields per ADR-0017`.
   Touches `plugin/.../config/WebViewConfig.kt`,
   `PushNotificationsConfig.kt`, `AppGenerator.kt`,
   `settings.gradle.kts` (`bootstrapGeneratedBuildFile`).
   Dual-template sync per ADR-0005.
8. **ADR-0002 doc reconciliation** — `docs(adr): reconcile ADR-0002 cookie/download posture with ADR-0017 honoured-config behaviour`.
9. **E2E tests** — `test(security): add E2E tests for third-party-cookie/download/push-permission honoured config per ADR-0017`.
10. **Audit-trail paperwork** — `docs(security): record ADR-0017 acceptance in the security audit's status matrix`.
    Updates `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`:
    flips F-10, F-11, F-17, F-19 from `[ ]` (F-10 from `[~]` to `[x]`)
    in the Developer Checklist's Medium section, appends a
    "Fix (2026-07-28, ADR-0017)" block under each finding's
    resolution, and updates the Status Summary table (MEDIUM open
    9 → 5; the 4 closed by ADR-0017 + the F-09 closed by ADR-0016).
    F-28 (LOW) is also flipped as a side-effect of the
    `validateWildcardOrigins` rule, with the closure attributed to
    ADR-0017.

Each `fix(security): [SECURITY]` commit is verified individually by
`./gradlew :code:app:test --no-daemon` (F-11, F-10, F-17) or
`./gradlew :plugin:test --no-daemon` (F-19). A final full-gate
`./gradlew clean lint :code:app:test :plugin:test :code:app:assembleDebug --no-daemon`
closes the bundle.

## References

- ADR-0001 — Secure Lightweight Android WebView Template Apps (config schema: `allowThirdPartyCookies`, `enableDownloads`; *"If `allowThirdPartyCookies: true` is ever configured, the generator must require an explicit justification"*)
- ADR-0002 — Implementation Status and Deviations (§"Cookie Policy", §"WebView Hardening" — to be reconciled)
- ADR-0005 — Stub `build.gradle.kts` for Generated Modules (dual-template sync)
- ADR-0010 — Adopt AGP 9.3.1 + Gradle 9.6.1 + Kotlin 2.4.10 + JDK 21 (`AGP9-OPEN-CLASS`, F-02 Safe Browsing, F-07/F-32 GMS removal, F-13 log-PII posture)
- ADR-0011 — Resolve Open HIGH Audit Findings F-03/F-06/F-08 (`PasskeyManager` opt-in safe for wire-up)
- ADR-0016 — Passkey/Push/UserData Runtime Wiring (F-09) — ADR-0017's F-17 fix is its prerequisite
- ADR-0019 — Real Signing-Fingerprint `assetlinks.json` Finalization (F-18) — paired with F-19's `validatePasskeysCertAvailable`
- Security audit 2026-07-25 — `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md` (F-10, F-11, F-17, F-19, F-28, Appendix A status matrix, Developer Checklist, §"Recommended Remediation Order" step 5)
- AGENTS.md rules: *"Always use subagents to build code, but avoid parallelism with subagents"*, *"Security should always be the first consideration"*, *"Conventional Commits"*, *"`[SECURITY]` prefix for security-related changes"*.