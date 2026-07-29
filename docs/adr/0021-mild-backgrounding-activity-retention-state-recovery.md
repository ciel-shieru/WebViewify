# ADR-0021: Mild Backgrounding — Activity Retention and Process-Death State Recovery

## Status

Accepted

## Date

2026-07-29

## Context

WebView apps are prime kill targets because Chromium's WebView process is memory-heavy (~50-200MB). When the user presses Home to leave a WebViewify app, the Activity drops to the bottom of Android's recency (LRU) stack. Opening even one other app for a few seconds can trigger the system to kill the process under memory pressure. When the user returns, the app requires a full cold start, which feels jarring.

The existing state-save path (`MainActivity.onSaveInstanceState` → `webViewClient.saveState` → `WebView.saveState` → `WebView.restoreState`) — completed by ADR-0020 F-31 — only survives **configuration changes within the same process**. The Bundle is serialized through Android's Activity Manager via binder IPC (~50KB limit), and WebView's internal state references cannot cross process boundaries. Process death results in `savedInstanceState` being empty.

ADR-0021 addresses this by adding four layers of defence, each building on the previous:

1. **Manifest hint** — delay LRU reclassification
2. **Proactive state save** — persist last URL and scroll Y across process death
3. **Memory-pressure response** — `onTrimMemory` hooks and `pauseTimers`/`resumeTimers`
4. **Cold-start recovery** — restore URL (and scroll position) from disk after process death

### Threat Model Additions

ADR-0021 introduces two new runtime paths that require security analysis:

1. **URL recovery path** — loading a URL from `SharedPreferences` instead of `startUrl`. The URL must pass through the same allowlist checks as any other navigation. The URL was validated before it was loaded (by `shouldOverrideUrlLoading`), but a config change or future edge case could make a stale URL disallowed.

2. **Scroll-Y injection** — calling `webView.scrollTo(0, y)` from a value read from `SharedPreferences`. This is a rendering-only operation with no network or DOM side effects, but the value must be applied only after the page has fully loaded.

## Decision

Four atomic implementation clusters, one per layer, plus two new per-app config keys.

### 1. Layer 1 — `alwaysRetainTaskState="true"` on `<activity>`

Add `android:alwaysRetainTaskState="true"` to the `<activity>` element in the manifest.

This is a lightweight hint that tells the system the app is likely to be resumed and should be kept in the recent LRU stack. It does not prevent killing under memory pressure, but it delays the reclassification from "recent" to "old" — which is exactly what matters for the "user opens one other app for 5 seconds" scenario.

**Files**:
- `code/app/src/main/AndroidManifest.xml` — template manifest for `:code:app`
- `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt` — emitted into every generated `AndroidManifest.xml`

### 2. Layer 2 — Proactive State Save via `onUserLeaveHint` and `onStop`

Persist the last navigation state (URL + vertical scroll Y) to `SharedPreferences` when the user is expected to leave the app.

**Implementation** in `MainActivity`:

```kotlin
// SharedPreferences key and names
private val statePrefs by lazy {
    getSharedPreferences("webview_state_recovery", Context.MODE_PRIVATE)
}

override fun onUserLeaveHint() {
    val url = webViewClient?.getCurrentUrl()
    val scrollY = webViewClient?.getWebView()?.scrollY ?: 0
    if (url != null) {
        statePrefs.edit().apply {
            putString("saved_url", url)
            putInt("saved_scroll_y", scrollY)
            apply()
        }
    }
    super.onUserLeaveHint()
}

override fun onStop() {
    super.onStop()
    // Redundant save — fires on device sleep / screen-off when onUserLeaveHint
    // was not called
    val url = webViewClient?.getCurrentUrl()
    val scrollY = webViewClient?.getWebView()?.scrollY ?: 0
    if (url != null) {
        statePrefs.edit().apply {
            putString("saved_url", url)
            putInt("saved_scroll_y", scrollY)
            apply()
        }
    }
    webChromeClient.onActivityPaused()
}
```

`onUserLeaveHint` fires when the user presses Home/Overview — the earliest reliable signal of an impending departure. `onStop` is a redundant save that also fires on device sleep or activity lifecycle transitions where `onUserLeaveHint` was not called.

**Security**: The URL was already validated by `shouldOverrideUrlLoading` before it was displayed. Saving it to `SharedPreferences` is a rendering-state serialization, not a navigation decision.

### 3. Layer 3 — `onTrimMemory` and `pauseTimers`/`resumeTimers`

#### 3a — `onTrimMemory` GC Hints

In `MainActivity`, override `onTrimMemory` to respond to system memory-pressure signals:

```kotlin
override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    when (level) {
        ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
            // UI went background; hint GC to free memory.
            System.gc()
        }

        ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> {
            // Process is backgrounded; hint GC to increase survival chances.
            System.gc()
        }
    }
}
```

All `TRIM_MEMORY_*` levels are deprecated except `TRIM_MEMORY_UI_HIDDEN` (20) and `TRIM_MEMORY_BACKGROUND` (40). See <https://developer.android.com/topic/performance/vitals/lmk>: "Don't register for deprecated trim callbacks. Android doesn't have any APIs for detecting native memory pressure events when the system is running into memory limits. Trim callbacks haven't been helpful at preventing low-memory kills."

`TRIM_MEMORY_UI_HIDDEN` fires when the Activity's UI just moved to the background — the primary signal for "user just left the app." `TRIM_MEMORY_BACKGROUND` fires when the process is on the background MRU list. Calling `System.gc()` on these two levels gives the GC a chance to free memory before the system's OOM killer intervenes.

#### 3b — `pauseTimers` / `resumeTimers` (config-gated: `nativeUi.backgroundActivity`)

When `backgroundActivity: true` (default):

```kotlin
override fun onStop() {
    super.onStop()
    // ... state save ...
    webViewClient?.getWebView()?.pauseTimers()
}

override fun onStart() {
    super.onStart()
    webViewClient?.getWebView()?.resumeTimers()
}
```

This pauses JavaScript timers and network requests when the WebView is invisible, reducing background CPU and battery consumption. This is standard Android WebView lifecycle hygiene.

**Config key**: `nativeUi.backgroundActivity` (Boolean, default `true`)

**Security**: These timers control JavaScript execution speed and network fetch pacing. No security implications.

### 4. Layer 4 — Cold-Start Recovery

In `MainActivity.onCreate`, when `savedInstanceState == null` and `config.restoreLastUrlAfterClose == true` — indicating a process-death path — attempt to restore the last URL.

#### 4a — URL Recovery

1. Read `"saved_url"` from `"webview_state_recovery"` SharedPreferences
2. If present and non-empty, call `webView.loadUrl(savedUrl)` instead of `loadStartUrl()`
3. The URL goes through the normal navigation chain:
   - `webView.loadUrl()` fires `shouldOverrideUrlLoading()`
   - `HardenedWebViewClient.shouldOverrideUrlLoading()` calls `OriginAllowlist.isAllowedForNavigation(url)`
   - If blocked, `showBlockedMessage()` emits a snackbar containing "Last page blocked, URL: <restored URL>" and the Activity falls back to `loadStartUrl()`

**Config key**: `nativeUi.restoreLastUrlAfterClose` (Boolean, default `true`)

**Security**: The URL always passes through `OriginAllowlist.isAllowedForNavigation()` before loading. This is the same code path as any other navigation. There is no way for a saved URL to bypass the allowlist. If the allowlist blocks it, the app shows a snackbar and falls back to `startUrl`.

#### 4b — Scroll Position Recovery

Apply scroll Y in a one-shot callback so it fires only when the target page has fully loaded.

**Implementation** in `HardenedWebViewClient`:

```kotlin
// One-shot callback invoked once after the next successful page load.
// Used by MainActivity's process-death recovery to apply saved scroll Y.
var pageLoadCompleteCallback: (() -> Unit)? = null
```

In `onPageFinished`:

```kotlin
override fun onPageFinished(view: WebView, url: String?) {
    super.onPageFinished(view, url)
    // ... existing code ...
    val callback = pageLoadCompleteCallback
    if (callback != null) {
        pageLoadCompleteCallback = null
        callback()
    }
}
```

In `MainActivity.onCreate` cold-start path:

```kotlin
val savedScrollY = statePrefs.getInt("saved_scroll_y", 0)
webViewClient?.pageLoadCompleteCallback = {
    webViewClient?.getWebView()?.scrollTo(0, savedScrollY)
    statePrefs.edit().remove("saved_url").apply()
}
```

The callback is one-shot: it fires once after the first `onPageFinished` and clears itself. The scroll Y is applied after the page is fully rendered, preventing any race condition where `scrollTo` fires during navigation.

The `"saved_url"` entry is deleted after recovery, because it is only valid for one recovery cycle — if the user navigates away, a subsequent `onUserLeaveHint` will save the new URL.

### 5. Config Schema

Both new keys are under `nativeUi`:

```yaml
nativeUi:
  pipEnabled: false
  backgroundActivity: true           # Controls pauseTimers/resumeTimers in onStop/onStart
  restoreLastUrlAfterClose: true    # Controls URL+scroll recovery from SharedPreferences
```

Both default to `true`. Per-app override: set to `false` in `config.yaml` to disable the feature.

### 6. Dual-Template Sync

Per AGENTS.md's "dual-template sync" note (ADR-0005), the new config keys are emitted into BOTH:

- `settings.gradle.kts` `bootstrapGeneratedBuildFile()` — the stub used before `generateWebViewApps` runs
- `plugin/.../AppGenerator.kt` `generateAppConfigKt()` — the definitive generated `AppConfig.kt`

Both emit:

```kotlin
val NATIVE_UI_BACKGROUND_ACTIVITY = ${config.nativeUi.backgroundActivity}
val NATIVE_UI_RESTORE_LAST_URL_AFTER_CLOSE = ${config.nativeUi.restoreLastUrlAfterClose}
```

### 7. Implementation File Map

| File | Change |
|------|--------|
| `docs/adr/0021-mild-backgrounding-activity-retention-state-recovery.md` | This ADR |
| `code/app/src/main/AndroidManifest.xml` | Add `alwaysRetainTaskState="true"` |
| `code/app/src/main/java/app/webview/runtime/MainActivity.kt` | `onUserLeaveHint`, `onStop` (state save), `onStart` (resumeTimers), `onTrimMemory`, cold-start recovery in `onCreate`, `pageLoadCompleteCallback` wiring |
| `code/app/src/main/java/app/webview/security/HardenedWebViewClient.kt` | Add `pageLoadCompleteCallback`, call-and-clear from `onPageFinished` |
| `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt` | Add `alwaysRetainTaskState="true"` |
| `plugin/src/main/java/app/webview/generator/config/WebViewAppConfig.kt` | Add `backgroundActivity`, `restoreLastUrlAfterClose` to `NativeUiConfig` |
| `plugin/src/main/java/app/webview/generator/config/ConfigParser.kt` | Parse new keys |
| `plugin/src/main/java/app/webview/generator/AppGenerator.kt` | Emit config keys into generated `AppConfig.kt` |
| `settings.gradle.kts` | Emit config keys into bootstrap stub |
| `plugin/src/test/java/app/webview/generator/config/ConfigParserTest.kt` | Assert defaults, assert `false` overrides |
| `plugin/src/test/java/app/webview/generator/ManifestGeneratorTest.kt` | Assert `alwaysRetainTaskState="true"` |
| `code/app/src/test/java/app/webview/runtime/ProcessDeathRecoveryTest.kt` | JVM: prefs read/write, allowlist guard, callback one-shot |
| `code/app/src/test/java/app/webview/runtime/TrimMemoryTest.kt` | JVM: GC hint at MODERATE+ |
| `code/app/src/androidTest/java/app/webview/security/ProcessDeathRecoveryE2ETest.kt` | Instrumentation: kill-and-relaunch recovery |

### 8. Test Strategy

#### Unit Tests — `code/app/src/test/` (JVM, Robolectric)

**`ProcessDeathRecoveryTest.kt`:**
- Verify `pageLoadCompleteCallback` is called once by `onPageFinished` and cleared
- Mock `SharedPreferences`: verify `saved_url` read/write round-trip
- Verify saved URL goes through allowlist (mock `OriginAllowlist.isAllowedForNavigation` returning `false` — verify snackbar emitted, `startUrl` loaded instead)
- Verify `saved_url` deleted after successful recovery
- Verify `pageLoadCompleteCallback` applies scroll Y value

**`TrimMemoryTest.kt`:**
- `onTrimMemory(TRIM_MEMORY_MODERATE)` triggers `System.gc()`
- `onTrimMemory(TRIM_MEMORY_RUNNING_CRITICAL)` is a no-op
- `onTrimMemory(TRIM_MEMORY_COMPLETE)` triggers `System.gc()`

**`ConfigParserTest.kt` additions:**
- Default `backgroundActivity` is `true`
- Default `restoreLastUrlAfterClose` is `true`
- Parsing `backgroundActivity: false` works
- Parsing `restoreLastUrlAfterClose: false` works

**`ManifestGeneratorTest.kt` additions:**
- Generated manifest contains `android:alwaysRetainTaskState="true"`

#### Instrumentation Tests — `code/app/src/androidTest/`

**`ProcessDeathRecoveryE2ETest.kt`:**
- `testUrlSavedOnUserLeave`: Verify `SharedPreferences` contains saved URL after navigating to a page
- `testUrlRestoredAfterForceStop`: Navigate to a subpage → `am force-stop` → relaunch → WebView loads the saved URL (not `startUrl`)
- `testStartUrlFallbackWhenPrefsEmpty`: Clear prefs → relaunch → loads `startUrl`
- `testPauseTimersAndResumeTimers`: Verify timers paused in `onStop`, resumed in `onStart` (when `backgroundActivity: true`)

### Rejected Proposals

#### Eager WebView Initialization

**Proposal**: Construct the WebView earlier — on a background thread before `AndroidView.factory` creates it — to overlap WebView initialization (settings, hardening) with Compose UI inflation and drawing.

**Rejected**. Rationale:

1. **Allowlist bypass risk**: Creating the WebView before `HardenedWebViewClient` and `HardenedWebChromeClient` are attached leaves a window where the default clients handle all callbacks. Every `shouldOverrideUrlLoading`, `onPermissionRequest`, `onSafeBrowsingHit`, `onReceivedSslError`, and `onRenderProcessGone` override would be skipped. This directly violates ADR-0001's navigation isolation and origin-allowlisting constraints.

2. **ADR-0015 regression (F-33)**: The explicit guard "WebView must have its WebViewClient and WebChromeClient set explicitly before loading content" would be violated. The `testHardenedClientsAreAttachedToWebView` instrumentation test and `verifyConnectionContainment` static check would fail.

3. **Marginal benefit**: The baseline profile (ADR-0018 F-21) AOT-compiles the cold-start path. WebView construction adds ~100-300ms to a path already optimized by ART profile-guided compilation. The UX benefit is marginal compared to the security risk.

4. **No viable safe alternative**: The only way to make this work would be to construct the WebView, attach clients immediately, and defer `loadUrl` — which defeats the purpose of early initialization (the WebView still needs to call `loadUrl` and wait for first paint).

If future performance profiling identifies WebView construction as a bottleneck, the appropriate solution is to optimize within the existing safe path (e.g., lazy hardening of non-critical settings, parallel init of independent settings), not to reorder the creation sequence. A future ADR with explicit security analysis would be required before considering any WebView lifecycle reordering.

## Security Analysis

| Concern | Impact | Mitigation |
|---------|--------|------------|
| URL bypass of allowlist | None | Saved URL goes through `loadUrl()` → `shouldOverrideUrlLoading()` → `OriginAllowlist.isAllowedForNavigation()`. Same code path as any other navigation. Blocked URLs produce a snackbar and fall back to `startUrl`. |
| Scroll-Y from prefs | None | `webView.scrollTo(0, y)` is rendering-only. Applied only after `onPageFinished`. No network or DOM side effects. |
| SharedPreferences persistence | None | Per-app-UID, encrypted with app-level file encryption. Contains only `saved_url` (String, was already validated when loaded) and `saved_scroll_y` (Int). Entries deleted after one recovery cycle. |
| Manifest attribute | None | `alwaysRetainTaskState` is a pure LRU-recency hint. No code execution, no permissions. |
| `pauseTimers`/`resumeTimers` | None | Pauses/resumes JavaScript timers and network requests when WebView is invisible. Standard Android WebView lifecycle hygiene. |
| No new permissions | — | `SharedPreferences`, lifecycle callbacks, and manifest hints require no additional permissions. |
| Stale URL recovery | None | Saved URL was validated when it was loaded. If the allowlist changes between save and restore, the URL is re-validated and may be blocked — producing a snackbar and `startUrl` fallback. |

## Consequences

### Positive

- **Reduced perceived cold starts**: In the "Home → one app for 5 seconds → back" scenario, the app may either survive (Layer 1) or resume to the last URL + scroll position (Layers 2-4). The user perceives a continuous experience.
- **Battery savings**: `pauseTimers` stops JavaScript timers and network requests when the WebView is not visible (Layer 3b).
- **Graceful degradation**: If the process is killed and the saved URL cannot be restored, the app falls back to `startUrl` with a snackbar — better than a blank page.
- **Per-app opt-out**: Apps that don't want state recovery can set `restoreLastUrlAfterClose: false`.

### Negative

- **SharedPreferences write latency**: Each `onUserLeaveHint` / `onStop` performs a small write. `apply()` is async, so it does not block the UI thread. The write is ~1-2ms on typical devices.
- **Prefs key collision**: The `"webview_state_recovery"` key is new and does not collide with existing `"webview_config"` (used by `OriginAllowlist`). Future features must avoid this key name.
- **Config complexity**: Two new keys under `nativeUi`. Both default to `true`, so existing configs are unaffected.
- **Dual-template surface**: Both `settings.gradle.kts` and `AppGenerator.kt` must emit the new keys. Missing one breaks the bootstrap path (ADR-0005).

### Neutral

- **Bundle state still incomplete**: ADR-0021's SharedPreferences layer is complementary to, not a replacement for, the Bundle state save (ADR-0020 F-31). The Bundle survives config changes (rotation) within the same process; SharedPreferences survives process death. Both are needed for a complete recovery strategy.
- **No guarantee of survival**: `alwaysRetainTaskState` is a hint, not a guarantee. Under severe memory pressure, the process will still be killed. Layers 2-4 handle the kill gracefully.

## References

- ADR-0001: Secure Lightweight Android WebView Template Apps (security model, navigation policy)
- ADR-0001 §"No JS-native bridges" (no `addJavascriptInterface` — scroll Y is set via public API, not JS bridge)
- ADR-0005: Stub Build Gradle for Generated Modules (dual-template sync requirement)
- ADR-0015: Jetpack Compose WebView Client Wiring Regression (F-33: clients must be attached before content loads)
- ADR-0018: Process-Model Helpers, Baseline Profile, and ConnectivityManager Resilience (F-21 baseline profile already optimizes cold start)
- ADR-0020: StrictMode, Intent Naming, State Restore, and Test-Only Manifest Hygiene (F-31: Bundle-based state restore — ADR-0021's SharedPreferences path is complementary)
- Android `Activity.onUserLeaveHint()`: https://developer.android.com/reference/android/app/Activity#onUserLeaveHint()
- Android `Activity.onTrimMemory()`: https://developer.android.com/reference/android/app/Activity#onTrimMemory(int)
- Android `Activity.alwaysRetainTaskState`: https://developer.android.com/guide/topics/manifest/activity-element#always
- Android `WebView.pauseTimers()` / `resumeTimers()`: https://developer.android.com/reference/android/webkit/WebView

## Implementation Plan

Atomic Conventional Commits in this order:

1. `docs(adr): add ADR-0021 — mild backgrounding: activity retention and process-death state recovery` — this ADR
2. `feat(nativeui): add backgroundActivity and restoreLastUrlAfterClose config keys` — `WebViewAppConfig.kt`, `ConfigParser.kt`, `ConfigParserTest.kt`, dual-template sync (`AppGenerator.kt`, `settings.gradle.kts`)
3. `feat(manifest): alwaysRetainTaskState on MainActivity for LRU retention` — `AndroidManifest.xml` (template), `ManifestGenerator.kt`, `ManifestGeneratorTest.kt`
4. `feat(runtime): process-death state recovery via SharedPreferences and pageLoadCompleteCallback` — `MainActivity.kt`, `HardenedWebViewClient.kt`
5. `test(runtime): add unit tests for process-death recovery and onTrimMemory` — `ProcessDeathRecoveryTest.kt`, `TrimMemoryTest.kt`
6. `test(e2e): add instrumentation tests for process-death recovery` — `ProcessDeathRecoveryE2ETest.kt`
7. `fix(runtime): snackbar for blocked recovered URL with fallback to startUrl` — snackbar string resource + logic in `MainActivity.kt` cold-start path
8. `chore(adr): cross-reference ADR-0021 in ADR-0002 status matrix` — update `docs/adr/0002-implementation-status-and-deviations.md`

Full CI pipeline after implementation: `validateWebViewAppConfigs` → `lint` → `assembleDebug` → `test`.
