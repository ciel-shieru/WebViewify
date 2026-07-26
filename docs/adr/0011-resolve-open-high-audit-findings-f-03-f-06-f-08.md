# ADR-0011: Resolve Open HIGH Security Audit Findings (F-03, F-06, F-08)

## Status

Accepted

## Date

2026-07-26

## Context

The Android 17 / GrapheneOS security audit dated 2026-07-25
(`docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`)
recorded **7 HIGH** findings. Two prior ADRs closed four of them:

- **ADR-0008** (2026-07-25) closed **F-01** (CRITICAL: `compileSdk`/`targetSdk` = 35 → 37).
- **ADR-0010** (2026-07-25) closed **F-02** (Safe Browsing), **F-04** (`onLoadResource` blocking), **F-05** (`onRenderProcessGone` crash), and **F-07** (GMS-only `credentials-play-services-auth` + Firebase).

Three HIGH findings remain open and are the subject of this ADR:

| ID | Title | File(s) |
|----|-------|---------|
| **F-03** | `PasskeyManager.initialize()` missing `return` — passkeys enabled even when config disabled | `code/app/src/main/java/app/webview/passkeys/PasskeyManager.kt:18-21` |
| **F-06** | `isResourceAllowed` compares `PermissionRequest` resources against URI *schemes* (broken logic) | `code/app/src/main/java/app/webview/security/HardenedWebChromeClient.kt:216-218` |
| **F-08** | Generated manifest emits invalid `android:pictureInPictureMode` attribute (PiP silently non-functional) | `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt:28-32` |

All three are pure code/test fixes scoped to a single file each (plus the test
that proves the fix). None of them alters ADR-0001's navigation policy, threat
model, or threat surface. They close the last three HIGH rows in the audit's
"Status Summary" table so that the only open audit findings remaining are
MEDIUM/LOW — i.e., the project exits ADR-0011 with **zero open HIGH findings**.

### Why these three are bundled into one ADR

- F-03 and F-08 are single-line fixes (F-03: add one `return` keyword; F-08:
  replace one manifest attribute with two). Splitting a one-token security bug
  into its own ADR would inflate the paperwork without aiding the reader.
- F-06 is the largest of the three (a constructor parameter, a permission→
  resource map, a new `allowedResources` set, and a unit test), but its scope
  is still a single class (`HardenedWebChromeClient`) and a single behavior
  (`onPermissionRequest`).
- Bundling them produces one ADR whose "Status Summary" delta is "HIGH: 3 open
  → 0 open", mirroring how ADR-0010 documented the closure of F-02/F-04/F-05/
  F-07 in a single security-fix commit. Individual fixes are still atomic at
  the commit level (see §"Implementation Plan") — only the ADR-level paperwork
  is bundled.

### Current State — verbatim source excerpts

#### F-03 — `PasskeyManager.initialize()` missing `return`

`code/app/src/main/java/app/webview/passkeys/PasskeyManager.kt` lines 16-40:

```kotlin
suspend fun initialize(): Result<Unit> {
    return try {
        if (!isConfigured()) {
            Log.d(TAG, "Passkeys not enabled in config, skipping initialization")
            Result.success(Unit)       // <-- NOT returned; execution falls through
        }

        if (!isSupported()) {
            Log.w(TAG, "Web authentication not supported on this WebView build")
            return Result.failure(SupportException("WEB_AUTHENTICATION feature not supported"))
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
            XWebSettingsCompat.setWebAuthenticationSupport(
                webView.settings,
                XWebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP
            )
        }
        Log.d(TAG, "Web authentication support enabled for app")
        Result.success(Unit)
    } catch (e: Exception) {
        Log.w(TAG, "Failed to initialize passkey support", e)
        Result.failure(e)
    }
}
```

The Kotlin compiler accepts `Result.success(Unit)` on line 20 as a discarded
expression statement; control then proceeds to the `if (!isSupported())`
check and (on supported devices) to `setWebAuthenticationSupport`. A config
with `passkeys.enabled: false` would still enable WebView WebAuthn support
whenever the device supports it — violating ADR-0001's *"Passkeys… opt-in via
config, not enabled by default"* invariant.

**Mitigating context:** `PasskeyManager` is never instantiated from
`MainActivity.onCreate` (audit F-09 — see the audit's §"Recommended
Remediation Order" step 4 — the wiring decision is recorded as a follow-up).
F-03 is therefore *latent today*; it becomes exploitable the moment the
manager is wired up. ADR-0011 fixes the code bug now so the F-09 wire-up (or
delete) decision lands in a clean codebase.

Note that the sibling method `setupWebView(webView)` (lines 46-59) is *correctly*
short-circuited via `if (!isConfigured()) return` on line 47; the bug is local
to `initialize()`.

#### F-06 — `isResourceAllowed` compares `PermissionRequest` resources against URI schemes

`code/app/src/main/java/app/webview/security/HardenedWebChromeClient.kt` lines
42-61 and 212-218:

```kotlin
override fun onPermissionRequest(request: PermissionRequest) {
    val origin = request.origin.toString()

    if (!isTrustedOrigin(origin)) {
        Log.w(TAG, "Permission denied for untrusted origin: $origin")
        request.deny()
        return
    }

    val allowedResources = request.resources.filter { resource ->
        isResourceAllowed(resource)
    }

    if (allowedResources.isEmpty()) {
        Log.w(TAG, "No allowed resources for origin: $origin")
        request.deny()
    } else {
        request.grant(allowedResources.toTypedArray())
    }
}

private fun isTrustedOrigin(origin: String): Boolean {
    return originAllowlist.isAllowedOrigin(origin) && isActivityResumed
}

private fun isResourceAllowed(resource: String): Boolean {
    return originAllowlist.getAllowedSchemes().contains(resource.lowercase())
}
```

`request.resources` returns `Array<String>` of `PermissionRequest.RESOURCE_*`
constants. Verified against the Android 17 (API 37) `android-stubs-src.jar`:

```java
public abstract class android.webkit.PermissionRequest {
    public abstract android.net.Uri getOrigin();
    public abstract java.lang.String[] getResources();
    public abstract void grant(java.lang.String[] resources);
    public abstract void deny();
    public static final java.lang.String RESOURCE_AUDIO_CAPTURE      = "android.webkit.resource.AUDIO_CAPTURE";
    public static final java.lang.String RESOURCE_MIDI_SYSEX         = "android.webkit.resource.MIDI_SYSEX";
    public static final java.lang.String RESOURCE_PROTECTED_MEDIA_ID = "android.webkit.resource.PROTECTED_MEDIA_ID";
    public static final java.lang.String RESOURCE_VIDEO_CAPTURE     = "android.webkit.resource.VIDEO_CAPTURE";
}
```

`originAllowlist.getAllowedSchemes()` returns the configured `ALLOWED_SCHEMES`
set, e.g. `{"mailto", "tel", "sms"}` — URI *schemes*. The intersection with
`RESOURCE_*` constants (`"android.webkit.resource.VIDEO_CAPTURE"` etc.) is
therefore always empty, so `onPermissionRequest` denies **every** request —
secure-by-bug, but the documented opt-in `permissions` shorthand (`camera`,
`microphone`) can never work because the matching layer is the wrong
abstraction.

The manifest side already maps shorthand → `android.permission.*` correctly in
`ManifestGenerator.mapPermissions` (lines 80-98 of `ManifestGenerator.kt`):

```kotlin
val shortcuts = mapOf(
    "internet"        to "android.permission.INTERNET",
    "network_state"   to "android.permission.ACCESS_NETWORK_STATE",
    "microphone"      to "android.permission.RECORD_AUDIO",
    "camera"          to "android.permission.CAMERA",
    "notifications"   to "android.permission.POST_NOTIFICATIONS",
    "coarse_location" to "android.permission.ACCESS_COARSE_LOCATION",
    "fine_location"   to "android.permission.ACCESS_FINE_LOCATION"
)
```

The runtime needs a parallel map from the same config shorthand to
`PermissionRequest.RESOURCE_*` constants. The manifest shorthand `microphone`
maps to `android.permission.RECORD_AUDIO`; the WebView `PermissionRequest`
constant for the matching capability is `RESOURCE_AUDIO_CAPTURE`. So the
runtime map keys the same *config* shorthand (`"microphone"`) and produces
the WebView *resource constant*.

#### F-08 — `ManifestGenerator` emits invalid `android:pictureInPictureMode`

`plugin/src/main/java/app/webview/generator/ManifestGenerator.kt` lines 22-32:

```kotlin
val pipFeature = if (config.nativeUi.pipEnabled) {
    "\n    <uses-feature android:name=\"android.software.picture_in_picture\" android:notRequired=\"true\" />"
} else {
    ""
}

val pipActivityAttribute = if (config.nativeUi.pipEnabled) {
    "\n            android:pictureInPictureMode=\"true\""
} else {
    ""
}
```

`pipFeature` is correct. `pipActivityAttribute` (line 29) is not: there is no
`android:pictureInPictureMode` manifest attribute on `<activity>`. The correct
attributes for PiP support are:

- `android:supportsPictureInPicture="true"` — gates `Activity.enterPictureInPictureMode()` at runtime.
- `android:resizeableActivity="true"` — required for PiP; on Android 17
  (`targetSdk=37`) the legacy `resizeableActivity="false"` opt-outs are
  ignored on large screens (`smallestScreenWidthDp >= 600`) per ADR-0008's
  §26 behavioural-gate review, so declaring `"true"` is consistent with the
  modern posture.

`configChanges` already includes `screenSize` on line 68
(`orientation|screenSize|screenLayout|keyboardHidden`), so the audit's
resolution §3 ("assert ... `android:configChanges` includes `screenSize`") is
already satisfied by the unchanged generator template.

**Mitigating context:** No `apps/<slug>/config.yaml` currently sets
`nativeUi: { pipEnabled: true }` — all ten configs default to `false`. F-08 is
therefore *latent today*; the invalid attribute is never emitted for a
shipping app. The bug surfaces the moment any future app enables PiP.

## Decision

Three atomic fixes, one per finding. Each is small, well-scoped, and
unit-tested. They ship in a single security-fix commit under the `[SECURITY]`
prefix (matching ADR-0010's batched pattern), with this ADR documenting the
bundle and the audit-trail commit (per §"Implementation Plan" step 5) closing
the audit's tracking spreadsheet.

### 1. F-03 — Add the missing `return`

In `code/app/src/main/java/app/webview/passkeys/PasskeyManager.kt`:

- Change line 20 from `Result.success(Unit)` to `return Result.success(Unit)`.
- Make the class `open` and promote `private fun isConfigured()` to
  `open internal fun isConfigured()` with `@androidx.annotation.VisibleForTesting`
  so a unit test can subclass `PasskeyManager` and override `isConfigured()`
  to inject test data without piercing `private` visibility. (The sibling
  `setupWebView()` already calls `if (!isConfigured()) return` correctly; no
  change required there. The runtime constructor and the only call site
  (`MainActivity`) are unaffected — `internal` visibility is module-scoped and
  the existing private call sites resolve identically.)

### 2. F-06 — Map config shorthand to `PermissionRequest.RESOURCE_*`

In `code/app/src/main/java/app/webview/security/HardenedWebChromeClient.kt`:

- Add a new constructor parameter
  `permissionShorthands: List<String> = getFromAppConfigList("PERMISSIONS") ?: emptyList()`
  after `context`, with a default that preserves the existing 2-argument call
  site (`HardenedWebChromeClient(originAllowlist, this)` in `MainActivity`).
- Add a `companion object` constant
  `private val RESOURCE_BY_PERM: Map<String, String> = mapOf("camera" to PermissionRequest.RESOURCE_VIDEO_CAPTURE, "microphone" to PermissionRequest.RESOURCE_AUDIO_CAPTURE)`.
  `RESOURCE_PROTECTED_MEDIA_ID` is intentionally **not** mapped: no current
  config shorthand addresses it, no `android.permission.*` shorthand in
  `ManifestGenerator.mapPermissions` covers it, and ADR-0001's
  *"Minimal permissions"* principle demands we ship only the mappings the
  config schema actually exposes. A future ADR may add a `protected_media_id`
  shorthand if DRMed media playback is ever needed.
- Add `private val allowedResources: Set<String> = permissionShorthands.mapNotNull { RESOURCE_BY_PERM[it] }.toSet()`
  as an instance field computed once at construction.
- Replace the broken `isResourceAllowed`:
  ```kotlin
  private fun isResourceAllowed(resource: String): Boolean = resource in allowedResources
  ```
  Deny-by-default is preserved (any `RESOURCE_*` value not in
  `allowedResources` is denied), matching ADR-0001's *"Permission requests…
  grant only when the requesting origin is HTTPS, is in `allowedOrigins`…
  and requests only resources enabled in the app config"* requirement.
- Make the class `open` so JVM unit tests can mock `OriginAllowlist` and
  `PermissionRequest` via Mockito's subclass mock-maker (the AGP-9 + Mockito
  5.17 setup already requires `open` classes for `mock()` of Android types,
  per ADR-0010's `AGP9-OPEN-CLASS` change; `HardenedWebChromeClient` was
  overlooked in that pass because no JVM test had yet exercised it).

### 3. F-08 — Emit `android:supportsPictureInPicture` + `android:resizeableActivity`

In `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt`, replace
the `pipActivityAttribute` block (lines 28-32) with:

```kotlin
val pipActivityAttribute = if (config.nativeUi.pipEnabled) {
    "\n            android:supportsPictureInPicture=\"true\"" +
    "\n            android:resizeableActivity=\"true\""
} else {
    ""
}
```

Everything else in the file (`pipFeature`, `configChanges`, `<queries>` block)
is unchanged. The runtime template manifest
(`code/app/src/main/AndroidManifest.xml`) is also unchanged — generated apps
ship with the `ManifestGenerator`-emitted manifest, which is the only path that
honours `nativeUi.pipEnabled`; the runtime template's `<activity>` does not
opt into PiP, which is correct for the development-only `:code:app` module.

## Test Strategy

### F-03 — Unit test under JVM (`code/app/src/test/java/app/webview/passkeys/PasskeyManagerTest.kt`)

The test exercises the regression scenario from the audit resolution §2:
"Add a unit test invoking `initialize()` with `PASSKEYS_ENABLED=false` and
asserting `setWebAuthenticationSupport` is **not** called."

- Use JUnit 5 Jupiter, Mockito-Kotlin, `kotlinx.coroutines.runBlocking`.
- Subclass `PasskeyManager` overriding `isConfigured()` to `false` (post-ADR-0011 `open internal`).
- Wrap the call in `Mockito.mockStatic(WebViewFeature::class.java).use { ... }`
  and `Mockito.mockStatic(WebSettingsCompat::class.java).use { ... }` to
  assert no static method on either class is invoked.
- Assert the result is `Result.success(Unit)`.
- **Without the fix:** execution falls through to `isSupported()` →
  `WebViewFeature.isFeatureSupported(WEB_AUTHENTICATION)` (a real Android JNI
  call on JVM that returns `false` under `unitTests.isReturnDefaultValues =
  true`), then to `return Result.failure(SupportException(...))`. The mockStatic
  scope records `isFeatureSupported` invocation, the test fails on
  `wfMock.verifyNoInteractions()` AND on `result.isSuccess`.

### F-06 — Unit test under JVM (`code/app/src/test/java/app/webview/security/HardenedWebChromeClientPermissionTest.kt`)

A new file in the `security` package, mirroring `UrlPolicyTest`'s established
patterns (JUnit 5 Jupiter, `@Nested`, Mockito-Kotlin `mock()`, `kotlin.test`
assertions).

Three cases per the audit resolution §F-06 §4:

1. **No `camera` permission → `RESOURCE_VIDEO_CAPTURE` denied.** Construct
   `HardenedWebChromeClient(allowlist, context, permissionShorthands = emptyList())`.
   Mock `PermissionRequest` with `getOrigin()` = a stubbed `Uri.parse("https://example.com")`
   and `getResources()` = `arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)`.
   Stub `originAllowlist.isAllowedOrigin("https://example.com")` to `true`.
   Call `onActivityResumed()` then `onPermissionRequest(request)`. Assert
   `request.deny()` was called and `request.grant(...)` was not.
2. **`camera` in permissions → `RESOURCE_VIDEO_CAPTURE` granted for trusted
   foreground origin.** Same setup but
   `permissionShorthands = listOf("camera")`. Assert `request.grant(...)` was
   called and `request.deny()` was not.
3. **Untrusted origin → denied regardless of permissions.** Same as case 2
   but `originAllowlist.isAllowedOrigin(...)` returns `false`. Assert
   `request.deny()` was called and `request.grant(...)` was not, regardless
   of `permissionShorthands`.

Mockito can mock the abstract `android.webkit.PermissionRequest` class via the
inline mock-maker already configured in `code/app/build.gradle.kts`
(`-XX:+EnableDynamicAgentLoading`, `-Djdk.attach.allowAttachSelf=true`, per
ADR-0010). `OriginAllowlist` is `open class` (per ADR-0010's
`AGP9-OPEN-CLASS` resolution), so it mockable via `mock<OriginAllowlist>()`.

### F-08 — Plugin unit test (`plugin/src/test/java/app/webview/generator/ManifestGeneratorTest.kt`)

A new file in the `generator` package, mirroring `ConfigValidatorTest.kt`'s
established patterns (JUnit 5 Jupiter, `kotlin.test` assertions, construct
`WebViewAppConfig` directly via the `WebViewAppConfig(...)` data class).

Cases:

1. **`pipEnabled = true` → correct attributes emitted.** Construct
   `WebViewAppConfig(nativeUi = NativeUiConfig(pipEnabled = true), ...)`,
   call `ManifestGenerator().generate(config)`. Assert the result contains
   `android:supportsPictureInPicture="true"` and
   `android:resizeableActivity="true"`. Assert it does **not** contain
   `android:pictureInPictureMode` (regression guard for the bug fix).
2. **`pipEnabled = false` → no PiP attributes emitted.** Construct
   `WebViewAppConfig(...)` with the default `NativeUiConfig()` (no PiP). Assert
   the result contains neither `supportsPictureInPicture` nor
   `resizeableActivity` nor the legacy `pictureInPictureMode`.

### Instrumentation-test hygiene — explicitly out of scope

`./gradlew :code:app:compileDebugAndroidTestKotlin` is currently in a
pre-existing broken state across multiple files
(`PermissionRequestTest.kt`, `RendererCrashRecoveryTest.kt`,
`WebViewHardeningTest.kt`, `WebViewIdlingResource.kt`,
`NavigationSecurityTest.kt`). Notable compile errors include:

- `PermissionRequestTest.kt:205:31` — `MockPermissionRequest.getOrigin(): String`
  does not override `PermissionRequest.getOrigin(): Uri!` (Android API 37).
- `PermissionRequestTest.kt:15:30` — `import androidx.test.filters.Large`
  unresolved (the `Large` annotation moved between Espresso / `androidx.test.filters`
  across the 1.7.0 bump that ADR-0010 applied — needs an import-path refresh).
- `RendererCrashRecoveryTest.kt`, `WebViewHardeningTest.kt` — API-surface drift
  in `RenderProcessGoneDetail` / `WebSettings` between `compileSdk=35` (when
  the tests were last green) and `compileSdk=37`.
- `WebViewIdlingResource.kt:28` — `WebView.waitForPageLoad(timeoutMs)` no longer
  matches the `private WebView.waitForPageLoadInternal(checker, timeoutMs)`
  signature (the public extension is declared but the call site uses two
  unnamed positional arguments).

These compile errors are pre-existing and out of scope of ADR-0011: the audit
tracked F-02–F-32 as the *runtime/code* findings, and the
instrumentation-test compile breakage is test hygiene that accumulated across
ADR-0008's API bump and ADR-0010's toolchain bump. Fixing the
instrumentation `PermissionRequestTest` to use `PermissionRequest.RESOURCE_*`
constants (instead of the bug-mirroring `arrayOf("camera")` strings) is
naturally tangled with fixing its `getOrigin(): Uri` override and
`@Large` import — a separate test-hygiene ADR.

ADR-0011's verification is therefore via the JVM unit tests described above.
A follow-up ADR will record the androidTest-hygiene repair.

## Consequences

### Positive

- **F-03 closed.** The audit-opt-in invariant (`passkeys.enabled: false` ⇒
  no WebAuthn side-effect) holds for `initialize()` as well as for the
  already-correct `setupWebView()`. The latent bug is no longer a tripwire for
  F-09's eventual wire-up decision.
- **F-06 closed.** `Permissions: ["camera"]` (the documented opt-in) now
  actually grants `PermissionRequest.RESOURCE_VIDEO_CAPTURE` for trusted
  foreground origins. The secure-by-default deny behaviour is preserved verbatim
  for unmapped/unknown `RESOURCE_*` values and for untrusted/non-resumed
  origins. The bug-accidentally-correct deny is replaced by a deliberate
  policy-allowed grant.
- **F-08 closed.** Future configs with `nativeUi: { pipEnabled: true }` will
  emit a manifest that Android actually accepts, and `MainActivity.enterPictureInPictureMode()`
  (per ADR-0004) will work at runtime. The AAPT rejection risk is removed.
- **High-severity audit posture:** the audit's "Status Summary" table moves
  from "HIGH: 3 open (F-03, F-06, F-08)" to "HIGH: 0 open". The remaining 19
  audit findings are MEDIUM (9) and LOW (7) — no open CRITICAL or HIGH
  findings remain post-ADR-0011.
- **No behaviour change for any current shipping app.** None of the ten
  `apps/<slug>/config.yaml` files set `passkeys: { enabled: true }`,
  `permissions: [camera]`, or `nativeUi: { pipEnabled: true }`. The fixes
  activate the documented opt-in features correctly and leave the
  non-opted-in posture (deny-by-default, no PiP attribute, no WebAuthn) intact.

### Negative

- `PasskeyManager` gains `open class` + `open internal fun isConfigured()` + an
  `@VisibleForTesting` annotation. This is four lines of visibility surface
  area for the benefit of one test. AGENTS.md's *"remove code that isn't
  necessary"* rule argues for the alternative — make `isConfigured()` `private`
  and verify F-03 by asserting `Result.success` only (no `WebSettingsCompat`
  static assertion). The audit resolution explicitly demanded the static
  verification, so we accept the small visibility bump.
- `HardenedWebChromeClient` gains a third constructor parameter
  (`permissionShorthands`) with a default. The default hits `getFromAppConfigList("PERMISSIONS")`
  at construction time (F-24's reflection helper — see ADR-0010's follow-up).
  This is a one-time, cached lookup; the failed-reflection path (`AppConfig`
  missing, e.g., JVM unit tests) degrades to `emptyList()` rather than
  throwing, courtesy of `getFromAppConfigList`'s `catch (e: Exception) { null }`.
  The runtime cost in production is one `Class.forName` + one reflection field
  read at `HardenedWebChromeClient` construction — cheap, and aligned with the
  existing `MainActivity` constructor invocation pattern.

## Follow-Up Work

The following are explicitly out of scope of ADR-0011 but are tracked here so
that ADR-0011 readers can find the downstream work:

- **F-09** — Decide wire-up vs delete for `PasskeyManager` / `PushNotificationManager`
  / `UserDataManager` and record the decision in an `ADR-0012` (the audit's
  §"Recommended Remediation Order" step 4). ADR-0011's F-03 fix unblocks the
  wire-up branch of that decision.
- **androidTest hygiene** — Repair the broken `compileDebugAndroidTestKotlin`
  errors in `PermissionRequestTest.kt`, `RendererCrashRecoveryTest.kt`,
  `WebViewHardeningTest.kt`, `WebViewIdlingResource.kt`,
  `NavigationSecurityTest.kt`. Once repaired, `PermissionRequestTest` should be
  updated to (a) construct `MockPermissionRequest` with
  `arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)` instead of
  `arrayOf("camera")` (and likewise for `RESOURCE_AUDIO_CAPTURE`), (b) use
  `Uri.parse(...)` for `getOrigin()`, and (c) instantiate
  `HardenedWebChromeClient(allowlist, context, permissionShorthands = listOf("camera", "microphone"))`
  to match the new constructor signature.
- **F-19** — `ConfigValidator` should learn `validatePermissionsList`
  (reject unknown shorthand like `"camra"` with an actionable error, rather
  than letting it fall through to "deny-by-default"). Once F-19 lands, a
  config with `permissions: [typo]` fails at validation time, before
  `HardenedWebChromeClient` ever runs.
- **F-24** — Replace the `ConfigLoader` reflection path with a typed
  `ConfigSource` interface so the runtime reads `AppConfig.PERMISSIONS` via a
  direct field reference. This ADR's `permissionShorthands` default uses the
  reflection path for now; the field name `"PERMISSIONS"` is duplicated by
  string literal between the generator (`AppGenerator.kt:299`) and the runtime
  (`HardenedWebChromeClient`'s default). F-24 collapses that duplication.
- **ADR-0004 §4 doc refresh** — The ADR's `Implementation` block lists
  `Activity.enterPictureInPictureMode()` / `exitPictureInPictureMode()` but
  does not list the manifest attribute `android:supportsPictureInPicture`
  that the generator must emit. A future doc-only commit should add a one-line
  note to ADR-0004 §4 pointing at `ManifestGenerator.kt` as the emitter of
  `android:supportsPictureInPicture="true"` + `android:resizeableActivity="true"`
  when `pipEnabled: true`, keyed off this ADR.

## Implementation Plan

Each step is an atomic Conventional Commit. The whole batch ships in one
security fix PR; the per-commit split keeps any single revert scope to one
finding's worth of code+test.

1. **This ADR** — `docs(adr): add ADR-0011 — resolve open HIGH audit findings F-03/F-06/F-08`.
   Status: `Accepted`.
2. **F-03 fix** — `fix(security): [SECURITY] close audit F-03 per ADR-0011 — passkey opt-in return bug`.
   Touches `code/app/src/main/java/app/webview/passkeys/PasskeyManager.kt`
   and adds `code/app/src/test/java/app/webview/passkeys/PasskeyManagerTest.kt`.
3. **F-06 fix** — `fix(security): [SECURITY] close audit F-06 per ADR-0011 — PermissionRequest resource mapping`.
   Touches `code/app/src/main/java/app/webview/security/HardenedWebChromeClient.kt`
   and adds `code/app/src/test/java/app/webview/security/HardenedWebChromeClientPermissionTest.kt`.
4. **F-08 fix** — `fix(security): [SECURITY] close audit F-08 per ADR-0011 — manifest supportsPictureInPicture attribute`.
   Touches `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt`
   and adds `plugin/src/test/java/app/webview/generator/ManifestGeneratorTest.kt`.
5. **Audit-trail paperwork** — `docs(security): record ADR-0011 acceptance in the security audit's status matrix`.
   Updates `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`:
   flips F-03, F-06, F-08 from `[ ]` to `[x]` in the Developer Checklist's
   High section, appends a "Fix (2026-07-26, ADR-0011)" block under each
   finding's resolution, updates the Status Summary table (HIGH closed-by-batch
   column from 4 → 7, remaining-open HIGH from 3 → 0), and refreshes the
   Appendix A status-matrix §10 row.

Each `fix(security): [SECURITY]` commit is verified individually by
`./gradlew :code:app:test --no-daemon` (F-03, F-06) or
`./gradlew :plugin:test --no-daemon` (F-08). A final full-gate
`./gradlew clean lint :code:app:test :plugin:test :code:app:assembleDebug --no-daemon`
closes the bundle and is the gate before step 5's audit-trail commit.

## References

- ADR-0001 — Secure Lightweight Android WebView Template Apps
- ADR-0004 — Sensor/Compose/Video/PiP/Custom-Tabs (§4 "Opt-in Picture-in-Picture Support")
- ADR-0008 — Adopt Android 17 (API 37) as the Baseline Target (§26 behavioural-gate review; `resizeableActivity` ignored on large screens)
- ADR-0010 — Adopt AGP 9.3.1 + Gradle 9.6.1 + Kotlin 2.4.10 + JDK 21 (`AGP9-OPEN-CLASS`, `AGP9-MANIFEST`, `AGP9-SAFE-BROWSING`, JVM-attach JVM args)
- Security audit 2026-07-25 — `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md` (F-03, F-06, F-08, Appendix A status matrix, Developer Checklist)
- Android `android.webkit.PermissionRequest` reference — API 37 stubs at `$ANDROID_HOME/platforms/android-37.0/android-stubs-src.jar`
- Android Picture-in-Picture manifest requirements: <https://developer.android.com/guide/topics/ui/picture-in-picture>
- AndroidX WebKit `WebSettingsCompat.setWebAuthenticationSupport`: <https://developer.android.com/reference/androidx/webkit/WebSettingsCompat>
- AGENTS.md rules: *"Always use subagents to build code, but avoid parallelism with subagents"*, *"All commit messages must follow the Conventional Commits specification"*, *"Security-related changes must be clearly labelled as `[SECURITY]` in the commit message"*.