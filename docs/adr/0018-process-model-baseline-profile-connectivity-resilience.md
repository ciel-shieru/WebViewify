# ADR-0018: Process-Model Helpers, Baseline Profile, and ConnectivityManager Resilience (F-12, F-21, F-22)

## Status

Accepted

## Date

2026-07-28

## Context

The Android 17 / GrapheneOS security audit dated 2026-07-25
(`docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`)
records three operational-resilience and hygiene findings that the
audit's §"Recommended Remediation Order" groups at **step 6** —
*"hygiene + GrapheneOS resilience + Predictive Back + baseline
profile + data extraction rules"*. F-13 (log-PII), F-14
(`dataExtractionRules`), and F-20 (Predictive Back) in the same
step-6 bucket were closed by ADR-0010; this ADR closes the
remaining three:

| ID | Title | File(s) | Status before ADR-0018 |
|----|-------|---------|------------------------|
| **F-12** | `applyDebugSettings` / `setDataDirectorySuffix` / `disableWebView` defined but never called | `WebViewHardening.kt:33-49`; `MainActivity.kt` | `[ ]` open |
| **F-21** | No `baseline-profile.txt`; no guaranteed AOT path | repo root / build files | `[ ]` open |
| **F-22** | No `ConnectivityManager` no-connectivity handling (GrapheneOS Network toggle / `ACCESS_LOCAL_NETWORK`) | runtime | `[ ]` open |

The three are bundled because they share a common failure mode:
*latent* — the runtime works in the happy path, but a
GrapheneOS-specific platform posture (JIT fully disabled for
system components by default; per-app Network permission toggle
off; non-WebView process inadvertently instantiated in the future)
exposes the gap. none affects a shipping app today, but all three
undermine the project's GrapheneOS-first goal documented in AGENTS.md
and ADR-0001.

### Current state

#### F-12 — `applyDebugSettings` / `setDataDirectorySuffix` / `disableWebView` never called

`code/app/src/main/java/app/webview/security/WebViewHardening.kt`
lines 33-49 define three safety helpers:

- `applyDebugSettings(webView: WebView, isDebug: Boolean)` — calls
  `WebView.setWebContentsDebuggingEnabled(isDebug)`.
- `applyDataDirectorySuffix(suffix: String)` — calls
  `WebView.setDataDirectorySuffix(suffix)`.
- `disableWebViewForNonWebViewProcess()` — calls
  `WebView.disableWebView()`.

A `grep` for the three method names in `code/app/src/main` returns
only the definitions: `MainActivity.onCreate` never calls any of
them. Per ADR-0001's process-model contract:

> *"call `setDataDirectorySuffix` in non-WebView processes,
> `WebView.disableWebView()` in non-WebView processes, WebView
> debugging debug-only."*

`setWebContentsDebuggingEnabled` defaults to `false` in release
builds, so the immediate risk is not that debugging is on in
production, but that it is **not explicitly gated** — a future code
change or a build-system regression could silently flip the
default. The other two helpers are *future-safety*: no
non-WebView process exists today (the app is single-process per
ADR-0001's *"No `sharedUserId` — Each app is single-process"*
invariant), but a future background-`Service` or
work-manager-component introduction would need them.

#### F-21 — No `baseline-profile.txt`

A `grep` for `baseline-profile` and `baseline-prof` returns zero
matches. No `androidx.benchmark:benchmark-macro-junit4` dependency
exists in `code/app/build.gradle.kts` or `gradle/libs.versions.toml`.

GrapheneOS ships with ART's JIT fully disabled for system
components and AOT everywhere (per the audit's §19 citation of the
GrapheneOS hardened-art profile). An app without a
`baseline-profile.txt` relies on the platform's
profiler-guided-compilation path, which may not run on first
launch and which is gated on the user keeping the app installed
long enough for the profile to accumulate. The result is a
slower cold start and a slower WebView first-paint for users who
uninstall/reinstall or who run on data-restore paths where the
profile is wiped.

ADR-0001's *"modern APIs, GrapheneOS JIT-disabled default"*
posture makes a baseline profile a recommended baseline for
GrapheneOS-targeted apps. The §19 checklist explicitly says:
*"Ship a `baseline-profile.txt` → profile-guided ART AOT
compilation… do not require JIT"*.

#### F-22 — No `ConnectivityManager` no-connectivity handling

The runtime never queries `ConnectivityManager` /
`registerDefaultNetworkCallback`. `MainActivity` unconditionally
loads `R.string.start_url` (per ADR-0006, by design — `startUrl`
only, no intent-data navigation), regardless of network state.
With the GrapheneOS Network toggle off — or a localhost loop
blocked by `ACCESS_LOCAL_NETWORK` enforcement at API 37 (ADR-0008's
§20 gate) — network-dependent code may spin on
`UnknownHostException`, and the offline screen
(`NATIVE_UI_OFFLINE_SCREEN`) is not driven by real connectivity
state. The result is a confusing UX (blank WebView) rather than a
graceful offline screen with a retry affordance.

ADR-0008's §20 behavioural-gate review notes that
`ACCESS_LOCAL_NETWORK` is mandatory enforcement at API 37, but
that *"none of the current configs declare it, so leave it
undeclared."* ADR-0018 codifies that decision: no
`ACCESS_LOCAL_NETWORK` declaration unless a future config
genuinely talks to LAN devices. The `ConnectivityManager` work
is upstream of the permission declaration — it is the runtime
that *would* react to localhost/unreachable paths if any config
ever needed it.

### Why these three are bundled

- F-12 and F-22 are both `MainActivity.onCreate` lifecycle additions
  (call `applyDebugSettings`; register `NetworkCallback`), and they
  share a test-harness pattern (`Robolectric` /
  `Application.onCreate` test). F-21's macrobenchmark module is a
  separate Gradle module but its baseline-profile output is
  consumed by the same `code/app` module that F-12 and F-22 touch,
  so the three land in the same coherence-check PR.
- The audit's Step-6 cluster is the natural paperwork unit —
  ADR-0010 already recorded the four Step-6 findings it closed
  (F-13/F-14/F-20 + a partial closure of F-24); ADR-0018 records
  the remaining three Step-6 findings, producing a clean
  "Step 6: 0 open" status once both ADRs are merged.

## Decision

Three atomic fix clusters, one per finding. Each is well-scoped
and tested. They ship in a single security-fix batch under the
`[SECURITY]` prefix for F-12 and F-22 (security-hygiene per AGENTS.md)
and a `build:` / `perf:` prefix for F-21 (perf/tooling, not
security), with this ADR documenting the bundle.

### 1. F-12 — Call `applyDebugSettings`; document the other two

#### 1a. Explicit debug-only WebView debugging gate

In `MainActivity.onCreate`, after the `WebView` is instantiated
(inside `AndroidView.factory` or in `onWebViewReady` — pick the
latter for symmetry with the other hardening calls), add:

```kotlin
WebViewHardening.applyDebugSettings(webView, BuildConfig.DEBUG)
```

This enforces *"debugging enabled only for debug builds"* explicitly
rather than relying on the `WebView` default. The post-call state
is deterministic and verifiable. A `release` build with this call
emits `setWebContentsDebuggingEnabled(false)`; a `debug` build
emits `true`.

`BuildConfig.DEBUG` is the AGP-generated constant (`code/app/build.gradle.kts`
`buildTypes { debug { ... } release { ... } }`), so the gate is
evaluated at compile time and the unused branch is dead-code-eliminated
by R8 in release (per ADR-0001's `isMinifyEnabled=true` release
posture, confirmed by ADR-0010).

#### 1b. Keep `disableWebViewForNonWebViewProcess` / `applyDataDirectorySuffix` as documented safety helpers

Per ADR-0001's process-model contract, these two helpers are
future-safety for a multi-process component (a background-`Service`,
a work-manager `WorkRequest`, a `JobIntentService`). No such
component exists today and none is planned in ADR-0001's feature
contract. The decision is:

- **Keep both helpers** as `public` `@JvmStatic` functions in
  `WebViewHardening`'s companion object, documented as
  *"call from `Application.onCreate` in non-WebView processes if a
  future component introduces one"*.
- **Do not call them today** — calling them from a single-process
  app's `Application.onCreate` would be a no-op (the single process
  *is* the WebView process), and adding an unused call invites a
  future misuse (e.g. calling `disableWebView()` in the
  WebView-process `Application.onCreate` by mistake, which would
  break the WebView entirely).
- If a future ADR introduces a second process **and** does not call
  one of these helpers, that is a bug in the future ADR, not a
  residual F-12 gap — F-12's scope is *"the helpers exist but are
  not documented / not gated correctly"*, not *"all future
  processes must use them"*.

This is the *"middling path"* the audit offered: not the minimal
delete (lose the future-safety) and not the eager call (no-op today,
invites misuse). The decision is documented in ADR-0002's
§"Process Model" block (doc-only refresh).

#### 1c. `WebViewDebuggingTest` guard

Add `code/app/src/test/java/app/webview/security/WebViewDebuggingTest.kt`
(JVM, Robolectric) asserting:

- In `BuildConfig.DEBUG=true`, `applyDebugSettings` calls
  `setWebContentsDebuggingEnabled(true)`.
- In `BuildConfig.DEBUG=false`, `applyDebugSettings` calls
  `setWebContentsDebuggingEnabled(false)`.

This is a release-posture guard analogous to ADR-0010's
`ManifestSecurityTest` assertions. A `connectedAndroidTest`
variant can also assert `WebView.setWebContentsDebuggingEnabled`
returns `false` on a release build, but the JVM test is the CI
gate.

### 2. F-21 — Baseline profile module + `baseline-prof.txt`

Introduce a `:baselineprofile` Gradle module and a
`baseline-prof.txt` shipped in `code/app/src/main/`. The Mac-OS
`Concept` is:

#### 2a. `:baselineprofile` macrobenchmark module

- New Gradle module `:baselineprofile` under the repo root, with
  `com.android.test` plugin (per the `androidx.benchmark`
  macrobenchmark Gradle setup). It is *not* a shipped module — it
  is a CI-only test module that produces `baseline-prof.txt`.
- `plugin/.../AppGenerator.kt` and `settings.gradle.kts`'s
  `bootstrapGeneratedBuildFile` **do not** get a `:baselineprofile`
  reference per generated module — the baseline profile is
  generated once for the template (`code/app`) and reused by all
  generated apps, because all generated apps share the same
  `MainActivity` class hierarchy and the same WebView first-paint
  path. (If a future config materially diverges in startup path —
  e.g., a different launcher activity — a per-config baseline
  profile module would be needed; out of scope here.)
- Module depends on `androidx.benchmark:benchmark-macro-junit4`
  (latest stable, per AGENTS.md; pin with SHA-256 in
  `gradle/libs.versions.toml`).
- The macrobenchmark test class targets `MainActivity` cold
  startup (`StartupBenchmark.kt`) and WebView first-contentful-paint
  (`WebViewFirstPaintBenchmark.kt`), each running on a `debug`
  build of `:code:app`.

#### 2b. `baseline-prof.txt` consumption

- The macrobenchmark module produces `baseline-prof.txt` in its
  build output. The Gradle `baselineProfile` provider on
  `:code:app`'s release `buildType` consumes the module's output
  and embeds the profile in the release APK / AAB.
- The produced `baseline-prof.txt` is checked into
  `code/app/src/main/baseline-prof.txt` (AGP's expected location)
  so the profile is deterministically present without re-running
  the benchmark on every build. The macrobenchmark CI job
  refreshes the checked-in profile on a quarterly cadence or on
  explicit `./gradlew :baselineprofile:generateBaselineProfile`.
- ADR-0001's *"GrapheneOS JIT-disabled default"* posture is now
  met: the release build carries an AOT profile, so cold start
  does not depend on JIT or on the user keeping the app long
  enough for profiler-guided compilation to accumulate.

#### 2c. CI integration

- The macrobenchmark CI job is a separate `job` in
  `.github/workflows/build.yaml` (per AGENTS.md's SHA-pinning rule,
  the AndroidX benchmark version is pinned in the catalog). It
  runs on an API-37 emulator (the same image used for E2E; see
  ADR-0008's toolchain pin). The job is *not* in the fast-path CI
  gate (`lint` → `assembleDebug` → `test`) — it is a nightly or
  on-tag job, because macrobenchmarks are slow and produce
  non-deterministic timings.
- The `assembleRelease` CI step consumes the checked-in
  `baseline-prof.txt`; the macrobenchmark job refreshes it.

### 3. F-22 — `ConnectivityManager` `NetworkCallback` + offline-screen wiring

#### 3a. Register `registerDefaultNetworkCallback` in `MainActivity.onCreate`

```kotlin
private val connectivityManager by lazy {
    getSystemService(ConnectivityManager::class.java)
}
private var isOnline: Boolean = true

override fun onCreate(savedInstanceState: Bundle?) {
    // ... existing onCreate content ...
    connectivityManager.registerDefaultNetworkCallback(object : NetworkCallback() {
        override fun onAvailable(network: Network) { updateConnectivity(true) }
        override fun onLost(network: Network) { updateConnectivity(false) }
        override fun onUnavailable() { updateConnectivity(false) }
    })
    isOnline = connectivityManager.activeNetwork != null
}

private fun updateConnectivity(online: Boolean) {
    isOnline = online
    runOnUiThread { reflectOfflineState() }
}
```

The callback fires on the background thread `ConnectivityManager`
dispatches to; `updateConnectivity` hops to the UI thread via
`runOnUiThread` to mutate the Compose state. The Compose state
flow is the existing `NATIVE_UI_OFFLINE_SCREEN` flag (closed by
ADR-0010's Compose layout work) — ADR-0018 binds it to *real*
connectivity rather than a hard-coded `false` initial state.

#### 3b. Suppress load attempts while offline

In `MainActivity.loadStartUrl()` (to be named per F-30's rename,
but for now `handleIntent`'s effective behaviour), guard the
`webView.loadUrl` call:

```kotlin
private fun loadStartUrl() {
    if (!isOnline) {
        reflectOfflineState()   // show offline screen with retry
        return
    }
    webView.loadUrl(getString(R.string.start_url))
}
```

The offline screen already exists and shows a "No network" message
+ retry button (per ADR-0010's layout work); ADR-0018 binds the
retry button to a `loadStartUrl()` re-attempt, driven by
`isOnline` (the retry succeeds when `onAvailable` has fired).

#### 3c. Don't crash on `UnknownHostException`

`HardenedWebViewClient.onReceivedError` (or the modern
`onReceivedHttpError`) already surfaces a snackbar per ADR-0010's
work. ADR-0018 adds explicit handling: when the error is a
network-unavailable class (`UnknownHostException`,
`SocketTimeoutException`), call `updateConnectivity(false)` and
show the offline screen instead of letting the WebView display the
system "ERR_INTERNET_DISCONNECTED" page (which is unstyled and
breaks the app's Compose `NativeUi` theming contract).

#### 3d. `ACCESS_LOCAL_NETWORK` declaration — none

ADR-0008's §20 behavioural-gate review confirms that
`ACCESS_LOCAL_NETWORK` is mandatory enforcement at API 37, but
*none of the 10 current configs* declares it because none talks to
LAN devices. ADR-0018 codifies that decision: **no
`ACCESS_LOCAL_NETWORK` declaration** in the template or generated
manifests unless a future config's `allowedOrigins` includes a
loopback / RFC-1918 host. A future ADR would be required to
introduce it (with a `ConfigValidator` rule that rejects
loopback-origins configs without the permission). Out of scope
here.

## Test Strategy

### Unit tests — `code/app/src/test/` (JVM, Robolectric)

- **`WebViewDebuggingTest.kt`** (new): per F-12 §1c above.

- **`ConnectivityManagerTest.kt`** (new, Robolectric): Assert
  `registerDefaultNetworkCallback` is called in `onCreate`,
  `onAvailable` flips `isOnline=true`, `onLost` flips
  `isOnline=false`, and a `loadStartUrl()` call while `offline`
  does not invoke `webView.loadUrl` (mock the `WebView` and assert
  `loadUrl` was not called). Robolectric provides a
  `ShadowConnectivityManager` for the network-state simulation.

- **`OfflineScreenStateTest.kt`** (new, Robolectric): Assert the
  Compose `NATIVE_UI_OFFLINE_SCREEN` reflects `isOnline`:
  offline → offline screen renders; online → normal WebView renders.

### Macrobenchmark module — `:baselineprofile`

- The module's own `StartupBenchmark.kt` and
  `WebViewFirstPaintBenchmark.kt` are JUnit tests that fail if
  the macrobenchmark framework cannot measure the startup. They
  are not correctness tests; they are profile generators that
  happen to be shaped as tests (per the
  `androidx.benchmark` convention).
- A `BaselineProfileGenerator.kt` (entry point for
  `./gradlew :baselineprofile:generateBaselineProfile`) produces
  `baseline-prof.txt` and writes it to
  `code/app/src/main/baseline-prof.txt`. CI verification: the
  file exists, is non-empty, and contains expected class entries
  (`Lapp/webview/runtime/MainActivity;`).

### Instrumentation tests — `code/app/src/androidTest/`

- **`testOfflineScreenRendersWhenNetworkLost`** (new): Toggle
  airplane mode via `adb`, assert the offline screen renders, tap
  the retry button, assert it is disabled while still offline.

- **`testLoadRecoversWhenNetworkReturns`** (new): Toggle airplane
  mode off, assert `loadStartUrl()` re-fires and the WebView
  loads `start_url`.

- **`testReleaseBuildHasBaselineProfile`** (new, runs on a
  release build of `:code:app`): Assert the APK contains
  `baseline-prof.txt` (via `aapt2 dump badging` or
  `AssetManager.list`). Skipped on debug builds (the profile is
  release-only).

## Consequences

### Positive

- **F-12 closed.** WebView debugging is explicitly gated to debug
  builds; the release posture is verifiable in CI via
  `WebViewDebuggingTest`. The two unused helpers are documented
  future-safety rather than silently unused.
- **F-21 closed.** Release builds carry a baseline profile; cold
  start and WebView first-paint no longer depend on JIT (GrapheneOS
  ships JIT disabled for system components) or on
  profiler-guided-compilation luck. First-launch UX is
  deterministic.
- **F-22 closed.** The runtime gracefully degrades when the
  GrapheneOS Network toggle is off or when
  `ACCESS_LOCAL_NETWORK` enforcement blocks a loopback; the
  offline screen is driven by real connectivity state, with a
  retry affordance.
- **No behaviour change for shipping apps in the happy path.** All
  three fixes activate only when the platform posture degrades
  (JIT disabled, network unavailable) or when a release build runs.
  The default `isOnline=true` and the default debug-gated
  debugging posture preserve today's UX.

### Negative

- **New Gradle module `:baselineprofile`.** Adds a `com.android.test`
  module + `benchmark-macro-junit4` dependency + a new CI job
  (nightly, not fast-path). The repo's Gradle settings file picks
  up the new module via `include(":baselineprofile")`, which is a
  one-line addition but a maintenance surface (e.g., must keep the
  benchmark module on the same Kotlin / AGP versions as the
  template per ADR-0010).
- **`NetworkCallback` lifecycle.** The callback must be
  unregistered in `MainActivity.onDestroy` to avoid leaking the
  callback beyond the activity's lifetime. The `ConnectivityManager`
  registration + unregistration pair widens the activity's
  lifecycle surface by two lines.
- **`BuildConfig.DEBUG` reference in `MainActivity`.** A new
  import + reference. The reference is compile-time-evaluated, so
  it is zero-runtime-cost, but it widens the import surface.
- **Baseline profile determinism.** The checked-in
  `baseline-prof.txt` can drift from the actual startup path if
  `MainActivity` changes materially without a profile refresh. The
  quarterly-refresh CI job is the mitigation; a strict alternative
  is to fail the release build if the checked-in profile's class
  list does not include all classes referenced in the startup path
  (out of scope — a future ADR if needed).
- **`ACCESS_LOCAL_NETWORK` intentionally undeclared.** ADR-0018
  documents that no current config needs it, but a future config
  with loopback origins would require both the permission
  declaration *and* a `ConnectivityManager bindProcessToNetwork`
  path. A future ADR would handle that; today's posture is the
  minimal-permissions one per ADR-0001.

## Follow-Up Work

The following are explicitly out of scope of ADR-0018 but are
tracked here so ADR-0018 readers can find the downstream work:

- **F-30 / F-31 follow-up** (Step-8 low-severity batch) — Rename
  `handleIntent(intent)` to `loadStartUrl()` (F-30) and resolve
  the `onSaveInstanceState` / `onRestoreInstanceState` half-wired
  state (F-31). ADR-0018's `loadStartUrl()` references the future
  name; the rename can either land first (in Step-8) or ADR-0018's
  code can use the current `handleIntent` name until F-30 lands.
  Prefer landing F-30 first for name stability.
- **`ACCESS_LOCAL_NETWORK` future ADR.** If a future config
  introduces loopback / RFC-1918 origins, a new ADR declares the
  permission, adds a `ConfigValidator` rule rejecting
  loopback-origins configs without the permission, and adds a
  `bindProcessToNetwork` path so the WebView's network requests
  go over the LAN (not the default internet path).
- **Per-config baseline profile.** If a future config's launcher
  activity or startup path diverges from `code/app`'s
  `MainActivity`, the macrobenchmark module must produce a
  per-config `baseline-prof.txt`, and the
  `AppGenerator.kt`/`settings.gradle.kts` templates must embed it.
  Out of scope today.
- **`StrictMode` (F-29 follow-up, Step-8 batch).** ADR-0018's
  `NetworkCallback` registration is a candidate for a
  `detectNetwork` `StrictMode` assertion in CI debug builds; the
  Step-8 batch enables `StrictMode` per F-29 and can add the
  network assertion.

## Implementation Plan

Each step is an atomic Conventional Commit. Per the session
instruction, ADR-0018 is committed **without** the code changes;
the code changes ship in a subsequent PR. The plan below records
the commits that the follow-up PR will produce.

1. **This ADR** — `docs(adr): add ADR-0018 — process-model helpers, baseline profile, ConnectivityManager resilience (F-12/F-21/F-22)`.
   Status: `Accepted`. Committed now.
2. *(Deferred to follow-up PR.)*
3. **F-12 fix** — `fix(security): [SECURITY] close audit F-12 per ADR-0018 — applyDebugSettings gate + documented process-model helpers`.
   Touches `code/app/src/main/java/app/webview/runtime/MainActivity.kt`,
   `code/app/src/main/java/app/webview/security/WebViewHardening.kt`
   (doc comments only on the two kept helpers),
   and adds `code/app/src/test/java/app/webview/security/WebViewDebuggingTest.kt`.
4. **F-21 module** — `build: add :baselineprofile macrobenchmark module per ADR-0018 (F-21)`.
   New module `:baselineprofile`, `gradle/libs.versions.toml`
   `androidx-benchmark` pin with SHA-256,
   `settings.gradle.kts` `include(":baselineprofile")`,
   `code/app/build.gradle.kts` `baselineProfile` provider.
5. **F-21 profile** — `perf: generate and check in baseline-prof.txt per ADR-0018 (F-21)`.
   `code/app/src/main/baseline-prof.txt` produced by
   `./gradlew :baselineprofile:generateBaselineProfile`.
6. **F-22 fix** — `fix(security): [SECURITY] close audit F-22 per ADR-0018 — ConnectivityManager NetworkCallback + offline-screen wiring`.
   Touches `code/app/src/main/java/app/webview/runtime/MainActivity.kt`
   and adds `code/app/src/test/java/app/webview/runtime/ConnectivityManagerTest.kt`
   + `OfflineScreenStateTest.kt`.
7. **E2E tests** — `test(security): add offline-screen E2E tests + release-baseline-profile assertion per ADR-0018`.
8. **ADR-0002 doc refresh** — `docs(adr): record process-model helper documentation in ADR-0002 §"Process Model" per ADR-0018`.
9. **CI integration** — `ci: add macrobenchmark nightly job + baseline-profile refresh per ADR-0018`.
   Touches `.github/workflows/build.yaml`.
10. **Audit-trail paperwork** — `docs(security): record ADR-0018 acceptance in the security audit's status matrix`.
    Updates `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`:
    flips F-12, F-21, F-22 from `[ ]` to `[x]` in the Developer
    Checklist's Medium section, appends a "Fix (2026-07-28,
    ADR-0018)" block under each finding's resolution, and updates
    the Status Summary table (MEDIUM open 5 → 2; the 2 remaining
    are F-09 closed by ADR-0016 + F-17/F-19 closed by ADR-0017 —
    or 0 if ADR-0016/0017's batches close in the same PR).

Each `fix(security): [SECURITY]` commit is verified individually by
`./gradlew :code:app:test --no-daemon` (F-12, F-22). The macrobenchmark
module is verified by `./gradlew :baselineprofile:assembleDebug`
(a smoke compile — full profile generation runs in the nightly CI job).
A final full-gate
`./gradlew clean lint :code:app:test :plugin:test :code:app:assembleDebug --no-daemon`
closes the bundle.

## References

- ADR-0001 — Secure Lightweight Android WebView Template Apps (process-model contract: `setDataDirectorySuffix` / `disableWebView` / debug-only debugging; *"modern APIs, GrapheneOS JIT-disabled default"*)
- ADR-0002 — Implementation Status and Deviations (§"Process Model" — to be refreshed)
- ADR-0006 — Remove Custom Tabs, Deep Links, and Connection-Containment Audit (`handleIntent` loads `start_url` only; ADR-0018's `loadStartUrl()` references this contract)
- ADR-0008 — Adopt Android 17 (API 37) as the Baseline Target (§20 `ACCESS_LOCAL_NETWORK` mandatory enforcement; §19 conservative memory limits)
- ADR-0010 — Adopt AGP 9.3.1 + Gradle 9.6.1 + Kotlin 2.4.10 + JDK 21 (closed F-13/F-14/F-20 + partial F-24 from the Step-6 cluster; `AGP9-OPEN-CLASS` for Mockito)
- ADR-0013 — minSdk Rollback, Branding, and Snackbar Architecture (offline-screen Compose layout — ADR-0018 binds it to real connectivity)
- Security audit 2026-07-25 — `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md` (F-12, F-21, F-22, Appendix A §18/§19 status matrix rows, Developer Checklist, §"Recommended Remediation Order" step 6)
- AndroidX benchmark macrobenchmark setup — <https://developer.android.com/topic/performance/baselineprofiles/overview>
- Android `ConnectivityManager.registerDefaultNetworkCallback` — <https://developer.android.com/reference/android/net/ConnectivityManager#registerDefaultNetworkCallback(android.net.ConnectivityManager.NetworkCallback)>
- AGENTS.md rules: *"Always pin all software versions, including adding digests/hashes"*, *"Always use subagents to build code, but avoid parallelism with subagents"*, *"Security should always be the first consideration"*, *"Conventional Commits"*, *"`[SECURITY]` prefix for security-related changes"*.