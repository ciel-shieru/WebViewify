# ADR-0016: Passkey/Push/UserData Runtime Wiring (F-09)

## Status

Accepted

## Date

2026-07-28

## Context

The Android 17 / GrapheneOS security audit dated 2026-07-25
(`docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`)
records finding **F-09** (MEDIUM) — `PasskeyManager`,
`PushNotificationManager`, and `UserDataManager` are compiled but
**never instantiated** from `MainActivity`. A `grep` for the three class
names across `code/app/src/main` returns only the class definitions:
`MainActivity.onCreate` / `onWebViewReady` never construct any of them.

The audit's §"Recommended Remediation Order" places this fix at
**step 4** (between the HIGH bundle and the config-honouring bundle),
because the wire-up decision unblocks the Step-5 work (F-17 push
permission flow, F-19 push-requirements `ConfigValidator` rule) and
because F-03 (the passkey `return` bug — closed by ADR-0011) is a
latent tripwire that becomes live the moment `PasskeyManager` is wired
up. With ADR-0011 closed, the codebase is ready for the wire-up.

### Current state of the three managers

| Manager | File | Config flag | Documented behaviour (ADR-0001) |
|---|---|---|---|
| `PasskeyManager` | `code/app/src/main/java/app/webview/passkeys/PasskeyManager.kt` | `PASSKEYS_ENABLED` | *"Passkeys… opt-in via config, not enabled by default"*; *"Passkeys via Credential Manager — not custom JS bridges"* |
| `PushNotificationManager` | `code/app/src/main/java/app/webview/push/PushNotificationManager.kt` | `PUSH_NOTIFICATIONS_ENABLED` | *"Push Notifications"*; mode ∈ `{none, web-push, native}`; *"Web Push over native push"* (no GMS) |
| `UserDataManager` | `code/app/src/main/java/app/webview/userdata/UserDataManager.kt` | (no flag today; ADR-0016 introduces `NATIVE_UI_CLEAR_DATA_AFFORDANCE`) | *"Provide an explicit user action to clear this app's website data"* |

None of the three classes has *any* production call site today. They
are not `private` to their own files; they are simply unused. A user
reading ADR-0001's feature list expects passkey support and a
"clear site data" affordance; neither is delivered.

### Why this is its own ADR

The audit's F-09 resolution text explicitly names *"ADR-0009 ('Passkey/
Push runtime wiring')"* as the dedicated paperwork record for this
decision. The decision is architectural — wire-up vs. delete per
ADR-0001's *"remove code that isn't necessary to fulfill documented
ADR features"* minimalism rule — and deserves a stand-alone ADR
rather than being folded into the Step-5 config-honouring ADR.
Bundling it with F-10/F-11/F-17/F-19 would conflate an architecture
decision (does the template ship these features at all?) with code
fixes (do the config flags get honoured?). The audit's discrete
Step-4 for this finding also argues for a discrete ADR.

### Mitigating context

None of the ten `apps/<slug>/config.yaml` files sets
`passkeys: { enabled: true }`, `pushNotifications: { enabled: true }`,
or any userData-clear flag (the field does not yet exist). F-09 is
therefore *latent today*: the three managers' absence is invisible to
shipping apps. The decision recorded here activates the documented
opt-in features correctly without changing any current app's posture.

### Prior ADRs that this builds on

- **ADR-0001** documents passkeys, push notifications, and the
  explicit user data-clear affordance as in-scope features.
- **ADR-0011** closed F-03 (`PasskeyManager.initialize()` missing
  `return`); without that fix, wire-up would have silently bypassed
  the opt-in. The post-ADR-0011 codebase honours `PASSKEYS_ENABLED=false`.
- **ADR-0010** closed F-02 (Safe Browsing) and F-05
  (`onRenderProcessGone` returns `true` and reloads); the
  `onWebViewReady` helper that ADR-0016 hooks into is the same
  hardening entry point that ADR-0010 stabilised.
- **ADR-0015** restored the `HardenedWebViewClient` /
  `HardenedWebChromeClient` wiring to the `WebView`, so the
  permission/origin gating that `PasskeyManager` and
  `PushNotificationManager` rely on is active.

## Decision

**Wire the three managers up** — not delete. ADR-0001 advertises
passkeys, push, and a clear-data affordance as documented opt-in
features; deleting them contradicts ADR-0001's feature contract. The
managers already exist and compile; the only missing piece is
construction + dispatch in `MainActivity`.

### 1. `PasskeyManager`

- In `MainActivity.onWebViewReady(webView)`, **after**
  `WebViewHardening.applyHardening` / `CookiePolicy.applyDefaults` /
  `SafeBrowsingHelper.enable`, call:

  ```kotlin
  if (passkeyManager == null) {
      passkeyManager = PasskeyManager(webView).also { pm ->
          lifecycleScope.launch { pm.initialize() }
      }
  }
  ```

  `PasskeyManager.initialize()` is already a `suspend fun` returning
  `Result<Unit>`; it internally honours `isConfigured()` (post-ADR-0011)
  and short-circuits when `PASSKEYS_ENABLED=false`. `setupWebView`
  remains a no-op stub for the WebAuthn-side wiring (no JS bridge; the
  framework `CredentialManager` is the broker).

- The construction is gated by a nullable `var passkeyManager:
  PasskeyManager?` so `onRenderProcessGone`'s rebuild path
  (ADR-0010's F-05 fix) can re-wire a fresh instance to the fresh
  `WebView`.

### 2. `PushNotificationManager`

- Construct only when `PUSH_NOTIFICATIONS_ENABLED` is `true`:

  ```kotlin
  if (pushManager == null && getFromAppConfigBoolean("PUSH_NOTIFICATIONS_ENABLED", false)) {
      pushManager = PushNotificationManager(this, originAllowlist).also { pm ->
          pm.initialize(webView)
      }
  }
  ```

  `PushNotificationManager.initialize()` probes for a supported
  provider (web-push via `PushManager`, native via UnifiedPush — per
  ADR-0001's *"Web Push over native push / no GMS"* posture, closed
  by ADR-0010's removal of `firebase-messaging`).

- The `PushNotificationManager` permission callback flow (F-17) is
  broken today; it is repaired in **ADR-0017**. ADR-0016's wire-up
  depends on ADR-0017's fix landing — either in the same PR or with
  ADR-0017's fix as a prerequisite commit. The Implementation Plan
  below records the ordering.

- In `onRequestPermissionsResult`, route to
  `pushManager?.onRequestPermissionsResult(...)` so the (repaired)
  `ConcurrentHashMap<String, (Boolean) -> Unit>` callbacks fire.

### 3. `UserDataManager` — clear-site-data affordance

- Introduce a new optional config field
  `nativeUi: { clearDataAffordance: false }` (default `false`) and a
  generated `AppConfig.NATIVE_UI_CLEAR_DATA_AFFORDANCE: Boolean`
  flag. This follows ADR-0001's *"opt-in features"* principle and
  ADR-0011's pattern of gating new opt-in behaviour behind an explicit
  config boolean.

- When `NATIVE_UI_CLEAR_DATA_AFFORDANCE=true`, surface a Compose
  affordance (overflow-menu dropdown item or a top-bar action —
  matching the existing Compose `NativeUi` block) labelled
  `R.string.clear_site_data`. On tap, show a confirm dialog
  (`androidx.compose.material3.AlertDialog`), and on confirm call
  `UserDataManager.clearAllWebViewData(webView)` which already wraps
  `WebStorage.deleteAllData()` + `CookieManager.removeAllCookies()`
  + `webView.clearCache(true)` + `webView.clearHistory()`.

- When `NATIVE_UI_CLEAR_DATA_AFFORDANCE=false` (the default and the
  posture for all 10 current configs), no affordance is rendered;
  `UserDataManager` is not constructed.

### 4. Centralise the wire-up in a `wireOptInManagers` helper

Factor the three instantiations into a single
`private fun wireOptInManagers(webView: WebView)` method on
`MainActivity`, parallel to `onWebViewReady`. Call it from
`onWebViewReady` **after** hardening, and from the
`onRenderProcessGone` rebuild path (ADR-0010's F-05 fix) **after**
the fresh `WebView` is hardened. The helper is idempotent — it
guards each construction with a nullable-field null-check so a
rebuild re-wires fresh instances to the fresh `WebView` without
leaking the old ones.

### 5. Renderer-rebuild re-wiring

ADR-0010's F-05 fix calls `view.reload()` after `onRenderProcessGone`.
ADR-0016's contract is that `wireOptInManagers(freshWebView)` is
called **before** `reload()`, so the fresh `WebView` has the
passkey/push managers attached before it re-loads `start_url`. The
old `passkeyManager` / `pushManager` references are dropped (GC'd)
and their `PasskeyManager.setupWebView` / `PushNotificationManager`
internals re-bind to the fresh `WebView`.

### 6. Defer code implementation per session instruction

Per the session instruction *"Do not implement any code changes yet,
just the ADRs will do"*, ADR-0016 records the decision and the
wiring contract but **defers all code changes** to a follow-up
implementation PR. The Implementation Plan below describes the commits
that the follow-up PR will produce when the implementation work is
authorised.

## Test Strategy

### Unit tests (JVM, `code/app/src/test/`)

- **`MainActivityWiringTest.kt`** (new): Use Robolectric or a
  `MainActivity` test harness to assert:
  - With `PASSKEYS_ENABLED=true`, `onWebViewReady` constructs a
    `PasskeyManager` (verify via a mock `PasskeyManagerFactory`).
  - With `PASSKEYS_ENABLED=false`, no `PasskeyManager` is constructed.
  - With `PUSH_NOTIFICATIONS_ENABLED=true`, `PushNotificationManager`
    is constructed; with `false`, it is not.
  - With `NATIVE_UI_CLEAR_DATA_AFFORDANCE=true`, the clear-data
    affordance appears in the Compose tree; with `false`, it does not.

- **`PasskeyManagerTest.kt`** (already exists post-ADR-0011): extend
  with a case verifying the manager is constructed with the
  `WebView` reference and `initialize()` is invoked.

- **`PushNotificationManagerTest.kt`** (new, depends on ADR-0017's
  F-17 fix): assert `onRequestPermissionsResult` routes to the
  manager and the stored callback fires.

### Instrumentation tests (E2E, `code/app/src/androidTest/`)

- **`testClearDataAffordanceAppearsWhenEnabled`**: configure
  `NATIVE_UI_CLEAR_DATA_AFFORDANCE=true` (test config), open the
  overflow menu, assert the "Clear site data" item is present and
  tappable, tap it, confirm, and assert `WebStorage.deleteAllData()`
  was invoked (verify via a sentinel cookie / localStorage entry
  being gone).

- **`testPasskeyManagerWiredWhenEnabled`**: configure
  `PASSKEYS_ENABLED=true`, load `start_url`, assert
  `passkeyManager != null` via a test-only accessor.

- **`testNoManagersWiredWhenDisabled`** (default-config smoke test):
  with all three opt-in flags `false`, assert none of the managers
  is constructed and no clear-data affordance renders.

### Config-schema documentation

Update `docs/adr/0001-secure-android-webview-template-apps.md`'s
config-schema block to include the new
`nativeUi.clearDataAffordance` field (default `false`). Update the
AGENTS.md "Config Schema (abbreviated)" block with the same field.

## Consequences

### Positive

- **ADR-0001 features delivered.** Passkeys, push notifications, and
  the clear-site-data affordance are no longer dead code. The
  documented opt-in features actually function when their config
  flags are `true`.
- **No more dead code.** The three managers move from "compiled but
  never called" to "constructed under config control". Per
  ADR-0001's minimalism rule, this is the preferred alternative to
  deleting them — they are *necessary to fulfill documented ADR
  features*.
- **Renderer-rebuild consistency.** `wireOptInManagers` is called from
  both `onWebViewReady` and the `onRenderProcessGone` rebuild path,
  so a recovered `WebView` has the same opt-in wiring as the original.
- **No behaviour change for shipping apps.** None of the 10 configs
  opts in; the wire-up activates the documented opt-in features
  correctly and leaves the non-opted-in posture intact.

### Negative

- **New config field.** `nativeUi.clearDataAffordance: Boolean`
  requires `NativeUiConfig` data-class update, `AppGenerator.kt`
  inline-template update, `settings.gradle.kts`
  `bootstrapGeneratedBuildFile` update (dual-template sync per
  ADR-0005), `ConfigValidator` default check, and a `strings.xml`
  entry for the affordance label. This is the cost of opt-in
  discoverability.
- **Three new runtime call sites to maintain.** `MainActivity` gains
  a nullable field per manager plus the `wireOptInManagers` helper.
  The lifecycle surface widens slightly.
- **Push wire-up depends on ADR-0017.** F-17's
  `permissionCallbacks[origin] = null` bug makes
  `PushNotificationManager` non-functional for the grant path until
  ADR-0017 lands. The Implementation Plan records ADR-0017 as a
  prerequisite.
- **Visibility surface.** `PasskeyManager` is already `open class`
  with `open internal fun isConfigured()` per ADR-0011.
  `PushNotificationManager` may need the same `open` treatment for
  JVM unit tests (the AGP-9 + Mockito 5.17 inline mock-maker requires
  `open` classes for Android types, per ADR-0010's
  `AGP9-OPEN-CLASS` change).

## Follow-Up Work

The following are explicitly out of scope of ADR-0016 but are tracked
here so ADR-0016 readers can find the downstream work:

- **ADR-0017** — Repair `PushNotificationManager`'s permission callback
  flow (F-17), honour `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES` / 
  `WEBVIEW_ENABLE_DOWNLOADS` (F-10 remaining), fix
  `CookiePolicy.applyDefaults` (F-11), and complete `ConfigValidator`
  rules (F-19). ADR-0017 is a prerequisite for the push half of
  ADR-0016's wire-up.
- **ADR-0019** — `assetlinks.json` real signing-fingerprint
  finalisation task (F-18). Tied to ADR-0017's
  `validatePasskeysCertAvailable` rule: a passkey-enabled release
  build must have a real fingerprint in `assetlinks.json`.
- **F-24 follow-up** — Replace `ConfigLoader` reflection with a typed
  `ConfigSource`. ADR-0016's `getFromAppConfigBoolean` calls for the
  three new flags go through the reflection path until F-24 lands.

## Implementation Plan

Each step is an atomic Conventional Commit. Per the session
instruction, ADR-0016 is committed **without** the code changes; the
code changes ship in a subsequent PR. The plan below records the
commits that the follow-up PR will produce.

1. **This ADR** — `docs(adr): add ADR-0016 — Passkey/Push/UserData runtime wiring (F-09)`.
   Status: `Accepted`. Committed now.
2. *(Deferred to follow-up PR — ADR-0017 prerequisite first.)*
3. **Config schema** — `feat(config): add nativeUi.clearDataAffordance opt-in flag per ADR-0016`.
   Touches `plugin/.../config/NativeUiConfig.kt`,
   `plugin/.../AppGenerator.kt`,
   `settings.gradle.kts` (`bootstrapGeneratedBuildFile`),
   `code/app/src/main/res/values/strings.xml`.
   Dual-template sync per ADR-0005.
4. **F-09 wire-up** — `fix(security): [SECURITY] close audit F-09 per ADR-0016 — wire Passkey/Push/UserData managers`.
   Touches `code/app/src/main/java/app/webview/runtime/MainActivity.kt`
   and adds `code/app/src/test/java/app/webview/runtime/MainActivityWiringTest.kt`.
5. **E2E tests** — `test(security): add clear-data-affordance and passkey-wired E2E tests per ADR-0016`.
   Touches `code/app/src/androidTest/`.
6. **ADR-0001 doc refresh** — `docs(adr): record nativeUi.clearDataAffordance in ADR-0001 config schema`.
7. **Audit-trail paperwork** — `docs(security): record ADR-0016 acceptance in the security audit's status matrix`.
   Updates `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`:
   flips F-09 from `[ ]` to `[x]` in the Developer Checklist's Medium
   section, appends a "Fix (2026-07-28, ADR-0016)" block under F-09's
   resolution, and updates the Status Summary table (MEDIUM open
   9 → 8).

Each `fix(security): [SECURITY]` commit is verified individually by
`./gradlew :code:app:test --no-daemon`. A final full-gate
`./gradlew clean lint :code:app:test :plugin:test :code:app:assembleDebug --no-daemon`
closes the bundle.

## References

- ADR-0001 — Secure Lightweight Android WebView Template Apps (Passkeys, Push Notifications, "explicit user action to clear this app's website data")
- ADR-0005 — Stub `build.gradle.kts` for Generated Modules (dual-template sync)
- ADR-0010 — Adopt AGP 9.3.1 + Gradle 9.6.1 + Kotlin 2.4.10 + JDK 21 (F-02 Safe Browsing, F-05 renderer recovery, `AGP9-OPEN-CLASS`)
- ADR-0011 — Resolve Open HIGH Audit Findings F-03/F-06/F-08 (F-03 passkey `return` bug closed; `PasskeyManager` is `open` with `open internal isConfigured()`)
- ADR-0015 — Jetpack Compose Migration Regression (restored `HardenedWebViewClient` / `HardenedWebChromeClient` wiring that the managers rely on)
- ADR-0017 — Honor Config Flags End-to-End and Complete ConfigValidator (F-10 remaining, F-11, F-17, F-19) — prerequisite for the push half
- ADR-0019 — Real Signing-Fingerprint `assetlinks.json` Finalization (F-18) — tied to ADR-0017's `validatePasskeysCertAvailable`
- Security audit 2026-07-25 — `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md` (F-09, Appendix A status matrix, Developer Checklist, §"Recommended Remediation Order" step 4)
- AGENTS.md rules: *"Always use subagents to build code, but avoid parallelism with subagents"*, *"Security should always be the first consideration"*, *"Conventional Commits"*, *"`[SECURITY]` prefix for security-related changes"*.