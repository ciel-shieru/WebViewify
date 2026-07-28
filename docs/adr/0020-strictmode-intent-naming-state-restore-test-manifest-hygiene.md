# ADR-0020: StrictMode, Intent Naming, State Restore, and Test-Only Manifest Hygiene (F-27, F-29, F-30, F-31)

## Status

Accepted

## Date

2026-07-29

## Context

The Android 17 / GrapheneOS security audit dated 2026-07-25
(`docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`)
records four LOW-severity findings that the audit's
§"Recommended Remediation Order" groups at **step 8** —
*"low-severity cleanup"*. These are the remaining open LOW
findings in the F-27 through F-31 range:

| ID | Title | File(s) | Status before ADR-0020 |
|----|-------|---------|------------------------|
| **F-27** | `androidTest` manifest declares `QUERY_ALL_PACKAGES`/`DUMP` (test-only, acceptable) | `code/app/src/androidTest/AndroidManifest.xml:6-7` | `[ ]` open |
| **F-29** | No `StrictMode` (`detectActivityStarts`/`detectNonSdkApiUsage`) in CI/emulator runs | not present | `[ ]` open |
| **F-30** | `handleIntent(intent)` ignores its `Intent` argument, always loads `start_url` (misnamed) | `MainActivity.kt:358-367` | `[ ]` open |
| **F-31** | `onSaveInstanceState` calls `saveState` but `onRestoreInstanceState` is a no-op (state restore incomplete) | `MainActivity.kt:320-327` | `[ ]` open |

No finding in this bundle is a security vulnerability. All four are
code-hygiene, naming-clarity, and developer-experience issues that
undermine the project's maintainability and the audit's
"zero open LOW findings" closure target.

### Current state

#### F-27 — `androidTest` manifest `QUERY_ALL_PACKAGES`/`DUMP`

`code/app/src/androidTest/AndroidManifest.xml` declares
`QUERY_ALL_PACKAGES` (line 6) and `DUMP` (line 7), along with
instrumentation-test permissions (`RECEIVE_BOOT_COMPLETED`,
`CAMERA`, `RECORD_AUDIO`, `ACCESS_FINE_LOCATION`,
`POST_NOTIFICATIONS`). These are needed by the instrumentation test
suite (e.g., `ManifestSecurityTest` queries installed apps; E2E
tests exercise permission-request flows). The merged production
manifest does not include these permissions — the androidTest
manifest merges only into the test APK, not the main APK.

The audit's resolution: *"Acceptable for the instrumentation test
APK (not shipped). Add a comment in the test manifest stating these
are test-only and a `verify-connection-containment.sh` assertion
that the production (merged main) manifest contains neither
`QUERY_ALL_PACKAGES` nor `DUMP`."*

Neither the comment nor the assertion has been added.

#### F-29 — No `StrictMode` in CI/emulator runs

No `StrictMode` configuration exists in debug builds. The
checklist's §24/§34 calls for `detectActivityStarts`,
`detectNonSdkApiUsage`, and `detectCustomSlowCalls` as release-gate
hygiene. Without `StrictMode`, debug builds can silently exercise
non-SDK APIs, perform disk/Network I/O on the main thread, or leak
context references without emitting any warning.

The audit's resolution: *"Enable `StrictMode` in
`Application.onCreate` for `debuggable` builds with penalty-log
+ dropbox. Add `detectNonSdkApiUsage` once F-24's reflection is
retained (it won't be after F-24). Gate behind `BuildConfig.DEBUG`."*

F-24's reflection-based `ConfigLoader` is partially mitigated
(ADR-0010) and will be fully removed in the follow-up ADR-0010
trace (the `ConfigSource` inject refactor). The `StrictMode`
enabling is independent of F-24's completion — it is valuable even
without `detectNonSdkApiUsage`, because the other policies
(disk-read, disk-write, network, custom-slow-calls,
activity-starts) are useful today.

#### F-30 — `handleIntent(intent)` ignores its `Intent` argument

`MainActivity.handleIntent(intent: Intent)` (line 358) takes an
`Intent` parameter and calls `resources.getString(R.string.start_url)`
then `loadUrl(startUrl)`. The `intent` parameter is **unused**. This
is the correct ADR-0006 behavior (ignore `intent.data`, always load
`start_url`), but the method name implies intent-driven routing.

The audit's resolution: *"Rename to `loadStartUrl()` and drop the
unused parameter, or keep the signature but add
`@Suppress("UNUSED_PARAMETER")` + a comment referencing ADR-0006."*

**Current state update (post-ADR-0018):** The `loadStartUrl()`
method already exists (line 369, introduced by ADR-0018's F-22
connectivity-wiring work) and is the primary load path for the
offline-screen retry and the `updateConnectivity(true)` on-connect
path. The `handleIntent()` method still exists with its unused
parameter and is called from a single location — the
`onWebViewReady` callback (line 178). The two methods —
`handleIntent()` and `loadStartUrl()` — are functionally identical
(both load `R.string.start_url` and guard on `isOnline.value`),
making `handleIntent()` redundant.

#### F-31 — `onSaveInstanceState` saves but `onRestoreInstanceState` restores nothing

`MainActivity.onSaveInstanceState(outState: Bundle)`
(line 320-323) calls `webViewClient?.saveState(outState)`, writing
WebView scroll position, history, and form-data state into the
`Bundle`. `onRestoreInstanceState(savedInstanceState: Bundle)`
(line 325-327) calls `super.onRestoreInstanceState(savedInstanceState)`
but **does not** restore the WebView state from the saved Bundle,
so any state saved is permanently discarded.

The audit's resolution: *"Either call `webView.restoreState(savedInstanceState)` in
`onRestoreInstanceState`/`onCreate` (if `savedInstanceState != null`), or remove the
`saveState` call (let the WebView rebuild from `start_url`). Pick one; the current
half-implementation wastes work."*

**Current state update (post-ADR-0018):** `MainActivity` now carries
a `webViewState: Bundle` field (line 68) that is passed into the
Compose `WebViewComposeContent` composable. The
`onSaveInstanceState`/`onRestoreInstanceState` pair still exists in
its original half-implemented state, separate from the Compose-era
`webViewState` field. The `webViewState` Bundle is not wired to
`onSaveInstanceState`/`onRestoreInstanceState`; it is simply
passed through to `AndroidView`'s factory where it could be used
with `webView.restoreState()` — but no such call exists.

### Why these four are bundled

- F-30 and F-31 are both `MainActivity` lifecycle cleanup — the
  same file, the same class, adjacent code blocks. Renaming
  `handleIntent` and fixing state restore are naturally part of the
  same PR.
- F-29 (`StrictMode`) is a build-config/debug-build addition that
  benefits from the same code-review pass where F-30's rename and
  F-31's state-restore fix are vetted: it touches the debug-build
  posture, which the `handleIntent`/`loadStartUrl` rename also
  concerns (dead-code cleanliness, debug-vs-release posture).
- F-27 is a one-line manifest comment plus a
  `verify-connection-containment.sh` assertion — light enough to
  ride along with the other three, and it shares the CI-assertion
  pattern with F-29's `StrictMode` debug-gating strategy.
- The audit's Step-8 cluster is the natural paperwork unit: after
  this ADR, the LOW row in the Status Summary goes from 5→4 (F-24
  remains partially open; it is not in scope). Combined with a
  future ADR closing F-24, the audit achieves "0 open LOW" status.

## Decision

Four atomic fix clusters, one per finding. Each is well-scoped and
low-risk. They ship in a single low-hygiene PR under `chore:` and
`fix:` prefixes, with this ADR documenting the bundle.

### 1. F-27 — Test-manifest comment + production-manifest assertion

#### 1a. Add explanatory comment to the test manifest

To `code/app/src/androidTest/AndroidManifest.xml`, add an XML
comment before the block of test-only permissions:

```xml
<!--
  =====================================================================
  TEST-ONLY PERMISSIONS. These permissions are merged INTO THE TEST
  APK ONLY, never into the production (release) APK. They exist to
  enable instrumentation tests (ManifestSecurityTest,
  NavigationSecurityTest, PermissionRequestTest, etc.) to exercise
  permission-request flows without the target app declaring them.
  =====================================================================
-->
```

#### 1b. Assert production manifest does not contain test permissions

Extend `scripts/ci/verify-connection-containment.sh` with a block
that verifies the production manifest (the template manifest plus
every generated manifest) does **not** contain `QUERY_ALL_PACKAGES`
or `DUMP`:

```sh
echo "=== Checking production manifests for test-only permissions (F-27) ==="
for manifest in \
    "$PROJECT_ROOT/code/app/src/main/AndroidManifest.xml" \
    "$PROJECT_ROOT"/generated/*/src/main/AndroidManifest.xml; do
    [ -f "$manifest" ] || continue
    APP_NAME=$(basename "$(dirname "$(dirname "$manifest")")")
    if rg 'QUERY_ALL_PACKAGES' "$manifest" >/dev/null 2>&1; then
        ERRORS="${ERRORS}\n[$APP_NAME] Production manifest contains QUERY_ALL_PACKAGES (test-only permission leaked)"
        FAILED=1
    fi
    if rg 'permission\.DUMP' "$manifest" >/dev/null 2>&1; then
        ERRORS="${ERRORS}\n[$APP_NAME] Production manifest contains DUMP permission (test-only permission leaked)"
        FAILED=1
    fi
done
```

The assertion is a negative check: if a future someone accidentally
copies the test manifest's permissions into a production manifest
or a generated manifest, the CI gate catches it.

#### 1c. NARROW `QUERY_ALL_PACKAGES` (optional)

The audit noted: *"Optionally narrow `QUERY_ALL_PACKAGES` to
`<queries>` for specific packages if the tests only inspect a known
set."* The current test suite (`ManifestSecurityTest`,
`NavigationSecurityTest`, `DataIsolationTest`) does not enumerate
installed packages beyond checking the target app's own merged
manifest. The `QUERY_ALL_PACKAGES` permission in the test manifest
is a historical artifact from when the test suite used to verify
package-visibility against other installed apps. Since that test
path was removed, the permission is technically unnecessary but
harmless (it exists only in the test APK). The decision: **retain
`QUERY_ALL_PACKAGES` in the test manifest for now**, with the
comment from §1a, because removing it risks breaking an E2E test
that implicitly relies on it without documenting that reliance. A
future PR that audits E2E-test permissions can remove it after
adding a justification.

### 2. F-29 — `StrictMode` for debug builds

#### 2a. `StrictMode` configuration in `Application.onCreate`

`MainActivity` is a `ComponentActivity`, not an `Application`. The
correct place for `StrictMode` is the top of the process lifecycle.
The app has no custom `Application` subclass today (the manifest
declares `android:name=""` or omits it, using the platform
default). The decision is to **not** introduce an `Application`
subclass solely for `StrictMode`, because:

- The app's security model is single-process, single-activity, so
  `MainActivity.onCreate` is effectively the process-entry point.
- An `Application` subclass introduces a new class, a new test
  surface (Robolectric `Application` tests), and a manifest
  attribute — all for an 8-line `StrictMode` configuration.
- `MainActivity.onCreate` is the existing hardening call site
  (F-12's `applyDebugSettings`, F-22's
  `registerConnectivityCallback`, F-09's `wireOptInManagers`)
  and the correct gate for `BuildConfig.DEBUG`-scoped code.

The `StrictMode` policy is added in `MainActivity.onCreate` before
`super.onCreate(savedInstanceState)`:

```kotlin
if (BuildConfig.DEBUG) {
    StrictMode.setThreadPolicy(ThreadPolicy.Builder()
        .detectDiskReads()
        .detectDiskWrites()
        .detectNetwork()
        .penaltyLog()
        .penaltyDropbox()
        .build())
    StrictMode.setVmPolicy(VmPolicy.Builder()
        .detectLeakedClosableObjects()
        .detectLeakedCursors()
        .penaltyLog()
        .penaltyDropbox()
        .build())
}
```

The `detectNetwork()` policy is deliberately included: the
`ConnectivityManager.NetworkCallback` (F-22/ADR-0018) and
`WebView` network requests run on background threads, so the
`detectNetwork` policy validates that all HTTP traffic is
off-the-main-thread. If a future regression puts network traffic
on the main thread, `StrictMode` catches it with log output in
CI's `logcat`.

#### 2b. `detectNonSdkApiUsage` — deferred

The `penaltyNonSdkApiUsage()` method requires the
`StrictModeApi` class (API 28+) and a system-level
`hiddenapi-lightgrey-max-sdk.txt` file. Per the audit's resolution,
it should be added *"once F-24's reflection is retained (it won't
be after F-24)."* Since F-24's `ConfigLoader` reflection layer
will be removed in a future ADR-0010 follow-up, `detectNonSdkApiUsage`
is **deferred** until after F-24's removal (there is nothing to
detect). After F-24's reflection is gone, the app has no
non-SDK-API callers, so `detectNonSdkApiUsage` becomes a
regression guard rather than a diagnostic — it will be added in
the same ADR that removes `ConfigLoader`.

#### 2c. `detectActivityStarts` — deferred

`detectActivityStarts()` (API 28+) is part of
`StrictMode.customSlowCalls` via `addCustomSlowCaller`. The audit's
§34 reference to `detectActivityStarts` is a release-gate
hardening check. The current codebase has no `startActivity` calls
beyond the three implicit-intent external-scheme handlers
(`mailto:`, `tel:`, `sms:` in `OriginAllowlist.handleExternalScheme`),
which are already guarded by a `ResolveInfo`/`resolveActivity`
precheck (F-26/ADR-0010). The `detectActivityStarts` assertion
is **deferred** as a CI-only release-gate: it can be added in a
`scripts/ci/verify-release-gate.sh` script at release time,
independent of the debug-build `StrictMode` configuration.

#### 2d. CI logcat validation

In CI debug builds, the `penaltyLog()` output goes to `logcat`.
A new CI smoke-test in `scripts/ci/test-unit.sh` or the existing
`.github/workflows/build.yaml` fast-path can assert that the
`assembleDebug` build's logcat contains no `StrictMode` violations
after the test suite finishes. The pattern:

```sh
adb logcat -d | rg 'StrictMode' | grep -v 'penaltyLog\|penaltyDropbox'
```

If any `StrictMode` violation messages appear (beyond the
setup-messages from `penaltyLog()`/`penaltyDropbox()` themselves),
the script exits non-zero. This is a best-effort gate: the CI
Emulator's `logcat` buffer may contain messages from prior test
runs, so the assertion is advisory, not blocking.

### 3. F-30 — Rename `handleIntent` to `loadStartUrl` (consolidate)

#### 3a. Eliminate `handleIntent`, consolidate into `loadStartUrl`

The two methods — `handleIntent(intent: Intent)` (line 358) and
`loadStartUrl()` (line 369) — are functionally identical:

```kotlin
// CURRENT — handleIntent
private fun handleIntent(intent: Intent) {
    val startUrl = resources.getString(R.string.start_url)
    if (startUrl.isNotEmpty() && isOnline.value) {
        loadUrl(startUrl)
    }
}

// CURRENT — loadStartUrl
private fun loadStartUrl() {
    val startUrl = resources.getString(R.string.start_url)
    if (startUrl.isNotEmpty() && isOnline.value) {
        loadUrl(startUrl)
    }
}
```

The decision: **delete `handleIntent` entirely** and replace its
single call site (the `onWebViewReady` callback at line 178) with
`loadStartUrl()`. The single `loadStartUrl()` method subsumes both
paths, and the unused `intent` parameter is eliminated, resolving
the misnamed-method and unused-parameter issues simultaneously.

The change:
- Remove `handleIntent(intent: Intent)` method from `MainActivity`.
- Replace the `handleIntent` call in `onWebViewReady` (line 178)
  with `loadStartUrl()`.
- Remove the `import android.content.Intent` line (used only by
  `handleIntent`; no longer needed if `loadStartUrl()` is the
  sole entry point — check for other `Intent` references in the
  file first; the `pendingPushOrigin` and `pushPermissionLauncher`
  code uses `ActivityResultContracts.RequestPermission`, not
  `Intent` directly, so the import is likely removable).

#### 3b. ADR-0006 reference

ADR-0006 §2.4 (Phase-2 `loadUrlIfAllowlisted` helper) is
referenced in the audit's F-30 resolution. The `loadStartUrl()`
method already loads `start_url` from `R.string`, which is
generated from the validated `startUrl` config value. The
start-url is inherently allowlisted by construction (the config
validator enforces `startUrl in allowedOrigins`). The
`loadUrlIfAllowlisted` helper is not needed for
`loadStartUrl()` but **should** be added for any future URL
source that is not `start_url` (e.g., a retry URL, a
deep-link URL — the latter is out of scope per ADR-0006).
ADR-0020 documents that `loadStartUrl()` is the canonical entry
point and any future URL source must go through the allowlist
check.

#### 3c. The `import android.content.Intent`

Check whether the `Intent` import (line 7) is still needed after
F-30's `handleIntent` removal. If it is not, remove it. If it is
(e.g., `onCreate` reads `intent` for some purpose that predates
ADR-0006), keep it and verify usage.

#### 3d. The `bundle` parameter on `onCreate`

The `onCreate(savedInstanceState: Bundle?)` method's
`savedInstanceState` parameter is used by
`onSaveInstanceState`/`onRestoreInstanceState`. It is not used
directly in `onCreate`. A future cleanup could wire
`savedInstanceState` to the WebView restore path (F-31), but this
is out of scope for F-30.

### 4. F-31 — Restore WebView state or drop save

#### 4a. Decision: restore on `onCreate`

The `MainActivity` carries the `webViewState: Bundle` field
(line 68) which is passed into `WebViewComposeContent` and
reaches the `AndroidView.factory`. The `WebView.restoreState()`
API restores scroll position, history stack, and form-data state.
For a WebView app where the user navigates to content pages,
deep-history, and fill-out forms, restoring state on process-death
recovery is a meaningful UX improvement. The decision is to
**restore** rather than drop save.

The implementation:

1. `onSaveInstanceState`: keep the existing
   `webViewClient?.saveState(outState)` call (it uses the
   `WebViewClient` helper which wraps `WebView.saveState`).

2. `onRestoreInstanceState`: remove the no-op override. Instead,
   wire the restore in `onCreate` when `savedInstanceState !=
   null`, using the `webViewState` field that is already
   plumbed through to `WebViewComposeContent`:

   ```kotlin
   override fun onCreate(savedInstanceState: Bundle?) {
       super.onCreate(savedInstanceState)
       // ... existing onCreate content ...
       if (savedInstanceState != null) {
           webViewState.putAll(savedInstanceState)
       }
       // ... setContent block passes webViewState through ...
   }
   ```

   In `AndroidView.factory`:
   ```kotlin
   android.webkit.WebView(context).apply {
       // ... existing setup ...
       if (webViewState.size() > 0) {
           restoreState(webViewState)
       }
       // ...
   }
   ```

   The `webViewState.putAll(savedInstanceState)` copies the
   `WebViewClient.saveState` keys (typically
   `"android.webkit.WebViewState"`) into the Compose-era Bundle
   that reaches the factory. The `size() > 0` guard prevents
   stale-Bundle restores on a fresh launch.

3. The `onRestoreInstanceState` override is **deleted**. The
   activity does not need it; the `onCreate` path with
   `savedInstanceState != null` is the canonical restore path
   for a Compose-based activity, because Compose owns the
   view lifecycle and the `AndroidView` factory is the
   restoration point.

#### 4b. Edge-case: WebView instance reuse

On configuration change (rotation, locale change), the activity
is recreated. The `AndroidView.factory` creates a **new**
`WebView` instance, so `restoreState` on the new instance is
correct. The old `WebView` is GC'd by the Compose
`AndroidView` disposal path. No manual cleanup is needed.

On process death and recovery, the same path applies: new
activity, new `WebView`, `restoreState` from the `Bundle`.

On a renderer-crash recovery path (F-05/ADR-0010), the
`HardenedWebViewClient.onRenderProcessGone` calls
`view.reload()` on the **existing** `WebView` instance, so the
restore path is not triggered for renderer-recovery — correct
behavior, since the user is in the middle of a session.

## Test Strategy

### Unit tests — `code/app/src/test/` (JVM, Robolectric)

- **`StrictModeDebugTest.kt`** (new): Assert that in a
  `BuildConfig.DEBUG=true` context, `MainActivity.onCreate` sets
  both `ThreadPolicy` and `VmPolicy` (verify via reflection on
  `StrictMode`'s internal fields or via a mock
  `ApplicationInfo` that sets `debuggable=true`). In a release
  build, verify that neither policy is set.

- **`MainActivityIntentNameTest.kt`** (new, compile-check):
  Compile-time check — the class no longer has a `handleIntent`
  method; `loadStartUrl()` is the canonical loader. A unit test
  that asserts the method exists via reflection, or relies on the
  compiler to catch re-introduction of an unused method.

- **`WebViewStateRestoreTest.kt`** (new, Robolectric): Assert
  that `onCreate` with a non-null `savedInstanceState` propagates
  the Bundle into `webViewState`, and that
  `onSaveInstanceState` populates the `Bundle` with WebView state
  keys. A mock `WebView` verifies `restoreState` is called in
  the `AndroidView.factory` when `webViewState.size() > 0`.

### CI validation — `scripts/ci/`

- **F-27 assertion in `verify-connection-containment.sh`**: The
  existing `./gradlew verifyConnectionContainment` task picks up
  the script. The new production-manifest check for
  `QUERY_ALL_PACKAGES`/`DUMP` is exercised by the same CI gate.
  Run `./gradlew verifyConnectionContainment --no-daemon` in CI
  after `generateWebViewApps`.

- **F-29 logcat assertion**: A new CI step in
  `.github/workflows/build.yaml` (debug-build job only) captures
  `adb logcat` after `./gradlew connectedAndroidTest` and
  asserts no `StrictMode` violation lines.

### Instrumentation tests — `code/app/src/androidTest/`

- **`testStrictModeEnabledInDebug`** (new): On a debug build,
  assert `StrictMode.getThreadPolicy()` and
  `StrictMode.getVmPolicy()` return non-default policies (e.g.,
  `detectAll()` returns `true`). Skipped on release builds
  (expected: default policies).

- **`testStateRestoreAfterConfigChange`** (new, E2E): Rotate the
  device, assert WebView scroll position and URL history are
  preserved. This validates F-31's restore path end-to-end.

- **`testStateRestoreAfterProcessDeath`** (new, E2E): Kill the
  app process via `adb shell am force-stop`, relaunch, assert
  WebView state is restored. This is an expensive test (process
  kill + relaunch) and is run only in the slow-path CI job.

## Consequences

### Positive

- **F-27 closed.** Test-manifest permissions are documented with an
  explanatory comment. A CI assertion ensures test-only permissions
  never leak into production.
- **F-29 closed.** Debug builds run with `StrictMode` policies
  (`detectDiskReads`, `detectDiskWrites`, `detectNetwork`,
  `detectLeakedClosableObjects`, `detectLeakedCursors`) that
  catch regressions like main-thread I/O, leaked cursors, and
  context leaks. The `detectNonSdkApiUsage` policy is deferred
  to the F-24 removal ADR (no non-SDK callers to detect today).
- **F-30 closed.** `handleIntent` is eliminated; `loadStartUrl()`
  is the single, unambiguously-named loader. The unused `intent`
  parameter is removed, resolving the misleading name. The
  ADR-0006 connection-containment contract is preserved ("always
  load `start_url`, never route on `intent.data`").
- **F-31 closed.** WebView state (`saveState`/`restoreState`) is
  now a round-trip: `onSaveInstanceState` writes to the Bundle,
  `onCreate` propagates it to the `AndroidView.factory`, where
  `WebView.restoreState` restores scroll position, history, and
  form data. The no-op `onRestoreInstanceState` override is deleted.
- **Reduced code surface.** Removing `handleIntent` and the
  dead `onRestoreInstanceState` override reduces `MainActivity` by
  ~10 net lines. Removing the unused `Intent` import is a further
  cleanup win.

### Negative

- **`StrictMode` noise.** Debug builds will emit `StrictMode`
  warnings for any legitimate main-thread I/O in the activity or
  Compose lambdas. The initial rollout may surface warnings that
  require code changes (e.g., if `OriginAllowlist.getInstance`
  touches disk). The mitigation is to defer I/O to background
  threads during the F-29 rollout (a single commit in the bundle
  PR). `penaltyLog()` and `penaltyDropbox()` are non-disruptive:
  they write to logcat/dropbox but do not crash the app.
- **WebView state restoration complexity.** The
  `savedInstanceState` → `webViewState` → `AndroidView.factory`
  propagation path is a new wiring pattern in the Compose-era
  `MainActivity`. It requires understanding the Compose lifecycle
  to maintain. A comment at the `webViewState` field and in the
  factory block documents the flow.
- **CI logcat assertion is advisory.** The F-29 `StrictMode`
  violation check in CI is advisory (non-blocking) because
  emulator `logcat` buffers contain messages from prior test
  runs. A strict alternative is to capture logcat before the test
  run and diff:
  `adb logcat -c` before, `adb logcat -d` after. The initial
  rollout uses the simpler non-capturing pattern.

## Follow-Up Work

The following are explicitly out of scope of ADR-0020 but are
tracked here so ADR-0020 readers can find the downstream work:

- **F-24 full closure** (`ConfigLoader` reflection removal) — The
  ADR-0010 follow-up that injects a `ConfigSource` interface.
  After F-24's removal, `detectNonSdkApiUsage` can be added to
  the `StrictMode` VmPolicy as a regression guard.
- **`detectActivityStarts` release-gate** — A
  `scripts/ci/verify-release-gate.sh` script that enables
  `StrictMode.customSlowCalls` with `detectActivityStarts` for
  CI release-smoke tests. Independent of F-29's debug-build
  configuration.
- **F-24 fully resolved → 0 LOW open.** After ADR-0020 and the
  F-24 follow-up, the audit's Developer Checklist LOW row reads
  0/10 open, meaning the audit is fully closed (assuming the
  remaining four MEDIUM findings — F-12, F-18, F-21, F-22 — are
  also closed by ADR-0018 and ADR-0019).

## Implementation Plan

Each step is an atomic Conventional Commit. Per the session
instruction, ADR-0020 is committed **without** the code changes;
the code changes ship in a subsequent PR. The plan below records
the commits that the follow-up PR will produce.

1. **This ADR** — `docs(adr): add ADR-0020 — StrictMode, intent naming, state restore, test-manifest hygiene (F-27/F-29/F-30/F-31)`.
   Status: `Accepted`. Committed now.
2. *(Deferred to follow-up PR.)*
3. **F-27 fix** — `chore(test): close audit F-27 — test-manifest comment + production-manifest assertion for QUERY_ALL_PACKAGES/DUMP`.
   Add XML comment to `code/app/src/androidTest/AndroidManifest.xml`.
   Extend `scripts/ci/verify-connection-containment.sh` with the
   production-manifest assertions.
4. **F-29 fix** — `fix(code): close audit F-29 per ADR-0020 — StrictMode for debug builds (detectDiskReads/diskWrites/network/leakedObjects)`.
   Add `StrictMode.ThreadPolicy` and `VmPolicy` configuration in
   `MainActivity.onCreate` behind `BuildConfig.DEBUG`.
   Add `code/app/src/test/java/app/webview/runtime/StrictModeDebugTest.kt`.
5. **F-30 fix** — `refactor(code): close audit F-30 — rename handleIntent to loadStartUrl, consolidate duplicate methods per ADR-0020`.
   Delete `handleIntent(intent: Intent)` from `MainActivity`,
   replace call site in `onWebViewReady` with `loadStartUrl()`.
   Clean up unused `Intent` import if applicable.
6. **F-31 fix** — `fix(code): close audit F-31 per ADR-0020 — wire WebView state restore through savedInstanceState to AndroidView.factory`.
   Wire `onSaveInstanceState` → `webViewState` → `AndroidView.factory`
   → `WebView.restoreState`. Delete the no-op `onRestoreInstanceState`.
   Add `code/app/src/test/java/app/webview/runtime/WebViewStateRestoreTest.kt`.
7. **E2E tests** — `test(code): add StrictMode and state-restore E2E tests per ADR-0020`.
   In `code/app/src/androidTest/`:
   `testStrictModeEnabledInDebug`, `testStateRestoreAfterConfigChange`.
8. **CI integration** — `ci: add StrictMode logcat assertion per ADR-0020 (F-29)`.
   Extend `.github/workflows/build.yaml` debug-build job with
   a logcat capture + `StrictMode` violation assertion.
9. **Audit-trail paperwork** — `docs(security): record ADR-0020 acceptance in the security audit's status matrix`.
   Updates
   `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`:
   flips F-27, F-29, F-30, F-31 from `[ ]` to `[x]` in the
   Developer Checklist's Low section, appends a
   "Fix (2026-07-29, ADR-0020)" block under each finding's
   resolution, and updates the Status Summary table (LOW open
   5→1 — F-24 remains `[~]`).

Each `fix(chore):` / `fix(code):` / `refactor(code):` commit is
verified individually by `./gradlew :code:app:test --no-daemon`
(F-29, F-31) and `./gradlew verifyConnectionContainment --no-daemon`
(F-27). The rename (F-30) is a compile-only change. A final
full-gate `./gradlew clean lint :code:app:test :plugin:test
:code:app:assembleDebug --no-daemon` closes the bundle.

## References

- ADR-0001 — Secure Lightweight Android WebView Template Apps (connection-containment contract: *"always load `start_url`, never route on `intent.data`"*; no third-party SDKs; minimal permissions)
- ADR-0006 — Remove Custom Tabs, Deep Links, and Connection-Containment Audit (`handleIntent` → `loadStartUrl`; Phase-2 `loadUrlIfAllowlisted` helper reference)
- ADR-0010 — Adopt AGP 9.3.1 + Gradle 9.6.1 + Kotlin 2.4.10 + JDK 21 (closed F-13/F-14/F-20/F-23/F-26/F-32; partial F-24; F-24 follow-up trace: `ConfigSource` injection)
- ADR-0011 — Resolve Open HIGH Audit Findings F-03/F-06/F-08 (origin-allowlist context)
- ADR-0016 — Passkey/Push/UserData Runtime Wiring (F-09) — `MainActivity` lifecycle additions that F-30/F-31 interact with
- ADR-0018 — Process-Model Helpers, Baseline Profile, and ConnectivityManager Resilience (F-12/F-21/F-22) — `loadStartUrl()` naming introduced here; F-30 consolidates
- ADR-0019 — Real Signing-Fingerprint `assetlinks.json` Finalization (F-18)
- Security audit 2026-07-25 — `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md` (F-27, F-29, F-30, F-31; Appendix A §15/§19/§27/§4 status matrix rows; Developer Checklist; §"Recommended Remediation Order" step 8)
- Android `StrictMode` — <https://developer.android.com/reference/android/os/StrictMode>
- Android `WebView.saveState` / `restoreState` — <https://developer.android.com/reference/android/webkit/WebView#saveState(android.os.Bundle)>
- AGENTS.md rules: *"Always pin all software versions, including adding digests/hashes"*, *"Always use subagents to build code, but avoid parallelism with subagents"*, *"Security should always be the first consideration"*, *"Conventional Commits"*, *"`[SECURITY]` prefix for security-related changes"*.
