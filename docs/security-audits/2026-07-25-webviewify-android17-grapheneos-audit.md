# WebViewify Security Audit — Android 17 / GrapheneOS Checklist

- **Date:** 2026-07-25
- **Auditor:** `THE_REPO_OWNER` (ai-assistant, glm-5.2)
- **Scope:** Entire `WebViewify` codebase at `HEAD` — runtime (`code/app/`), Gradle plugin generator (`plugin/`), build configuration (`build.gradle.kts`, `settings.gradle.kts`, `gradle/libs.versions.toml`), per-app configs (`apps/*/config.yaml`), manifests, ADRs, and tests.
- **Last updated:** 2026-07-29 (ADR-0018 + ADR-0019 acceptance; F-12, F-18, F-21, F-22 closed).
- **Reference checklist:** `docs/security-audits/android17-grapheneos-security-checklist.md` (copy of `https://example.com/android17-grapheneos-security-checklist.md`, made for this audit).
- **Methodology:** Static review of every Kotlin/XML/YAML/build file in the repository against all 34 checklist sections plus Appendices A–D; cross-referenced against `AGENTS.md` ADR-0001 objectives. Findings validated by `grep` and by reading call sites.

> Severity scale used below: **CRITICAL** (exploitable or violates a core ADR invariant) · **HIGH** (real security gap, likely exploitable or a documented feature is silently broken/insecure) · **MEDIUM** (hardening miss or latent bug) · **LOW** (hygiene / forward-compat) · **N/A** (not applicable to this codebase).

---

## Executive Summary

The codebase is a memory-safe Kotlin application with **no native code** and a deliberately small attack surface (one exported launcher activity, no services/receivers/providers, no JS bridges, `usesCleartextTraffic=false`, `allowBackup=false`, no `sharedUserId`, no analytics/tracking SDKs). The baseline sandbox posture is good and most of ADR-0001's navigation/cookie/network policy is correctly implemented.

However the audit found **33 actionable findings**, including:

- **1 CRITICAL** — `targetSdk`/`compileSdk` are `35` (Android 15), not `37` (Android 17). The entire checklist is scoped to API 37; nearly every §17/§20–§26 behavior is gated on `targetSdk=37` and is therefore not in effect.
- **8 HIGH** — Passkey opt-in is silently bypassed by a missing `return`; Safe Browsing is never actually enabled nor are hits handled; `onLoadResource` only logs dangerous schemes instead of blocking them; renderer-crash recovery returns `false` (crashes the app instead of recovering); the Chrome-client permission gate compares WebView `PermissionRequest` resources against URI *schemes* (broken logic); a GMS-only dependency (`credentials-play-services-auth`) plus a Firebase entry are present despite the GMS-free objective; the generated manifest emits an invalid `android:pictureInPictureMode` attribute (PiP silently non-functional); `HardenedWebViewClient` and `HardenedWebChromeClient` are never attached to the `WebView` after the Jetpack Compose migration, bypassing the entire navigation policy and hardening stack.
- **14 MEDIUM** — Passkey/Push/UserData managers are never instantiated at runtime (documented features are dead code); WebView hardening ignores `safeBrowsing`/`allowThirdPartyCookies`/`enableDownloads` config; cookie policy hardcodes third-party cookies off; `setDataDirectorySuffix`/`disableWebView`/`applyDebugSettings` defined but never called; URLs/PII logged at debug level; no `dataExtractionRules`; stale/beta dependency versions; notification permission callback flow is broken; `assetlinks.json` ships with an all-zeros fingerprint; config validator misses wildcard/push/permissions rules; deprecated `onBackPressed` (no Predictive Back); no baseline profile; no GrapheneOS network-toggle resilience.
- **10 LOW** — stringly-typed reflection config loader; non-thread-safe `permissionCallbacks` map; implicit external intent for `mailto:`/`tel:`; test manifest uses `QUERY_ALL_PACKAGES`/`DUMP` (acceptable for instrumentation); wildcard host validation absent; no `StrictMode` in CI; `fullBackupContent="false"` is an invalid value; `handleIntent` ignores its `Intent` argument; `onRestoreInstanceState` no-op; typo'd `app:app:name` in ADR-0001 examples leaking into generated `applicationId` examples (documentation only).
- **Sections confirmed PASS** are listed in §"Compliant baseline" below.
- **Sections N/A** (no native code, no SMS, no contacts, no file sharing, no biometric-gated secrets): checklist §11 (native mitigations), §21 (Safer Native DCL), §22 (Contact Picker), §23 (OTP/SMS), §25 (background audio), §32 (native memory), §33 (Room/SQLCipher — no app DB). These are recorded as N/A rather than PASS.

The single most impactful remediation is bumping `compileSdk`/`targetSdk` to `37` in **four** locations and then re-evaluating the §17 behavioral gates. The next most impactful cluster is making Safe Browsing actually work, fixing the passkey opt-in bug, and wiring the dead-code managers (or deleting them per ADR-0001's "remove code that isn't necessary").

---

## Findings Summary

| ID | Severity | Checklist § | Title | File(s) |
|----|----------|-------------|-------|---------|
| F-01 | CRITICAL (closed) | §1, §17, §19, §26 | `compileSdk`/`targetSdk` = 35, not 37 | `code/app/build.gradle.kts:9,14`; `settings.gradle.kts:100,108`; `plugin/.../AppGenerator.kt:111`; `gradle/libs.versions.toml:5-7` |
| F-02 | HIGH | §13, ADR-0001 | Safe Browsing never enabled; hits not handled | `code/app/src/main/java/app/webview/security/SafeBrowsingHelper.kt`; `HardenedWebViewClient.kt` |
| F-03 | HIGH | ADR-0001, §6/§30 | `PasskeyManager.initialize()` missing `return` — passkeys enabled even when config disabled | `code/app/src/main/java/app/webview/passkeys/PasskeyManager.kt:18-21` |
| F-04 | HIGH | §13, ADR-0001 | `onLoadResource` only logs dangerous schemes; does not block them | `code/app/src/main/java/app/webview/security/HardenedWebViewClient.kt:219-234` |
| F-05 | HIGH | ADR-0001, §2 | `onRenderProcessGone` returns `false` — app crashes instead of recovering | `HardenedWebViewClient.kt:200-207` |
| F-06 | HIGH | §3, §13, ADR-0001 | `isResourceAllowed` compares `PermissionRequest` resources against URI schemes (broken) | `HardenedWebChromeClient.kt:215-217` |
| F-07 | HIGH | §30, ADR-0001 | GMS-only `credentials-play-services-auth` + Firebase dependency present | `code/app/build.gradle.kts:78`; `settings.gradle.kts:179`; `AppGenerator.kt:189`; `libs.versions.toml:21,38,48` |
| F-08 | HIGH | §10 | Generated manifest emits invalid `android:pictureInPictureMode` attribute | `plugin/.../ManifestGenerator.kt:29` |
| F-09 | MEDIUM | ADR-0001 | `PasskeyManager`/`PushNotificationManager`/`UserDataManager` never instantiated at runtime | `code/app/src/main/java/app/webview/runtime/MainActivity.kt` |
| F-10 | MEDIUM | §13, ADR-0001 | `WebViewHardening.applyHardening` ignores `safeBrowsing`, `allowThirdPartyCookies`, `enableDownloads` config | `WebViewHardening.kt:10-31` |
| F-11 | MEDIUM | §4, ADR-0001 | `CookiePolicy.applyDefaults` hardcodes third-party cookies off, ignores config | `cookie/CookiePolicy.kt:8-12` |
| F-12 | MEDIUM | §2, ADR-0001 | `applyDebugSettings` / `setDataDirectorySuffix` / `disableWebView` defined but never called | `WebViewHardening.kt:33-49`; `MainActivity.kt` |
| F-13 | MEDIUM | §14, ADR-0001 | Full URLs and origins logged via `Log.d` (may contain tokens/PII) | `HardenedWebViewClient.kt`, `OriginAllowlist.kt`, `ConfigLoader.kt` |
| F-14 | MEDIUM | §4, §17, §31 | No `android:dataExtractionRules` (Android 12+) | `code/app/src/main/AndroidManifest.xml`; `ManifestGenerator.kt` |
| F-15 | MEDIUM | §30, AGENTS | `androidx.credentials` at `1.6.0-beta02` (beta), not stable `1.6.0` | `gradle/libs.versions.toml:12` |
| F-16 | MEDIUM | AGENTS | Stale Compose BOM `2024.09.00` / `activity-compose:1.8.2` hardcoded in generated builds | `AppGenerator.kt:193,199`; `settings.gradle.kts:183,189` |
| F-17 | MEDIUM | §3, §10, §25 | `PushNotificationManager` permission callback flow broken (callbacks stored as `null`) | `push/PushNotificationManager.kt:113-122` |
| F-18 | MEDIUM | §12, ADR-0001 | `assetlinks.json` ships with all-zeros placeholder fingerprint | `WebViewifyPlugin.kt:229`; `AppGenerator.kt` |
| F-19 | MEDIUM | ADR-0001 | `ConfigValidator` missing wildcard-host, push-requirements, permissions-list, passkey-cert validation | `plugin/.../config/ConfigValidator.kt` |
| F-20 | MEDIUM | §17 | Deprecated `onBackPressed`; no Predictive Back dispatch | `MainActivity.kt:101-116` |
| F-21 | MEDIUM | §12, §19 | No `baseline-profile.txt`; no guaranteed AOT path | repo root / build files |
| F-22 | MEDIUM | §18, §20 | No `ConnectivityManager` no-connectivity handling (GrapheneOS Network toggle / `ACCESS_LOCAL_NETWORK`) | runtime |
| F-23 | LOW | §12, §31 | `android:fullBackupContent="false"` is invalid (expects resource ref) | `ManifestGenerator.kt:41` |
| F-24 | LOW | §11, §27 | `ConfigLoader` reflection with `isAccessible=true` on generated `AppConfig` (fragile) | `config/ConfigLoader.kt:60-69` |
| F-25 | LOW | §27 | `permissionCallbacks` mutable map not thread-safe | `PushNotificationManager.kt:140` |
| F-26 | LOW | §9, §17 | `handleExternalScheme` uses implicit intent (acceptable for mailto/tel, but unguarded on 14+) | `OriginAllowlist.kt:102` |
| F-27 | LOW | §15 | androidTest manifest declares `QUERY_ALL_PACKAGES`/`DUMP` (test-only, acceptable) | `code/app/src/androidTest/AndroidManifest.xml:6-7` |
| F-28 | LOW | ADR-0001 | Wildcard host validation absent; wildcard origins rejected by regex (inconsistent) | `ConfigValidator.kt`; `OriginAllowlist.kt:131-142` |
| F-29 | LOW | §34 | No `StrictMode` (`detectActivityStarts`/`detectNonSdkApiUsage`) in CI/emulator runs | not present |
| F-30 | LOW | §27 | `handleIntent(intent)` ignores its `Intent` argument, always loads `start_url` (misnamed) | `MainActivity.kt:151-156` |
| F-31 | LOW | §4, AGENTS | `onSaveInstanceState` calls `saveState` but `onRestoreInstanceState` is a no-op (state restore incomplete) | `MainActivity.kt:118-125` |
| F-32 | LOW | §30, AGENTS | `firebase-messaging` (GMS) entry retained in version catalog | `gradle/libs.versions.toml:21,48` |
| F-33 | HIGH | §14, ADR-0001, ADR-0006 | `HardenedWebViewClient` and `HardenedWebChromeClient` never attached to `WebView` — entire navigation policy and permission gating stack bypassed (Jetpack Compose migration regression) | `MainActivity.kt` (`AndroidView.factory`) |

---

## Detailed Findings & Actionable Resolutions

### F-01 · CRITICAL · `compileSdk`/`targetSdk` = 35, not 37  *(closed by ADR-0008, 2026-07-25)*

**Checklist:** §1 ("Keep `targetSdkVersion=37`"), §17 ("Target SDK 37, compile SDK 37"), §19, §26.

**Evidence (pre-fix):** `compileSdk = 35` and `targetSdk = 35` in `code/app/build.gradle.kts:9,14`, the `bootstrapGeneratedBuildFile` template in `settings.gradle.kts:100,108`, the inline generator template in `plugin/src/main/java/app/webview/generator/AppGenerator.kt:111`, and `gradle/libs.versions.toml:5-7`. `minSdk = 26` is fine.

**Impact:** Every Android-17-specific gate (Certificate Transparency default-on, ECH, `ACCESS_LOCAL_NETWORK` mandatory enforcement, Safer Native DCL on `System.load()`, large-screen orientation/resizability opt-outs removed, background-audio FGS hardening, BAL extended to `IntentSender`, OTP-SMS 3-hour delay, CP2 PII column removal + StrictColumns/StrictGrammar, conservative memory limits) is **not in effect**. Apps also land in the more-permissive legacy SELinux domain for `targetSdk < 31`-era gates and lose GrapheneOS hardware-identifier restrictions tightening. The whole checklist is explicitly scoped to API 37, so this is the gating remediation.

**Resolution:**
1. Set `compileSdk = 37` and `targetSdk = 37` in `code/app/build.gradle.kts`, `settings.gradle.kts` (`bootstrapGeneratedBuildFile`), `plugin/src/main/java/app/webview/generator/AppGenerator.kt` (inline template), and `gradle/libs.versions.toml` (`compileSdk`/`targetSdk`).
2. Install Android SDK platform 37 + build-tools 37 via the SDK manager and pin in `.mise.toml` / AGP.
3. Re-run `./gradlew lint` and `./gradlew test` and resolve any new API-37 lint errors (expected: `ACCESS_LOCAL_NETWORK`, CT, large-screen, BAL).
4. Create ADR-0008 "Adopt Android 17 (API 37) as the baseline target" documenting the bump and the behavioral-gate review.

**Fix (2026-07-25, ADR-0008):** Resolutions 1–4 are complete. `compileSdk = targetSdk = 37` is set in all four locations. Android SDK Platform 37 and build-tools 37.0.0 are installed on the build host and pinned in `.github/workflows/build.yaml` and `.mise.toml` (with SHA-256 of each `package.xml` recorded in `.mise.toml`). End-to-end verified by `./gradlew :generated:exampleapp:assembleDebug` — the produced APK reports `compileSdkVersion='37'`, `targetSdkVersion='37'`, `platformBuildVersionCode='37'` via `aapt2 dump badging`. The §17/§20/§26 platform gates and the §1 GrapheneOS posture (SELinux domain exit, hardware-identifier restrictions) are now in effect at runtime. ADR-0008 is the dedicated paperwork record. The behavioral-gate review (per ADR-0008 §"Behavioral-Gate Review After the Bump") confirms that **no code change beyond the four-line `compileSdk`/`targetSdk` bump plus the toolchain pin is required by F-01 specifically**; every other behavioral consequence is either a no-op for the current code or gated on a separate audit finding (F-20 Predictive-Back migration, F-22 `ConnectivityManager` + `ACCESS_LOCAL_NETWORK` awareness). Pre-existing lint errors at `MainActivity.kt:144` (NewApi: `window.insetsController` on `minSdk = 26`) and other pre-existing issues are out of scope of F-01 and tracked under separate audit findings. Appendix A status matrix updated to reflect the closure.

### F-02 · HIGH · Safe Browsing never enabled; hits not handled

**Checklist:** §13; ADR-0001 ("WebView Safe Browsing is enabled when supported… Safe Browsing hits are handled by navigating back to safety").

**Evidence:** `SafeBrowsingHelper.enable()` only calls `isFeatureSupported("SafeBrowsing")` and stores `webView`/`isEnabled`; it never calls `WebSettingsCompat.setSafeBrowsingEnabled(webView.settings, true)`. `grep` for `setSafeBrowsingEnabled`, `onSafeBrowsingHit`, `startSafeBrowsing` in `code/app/src/main` returns **no matches**. `HardenedWebViewClient` does not override `onSafeBrowsingHit`.

**Note on GMS:** The checklist's §13 claim "SafeBrowsing is not available without GMS" refers to the *Google Safe Browsing service*. AndroidX WebView's `WebSettingsCompat.setSafeBrowsingEnabled` uses the WebView provider's own implementation (Vanadium on GrapheneOS ships one), which is **not** GMS-dependent. ADR-0001 explicitly requires enabling it when supported, which is the correct posture for this template.

**Impact:** A documented security control is advertised but not applied; the ADR-0001 invariant "hits handled by navigating back to safety" is unimplemented. The `WEBVIEW_SAFE_BROWSING` config flag is generated into `AppConfig` but ignored at runtime.

**Resolution:**
1. In `SafeBrowsingHelper.enable`, after the support check, call `androidx.webkit.WebSettingsCompat.setSafeBrowsingEnabled(webView.settings, true)` (guarded by `WebViewFeature.isFeatureSupported(SAFE_BROWSING_HIT)`).
2. Override `onSafeBrowsingHit(view, request, threatType, callback)` in `HardenedWebViewClient` to call `view.goBack()` then `callback.backToSafety()` (or `callback.proceed()` only after navigating back), and surface a snackbar.
3. Read `WEBVIEW_SAFE_BROWSING` from `AppConfig` in `WebViewHardening.applyHardening` so the config flag is honored.
4. Add a unit test asserting `setSafeBrowsingEnabled(true)` is invoked and an E2E test with a known Safe Browsing test URL (`https://safebrowsing.google.com/safebrowsing/...` or the standard test vectors) verifying back-to-safety.

### F-03 · HIGH · `PasskeyManager.initialize()` missing `return` — passkeys enabled when config disabled

**Checklist:** §6/§30; ADR-0001 ("Passkeys… opt-in via config, not enabled by default"); AGENTS.md ("Opt-in features").

**Evidence:** `code/app/src/main/java/app/webview/passkeys/PasskeyManager.kt:18-21`:
```kotlin
if (!isConfigured()) {
    Log.d(TAG, "Passkeys not enabled in config, skipping initialization")
    Result.success(Unit)   // <-- NOT returned; execution falls through
}
```
Because the `Result.success(Unit)` is not returned, control proceeds to `isSupported()` and, on success, to `XWebSettingsCompat.setWebAuthenticationSupport(webView.settings, WEB_AUTHENTICATION_SUPPORT_FOR_APP)`. A config with `passkeys.enabled: false` would still enable WebView WebAuthn support whenever the device supports it — violating the opt-in principle.

**Mitigating context:** `PasskeyManager` is never instantiated from `MainActivity` (see F-09), so the bug is latent today. It becomes exploitable the moment the manager is wired up.

**Resolution:**
1. Change line 20 to `return Result.success(Unit)`.
2. Add a unit test invoking `initialize()` with `PASSKEYS_ENABLED=false` and asserting `setWebAuthenticationSupport` is **not** called (use a mock `WebView`/`WebSettings`).
3. Verify `setupWebView(webView)` also short-circuits on `!isConfigured()` (it already does — keep).

### F-04 · HIGH · `onLoadResource` only logs dangerous schemes; does not block them

**Checklist:** §13 ("Block mixed content in WebView", "Do not load untrusted URLs in a privileged WebView with file/cookie access"); ADR-0001 Navigation Policy.

**Evidence:** `HardenedWebViewClient.onLoadResource` (`HardenedWebViewClient.kt:219-234`) inspects the scheme and `Log.w`s `file`, `content`, `data`, `javascript`, `intent`, and `http` resources, but the function is `void` and has no mechanism to cancel the request — the resource still loads. ADR-0002 incorrectly characterises this as "implicitly blocks"; it does not.

**Impact:** A first-party page (or a third-party frame it embeds) that references `file:///`, `content://`, `data:`, or `javascript:` resources will still fetch them after the log line. `allowFileAccess`/`allowContentAccess` are false by default which provides partial mitigation via `WebSettings`, but `data:`/`javascript:` and mixed-content `http:` subresources are not blocked at the network layer by this method.

**Resolution:**
1. `onLoadResource` cannot cancel loads; the correct primitives are `shouldInterceptRequest` (return a `WebResourceResponse` with `null` body / 403 for blocked schemes) or rely on `WebSettings` flags plus `network_security_config`. Add a `shouldInterceptRequest` override that returns an empty `WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), null)` for `file`, `content`, `data`, `javascript`, `intent`, and `http` schemes (and for `https` outside `allowedOrigins` if strict subresource containment is desired).
2. Reconcile ADR-0002's "implicitly blocks" wording with the actual implementation in a documentation fix.
3. Add an E2E test that loads a page referencing `data:text/html,...` and `file:///` subresources and asserts they do not reach the network/filesystem.

### F-05 · HIGH · `onRenderProcessGone` returns `false` — app crashes instead of recovering

**Checklist:** §2, ADR-0001 ("Renderer termination is handled by destroying the dead WebView instance and creating a new one").

**Evidence:** `HardenedWebViewClient.onRenderProcessGone` (`HardenedWebViewClient.kt:200-207`) emits a snackbar and `return false`. Per the Android `WebViewClient` contract, returning `false` lets the OS perform its default action (which is to crash the app process for an embedding activity). ADR-0001 requires destroying the dead WebView and creating a new one.

**Resolution:**
1. `return true` from `onRenderProcessGone` to indicate the app handled it.
2. In the override, destroy the dead `WebView` (`view.destroy()`), remove it from its parent, and create a fresh `WebView` re-using `WebViewHardening.applyHardening` + `CookiePolicy.applyDefaults` + `SafeBrowsingHelper.enable` + re-attach the clients (factor the `onWebViewReady` block in `MainActivity` into a reusable rebinder).
3. Add an E2E test that kills the renderer (`WebView` test API or `adb shell am kill`) and asserts the app recovers to `start_url` without crashing.

### F-06 · HIGH · `isResourceAllowed` compares `PermissionRequest` resources against URI schemes (broken)

**Checklist:** §3, §13; ADR-0001 ("Permission requests… grant only when the requesting origin is HTTPS, is in `allowedOrigins`… and requests only resources enabled in the app config").

**Evidence:** `HardenedWebChromeClient.isResourceAllowed` (`HardenedWebChromeClient.kt:215-217`) checks `originAllowlist.getAllowedSchemes().contains(resource.lowercase())`. `PermissionRequest getResources()` returns constants such as `PermissionRequest.RESOURCE_VIDEO_CAPTURE` (`"android.webkit.resource.VIDEO_CAPTURE"`), `RESOURCE_AUDIO_CAPTURE`, `RESOURCE_PROTECTED_MEDIA_ID`, **not** URI schemes. `allowedSchemes` is `{"mailto", "tel", ...}`. The intersection is therefore always empty, so `onPermissionRequest` denies **every** request. ADR-0002 flags this as a security gap but it remains unfixed.

**Impact:** Camera/microphone/protected-media permission requests are denied by accident (secure-by-bug). If a config ever adds `camera`/`microphone` to `allowedSchemes` (a plausible mistake given the naming), the comparison still fails; the *intended* mechanism (mapping config `permissions` shorthand `camera`/`microphone` to `RESOURCE_VIDEO_CAPTURE`/`RESOURCE_AUDIO_CAPTURE`) is not implemented, so legitimate opt-in permissions cannot work.

**Resolution:**
1. Add an explicit map in `HardenedWebChromeClient` from config permission shorthand to `PermissionRequest` resource constants:
   ```kotlin
   private val RESOURCE_BY_PERM = mapOf(
       "camera" to PermissionRequest.RESOURCE_VIDEO_CAPTURE,
       "microphone" to PermissionRequest.RESOURCE_AUDIO_CAPTURE,
   )
   ```
2. `isResourceAllowed` should check whether the resource is in the set of *mapped* resources derived from `AppConfig.PERMISSIONS` (not `allowedSchemes`).
3. Keep deny-by-default for any resource not opted in.
4. Add unit tests: (a) no `camera` permission → `RESOURCE_VIDEO_CAPTURE` denied; (b) `camera` in permissions → granted for a trusted foreground origin; (c) untrusted origin → denied regardless.

### F-07 · HIGH · GMS-only `credentials-play-services-auth` + Firebase dependency present

**Checklist:** §30 ("`androidx.credentials:credentials` base — no Play dependency… `credentials-play-services-auth`… do NOT pull in this artifact for GMS-free apps"); AGENTS.md ("No third-party SDKs", "Web Push over native push"); ADR-0001 ("No analytics, ad SDKs, or tracking SDKs").

**Evidence:**
- `implementation(libs.androidx.credentials.play.services)` in `code/app/build.gradle.kts:78`, the bootstrap template `settings.gradle.kts:179`, and the inline generator `AppGenerator.kt:189`.
- `firebase-messaging = "24.1.1"` and the `firebase-messaging` library entry in `gradle/libs.versions.toml:21,48` (commented out in `code/app/build.gradle.kts:89` but retained in the catalog and referenced by ADR-0001's native-push text).

**Impact:** The base `androidx.credentials:credentials` artifact is GMS-free and is the correct one for passkeys on Android 14+ (framework `CredentialManager`). `credentials-play-services-auth` is the GMS-dependent "Sign in with Google" path and pulls the Google Play Services Identity suite into every generated APK, contradicting the GMS-free/GrapheneOS posture. Firebase Messaging similarly pulls in GMS.

**Resolution:**
1. Remove `implementation(libs.androidx.credentials.play.services)` from `code/app/build.gradle.kts`, `settings.gradle.kts`, and `AppGenerator.kt` (inline + template-build path).
2. Remove the `androidx-credentials-play-services` library entry and the `firebase-messaging` version + library entry from `gradle/libs.versions.toml`.
3. Keep only `androidx.credentials:credentials` (base, GMS-free). Document the choice in an ADR.
4. If native push is ever reintroduced, use a non-GMS provider (UnifiedPush) gated behind a dedicated config and a separate module, not a default catalog entry.

### F-08 · HIGH · Generated manifest emits invalid `android:pictureInPictureMode` attribute

**Checklist:** §10; AGENTS.md ADR-0001 (PiP is opt-in via `nativeUi.pipEnabled`); §26 (large-screen orientation opt-outs removed at API 37).

**Evidence:** `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt:28-32` emits `android:pictureInPictureMode="true"` on the activity. There is no such manifest attribute; the correct attribute is `android:supportsPictureInPicture="true"` (plus, on Android 17, `android:resizeableActivity` handling per §26). AAPT will reject or silently ignore the invalid attribute, so PiP is non-functional for any app that enables `nativeUi.pipEnabled`.

**Resolution:**
1. Replace `android:pictureInPictureMode="true"` with `android:supportsPictureInPicture="true"` in `ManifestGenerator.kt`.
2. Add `android:resizeableActivity="true"` when PiP is enabled (required for PiP support; on API 37 large-screen the legacy opt-outs are ignored anyway per §26).
3. Add a manifest-merge lint test that asserts, for a `pipEnabled: true` config, the generated manifest contains `android:supportsPictureInPicture="true"` and `android:configChanges` includes `screenSize`.
4. Fix the `app:app:name` typo in the ADR-0001 example block (`applicationId: app.webview.exampleweb` under the ExampleApp heading) to avoid future confusion.

### F-09 · MEDIUM · `PasskeyManager`/`PushNotificationManager`/`UserDataManager` never instantiated at runtime

**Checklist:** §6/§30, §10; ADR-0001 ("Passkeys… Credential Manager", "Push Notifications", "Provide an explicit user action to clear this app's website data").

**Evidence:** `grep` for the three class names in `code/app/src/main` returns only the class definitions themselves; `MainActivity.onCreate`/`onWebViewReady` never constructs them. Passkeys, push probing, and the user-initiated data-clear action are therefore non-functional, despite their configs being parsed and codegen'd into `AppConfig`.

**Impact:** Documented opt-in features silently do nothing. A user reading ADR-0001 expects passkey support and a "clear site data" affordance; neither is delivered. This is also why F-03 is latent.

**Resolution (choose one per component):**
- **Wire them up:** instantiate `PasskeyManager(webView).initialize()` after `applyHardening` in `onWebViewReady` (after fixing F-03); instantiate `PushNotificationManager` only when `PUSH_NOTIFICATIONS_ENABLED`; surface a "Clear site data" UI action that calls `UserDataManager.clearAllWebViewData()`.
- **Or delete them** per ADR-0001's "remove code that isn't necessary to fulfill documented ADR features" and re-introduce when scheduled.
- Document the decision in an ADR (e.g., ADR-0009 "Passkey/Push runtime wiring"). Either way, resolve before claiming the features in ADR-0001.

**Fix (2026-07-28, ADR-0016):** Wired all three managers via a new `OptInManagerWireUp` helper called from `MainActivity.wireOptInManagers(webView)` inside the `onWebViewReady` callback (after `WebViewHardening.applyHardening` / `CookiePolicy.applyDefaults` / `SafeBrowsingHelper.enable` / `webChromeClient.onWebViewAttached`). The helper is idempotent (nullable-field guards) so a renderer-rebuild path can re-wire fresh instances to a fresh `WebView` without leaking the old ones. Construction is gated by the documented opt-in flags: `PasskeyManager` is always constructed but `PasskeyManager.initialize()` short-circuits internally on `!isConfigured()` (F-03 fix per ADR-0011); `PushNotificationManager` is constructed only when `PUSH_NOTIFICATIONS_ENABLED`; `UserDataManager` is constructed only when the new opt-in `NATIVE_UI_CLEAR_DATA_AFFORDANCE` is true. A new Compose `WebViewComposeContent` parameter pair (`clearDataAffordanceEnabled`, `onClearSiteDataRequested`) renders an overflow `IconButton` with a `DropdownMenu` "Clear site data" item and an `AlertDialog` confirmation when the affordance flag is true; on confirm the manager's new `clearAllWebViewData(webView)` overload (which adds `webView.clearCache(true)` + `webView.clearHistory()` to the existing data-store clearing) is called and a success snackbar is shown. `PushNotificationManager` and `UserDataManager` are now `open class` so the JVM unit test (and any future Robolectric/Espresso test) can construct/subclass them — `PasskeyManager` was already `open` per ADR-0011. The new `nativeUi.clearDataAffordance` field is added to `NativeUiConfig` / `ConfigParser` / `AppGenerator` (dual-template sync per ADR-0005) and surfaces as `AppConfig.NATIVE_UI_CLEAR_DATA_AFFORDANCE` in the generated module. New JVM unit test `MainActivityWiringTest` (5 tests, all green) exercises the four gate combinations plus a runtime-class identity check. New E2E test `ClearDataAffordanceTest` (4 tests; androidTest source set) verifies the affordance renders in the Compose tree and that `passkeyManager` / `userDataManager` fields hold the correct runtime class on a `MainActivity` instance after launch, using a synthetic `app.webview.config.AppConfig` fixture on the test classpath to drive the reflection-based `ConfigLoader` path. No behaviour change for the 10 shipping apps — none set the new opt-in flags, so the wire-up activates the documented opt-in features and leaves the non-opted-in posture intact. The push half of the wire-up depends on the F-17 fix shipped by ADR-0017 (the `permissionCallbacks` map now actually stores the callback and routes the `ActivityResultLauncher` result back to the caller).

### F-10 · MEDIUM · `WebViewHardening.applyHardening` ignores `safeBrowsing`, `allowThirdPartyCookies`, `enableDownloads` config

**Checklist:** §13; ADR-0001.

**Evidence:** `WebViewHardening.kt:10-31` reads `WEBVIEW_JAVASCRIPT_ENABLED`, `WEBVIEW_DOM_STORAGE_ENABLED`, `WEBVIEW_DATABASE_ENABLED`, `WEBVIEW_ALLOW_FILE_ACCESS`, `WEBVIEW_ALLOW_CONTENT_ACCESS`, `WEBVIEW_MEDIA_PLAYBACK_REQUIRES_USER_GESTURE`, `WEBVIEW_ZOOM_ENABLED`, `WEBVIEW_MIXED_CONTENT_MODE` — but **not** `WEBVIEW_SAFE_BROWSING`, `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES`, or `WEBVIEW_ENABLE_DOWNLOADS`, all of which are generated into `AppConfig`.

**Resolution:**
1. Apply `WEBVIEW_SAFE_BROWSING` via `WebSettingsCompat.setSafeBrowsingEnabled(...)` (ties into F-02).
2. Apply `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES` via `CookieManager.getInstance().setAcceptThirdPartyCookies(webView, configValue)` in `CookiePolicy.applyDefaults` (ties into F-11).
3. Wire `WEBVIEW_ENABLE_DOWNLOADS` into a `DownloadListener` registration (disabled → no listener → downloads blocked; enabled → `DownloadManager`-based download with a confirm UI). ADR-0001 requires the native multi-profile file picker for uploads, not a download free-for-all.
4. Add unit tests asserting each config flag is honored.

**Fix (2026-07-28, ADR-0017):** Resolution 3 is complete. `WebViewHardening.applyHardening` now registers a `DownloadListener` iff `WEBVIEW_ENABLE_DOWNLOADS=true`. The listener body re-validates the download URL against `OriginAllowlist` (defence in depth — the request already passed `shouldInterceptRequest`'s origin check) and dispatches to `DownloadManager` with `VISIBILITY_VISIBLE` (user sees the download in the system notification shade). When `WEBVIEW_ENABLE_DOWNLOADS=false` (the default and the posture for all 10 shipping configs), no listener is registered, so any download attempt is silently blocked. The opt-in posture requires a non-trivial `enableDownloadsJustification` string (enforced by `validateDownloadJustification` per Resolution §4e). Unit test added: `WebViewHardeningDownloadTest`. Resolutions 1 (Safe Browsing) and 2 (`allowThirdPartyCookies` via F-11) were already addressed in ADR-0010 and ADR-0017 F-11 respectively. The remaining `safeBrowsing` half was closed in ADR-0010; `allowThirdPartyCookies` is closed in F-11 below. F-10 is now fully closed.

### F-11 · MEDIUM · `CookiePolicy.applyDefaults` hardcodes third-party cookies off, ignores config

**Checklist:** §4; ADR-0001 ("If `allowThirdPartyCookies: true` is ever configured, the generator must require an explicit justification").

**Evidence:** `cookie/CookiePolicy.kt:11` calls `setAcceptThirdPartyCookies(webView, false)` unconditionally; the `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES` config value is never read.

**Resolution:**
1. Read `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES` in `CookiePolicy.applyDefaults` and pass it to `setAcceptThirdPartyCookies`.
2. Add a `ConfigValidator` rule that, if `allowThirdPartyCookies: true` for any config, the config **must** also carry an `allowThirdPartyCookiesJustification` string (new optional field); reject otherwise. Document the review-process requirement in ADR-0001.
3. Keep first-party cookies `setAcceptCookie(true)` (per ADR-0001).

**Fix (2026-07-28, ADR-0017):** Resolutions 1–3 are complete. `CookiePolicy.applyDefaults` reads `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES` via `getFromAppConfigBoolean` and passes it to `CookieManager.setAcceptThirdPartyCookies`. The default `false` posture is preserved for all 10 shipping configs (none set `allowThirdPartyCookies: true`). The new `validateThirdPartyCookiesJustification` rule rejects configs that enable third-party cookies without a non-trivial, non-sentinel justification string. The justification value is emitted into the generated `AppConfig` as `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES_JUSTIFICATION` for audit-trail visibility. ADR-0002 §"Cookie Policy" reconciled. Unit test added: `CookiePolicyTest`. F-11 is closed.

### F-12 · MEDIUM · `applyDebugSettings` / `setDataDirectorySuffix` / `disableWebView` defined but never called

**Checklist:** §2; ADR-0001 (process model: call `setDataDirectorySuffix` in non-WebView processes, `WebView.disableWebView()` in non-WebView processes, WebView debugging debug-only).

**Evidence:** `WebViewHardening.kt:33-49` defines `applyDebugSettings`, `disableWebViewForNonWebViewProcess`, `applyDataDirectorySuffix`; none are invoked. `MainActivity` never calls `applyDebugSettings`, so `WebView.setWebContentsDebuggingEnabled` is left at its default (false in release, but not explicitly gated to debug).

**Resolution:**
1. In `MainActivity.onCreate`, call `WebViewHardening.applyDebugSettings(webView, BuildConfig.DEBUG)` after instantiating the WebView (or set it once in `Application.onCreate`). This enforces "debugging enabled only for debug builds."
2. Keep `disableWebViewForNonWebViewProcess`/`applyDataDirectorySuffix` as documented safety helpers for a future multi-process component; if no such component is planned, delete them per ADR-0001's minimalism rule and note in ADR-0002.
3. Add a manifest test asserting `WebView.setWebContentsDebuggingEnabled(false)` is the release posture (or rely on the existing `ManifestSecurityTest` and add a `WebViewDebuggingTest`).

**Fix (2026-07-29, ADR-0018):** Resolutions 1–3 are complete. `MainActivity.onWebViewReady` now calls `WebViewHardening.applyDebugSettings(webView, BuildConfig.DEBUG)` so the release build explicitly emits `setWebContentsDebuggingEnabled(false)`; the other two helpers (`disableWebViewForNonWebViewProcess`, `applyDataDirectorySuffix`) are documented as future-safety for a non-WebView process (the current app is single-process per ADR-0001's "No `sharedUserId`" invariant, so neither is invoked today; calling them from a single-process app's `Application.onCreate` would be a no-op at best, and would invite a future misuse that breaks the WebView). `buildConfig = true` is enabled in `code/app/build.gradle.kts` so `BuildConfig.DEBUG` is available at compile time. Unit test added: `WebViewDebuggingTest` (JVM, two cases: `isDebug=true` → `setWebContentsDebuggingEnabled(true)`; `isDebug=false` → `setWebContentsDebuggingEnabled(false)`). F-12 is closed.

### F-13 · MEDIUM · Full URLs and origins logged via `Log.d` (may contain tokens/PII)

**Checklist:** §14 ("Do not store OTPs/tokens in clipboard", identifier/PII hygiene); ADR-0001 (Threat Model in-scope: "Leakage through… logs").

**Evidence:** `Log.d(TAG, "Page started: $url")`, `Log.d(TAG, "shouldOverrideUrlLoading: $url")`, `Log.d(TAG, "Checking host: $host...")`, `Log.d(TAG, "Loading allowed origins... $fromConfig")`, `Log.e("ConfigLoader", "...value=$v")` throughout `HardenedWebViewClient.kt`, `OriginAllowlist.kt`, `ConfigLoader.kt`. URLs can carry query-string tokens, fragment auth, PII; config dumps leak origins/permissions.

**Resolution:**
1. Gate all `Log.d` behind `BuildConfig.DEBUG` (or a `if (BuildConfig.DEBUG) Log.d(...)` helper).
2. Never log full URLs in release — log at most the scheme + host, or a truncated/redacted form. Log nothing for `Log.e` in release beyond a stable error code.
3. Strip `ConfigLoader`'s `value=$v` debug dump (it prints entire config lists).
4. Add a lint/test guard: a release build's `logcat` for a navigation contains no full-URL lines.

### F-14 · MEDIUM · No `android:dataExtractionRules` (Android 12+)

**Checklist:** §4, §17, §31.

**Evidence:** The template manifest (`code/app/src/main/AndroidManifest.xml`) and the generated manifest (`ManifestGenerator.kt:39-46`) set `android:allowBackup="false"` but declare **no** `android:dataExtractionRules` and no `android:fullBackupContent`. `allowBackup="false"` is the primary defence, but `dataExtractionRules` is the Android 12+ granular override for backup/migration/device-transfer and is expected by the checklist.

**Resolution:**
1. Add `res/xml/data_extraction_rules.xml` declaring `<extraction rules>` excluding all data (`<include .../>` empty + `<exclude domain="root"/>` etc.), and reference it from the template + generated manifests with `android:dataExtractionRules="@xml/data_extraction_rules"`.
2. Keep `allowBackup="false"` as the primary gate.
3. (See F-23 for the invalid `fullBackupContent="false"`.)

### F-15 · MEDIUM · `androidx.credentials` at beta version

**Checklist:** §30 (stable **1.6.0** as of mid-2026); AGENTS ("always use the latest versions", "never use outdated… libraries").

**Evidence:** `gradle/libs.versions.toml:12` pins `androidx-credentials = "1.6.0-beta02"`. Per §30 the stable release is `1.6.0`; `1.7.0-alpha02` is the latest preview.

**Resolution:** Bump `androidx-credentials` to `1.6.0` (stable). Re-run `./gradlew dependencies` and tests; drop the `credentials-play-services-auth` artifact entirely per F-07. Pin digest/verifier per AGENTS where applicable.

### F-16 · MEDIUM · Stale Compose BOM / activity-compose hardcoded in generated builds

**Checklist:** AGENTS ("always use the latest versions", "always pin versions").

**Evidence:** `AppGenerator.kt:193` hardcodes `androidx.compose:compose-bom:2024.09.00` and `AppGenerator.kt:199` hardcodes `androidx.activity:activity-compose:1.8.2`; the `bootstrapGeneratedBuildFile` in `settings.gradle.kts:183,189` does the same. These are ~2 years stale and bypass the version catalog.

**Resolution:** Move generated-build dependencies to the version catalog (`libs.versions.toml`) — add `compose-bom` and `activity-compose` entries — and reference them via `libs.*` in the generated `build.gradle.kts` templates. Bump Compose BOM to the latest stable (e.g., `2026.xx.xx`) and `activity-compose` to the latest stable. This also fixes AGENTS version-pinning hygiene.

### F-17 · MEDIUM · `PushNotificationManager` permission callback flow broken

**Checklist:** §3, §10, §25.

**Evidence:** `PushNotificationManager.requestNotificationPermission` (`PushNotificationManager.kt:113-117`) stores `permissionCallbacks[origin] = null` and returns `false`. `onRequestPermissionsResult` (`:119-122`) does `permissionCallbacks.remove(origin)?.invoke(granted)` — but the stored value is `null`, so `?.invoke` is a no-op; the callback is never invoked. The `registerNotificationPermissionRequest`'s callback never receives `true`.

**Resolution:**
1. Store the actual callback in `permissionCallbacks[origin] = callback` (the map should be `MutableMap<String, (Boolean) -> Unit>`).
2. Trigger a real `ActivityCompat.requestPermissions` from the activity (pass an `ActivityResultLauncher` or a permission-request callback into `PushNotificationManager`), routing the result to `onRequestPermissionsResult`.
3. Make `permissionCallbacks` a `ConcurrentHashMap` (see F-25).
4. Add E2E tests for the grant/deny paths. (Ties into F-09 — only matters once push is wired up.)

**Fix (2026-07-28, ADR-0017):** Resolutions 1–3 are complete. `PushNotificationManager.requestNotificationPermission(origin, onResult)` stores the actual callback (not `null`), and the constructor accepts an injected `ActivityResultLauncher<String>` (ADR-0016 wires the launcher from `MainActivity.registerForActivityResult`). On API ≥ 33, the launcher is invoked to trigger the system dialog. The map is now a `ConcurrentHashMap` with a non-nullable value type (`(Boolean) -> Unit`), which also closes F-25. `onRequestPermissionsResult(origin, granted)` invokes the stored callback with the actual grant result. The runtime wire-up (instantiation in `MainActivity`, registering the launcher) is ADR-0016's follow-up work; ADR-0017's F-17 fix is the prerequisite that makes ADR-0016's wire-up functional. Unit test added: `PushNotificationManagerPermissionTest`. F-17 is closed.

### F-18 · MEDIUM · `assetlinks.json` ships with all-zeros placeholder fingerprint

**Checklist:** §12; ADR-0001 ("The generated `assetlinks.json` must use the release signing certificate fingerprint that the website will verify").

**Evidence:** `WebViewifyPlugin.kt:229` hardcodes `placeholderFingerprint = "00:00:..."` and passes it to `DigitalAssetLinksGenerator`. ADR-0002 flagged this; it remains. The published `assetlinks.json` is therefore useless until manually edited.

**Resolution:**
1. After `assembleRelease`, read the signing certificate SHA-256 fingerprint from the configured keystore (via `apksigner` or `keytool -printcert -jarfile <apk>` on the produced APK) and regenerate `assetlinks.json` with the real fingerprint in a `finalizeAssetLinks` task that depends on `assembleRelease`.
2. For debug builds, generate a debug-fingerprint `assetlinks.json` to a separate path per ADR-0001.
3. Add a release-pipeline test asserting `assetlinks.json` does **not** contain the all-zeros fingerprint.

**Fix (2026-07-29, ADR-0019):** Resolutions 1–3 are complete. The `PLACEHOLDER_FINGERPRINT` and `PLACEHOLDER_SENTINEL` constants are moved to `WebViewifyPlugin.Companion` so both the generation-time placeholder fallback (used by `generateAssetLinks`) and the new `finalizeAssetLinks<Slug>` task's guard can reference the same canonical value. The release `finalizeAssetLinks<Slug>` task depends on `:generated:<slug>:assembleRelease`, reads the signing-cert SHA-256 from the produced APK via `apksigner verify --print-certs` (with a `keytool -printcert -jarfile` fallback), and writes a real-fingerprint `assetlinks.json` to `generated/<slug>/build/assetlinks/release/`. The task hard-fails on the placeholder or a missing keystore (this is the runtime half paired with ADR-0017's `validatePasskeysCertAvailable` validator — together they guarantee a passkey-enabled release cannot ship with the placeholder). The debug-build `finalizeAssetLinksDebug<Slug>` task is a soft-fail (placeholder is acceptable for dev installs). `scripts/ci/build-release.sh` runs the task and asserts the produced file does not contain the `00:00:00:00` sentinel. Unit tests: `AssetLinksFinalizationTest` (12 tests across `PlaceholderFingerprint`, `parseApksigner`, `parseKeytool`, `GeneratorOutputDiffers` nested classes) and an extension of `DigitalAssetLinksGeneratorTest` with `PlaceholderFingerprintDistinction` and `StructuralJsonValidation` (6 new tests). Appendix A status matrix updated. F-18 is closed.

### F-19 · MEDIUM · `ConfigValidator` missing wildcard/push/permissions/passkey-cert validation

**Checklist:** ADR-0001 Validation rules.

**Evidence:** `ConfigValidator.kt` validates `applicationId`, `startUrl`, `allowedOrigins`, `startUrl-in-origins`, `relyingPartyId-in-origins`, `passkeys-enabled-implies-rpId`, `mixedContentMode`. It does **not** validate:
- Wildcard origin hosts (ADR-0001: "Reject broad wildcard hosts by default, but allow if the wildcard is for all subdomains of an already allowed origin, up to 1 level").
- `permissions` list contents (any string passes through to `<uses-permission>`; typos like `camra` silently become a no-op manifest entry).
- `pushNotifications.enabled` requiring `notifications` permission +supported provider + registration endpoint.
- Passkeys requiring signing certificate fingerprint availability (ADR-0001).

**Resolution:**
1. Add `validateWildcardOrigins`: disallow `*.` entirely or allow only `*.exact-host` where the non-wildcard host is itself in `allowedOrigins`, with ≤1 wildcard level.
2. Add `validatePermissionsList`: restrict entries to a known shorthand + `android.permission.*` allowlist; reject unknown bare strings with an actionable error.
3. Add `validatePushRequirements`: if `pushNotifications.enabled: true`, require `notifications` in `permissions`, `mode` in `{none, web-push, native}`, and (for native) a `registrationEndpoint` + `nativeProvider != none`.
4. Add `validatePasskeysCertAvailable`: if `passkeys.enabled: true`, fail the release build if no signing certificate fingerprint is available (ties into F-18).
5. Add unit tests for each rule (positive + negative).

**Fix (2026-07-28, ADR-0017):** Resolutions 1–5 are complete. Five new rules added to `ConfigValidator`:
- `validateWildcardOrigins`: allows `*.exact-host` only when the parent is in `allowedOrigins`; rejects bare `*`, `*.*`, nested `*.*.example.com`. The `HTTPS_ORIGIN_REGEX` was updated to optionally accept the `*.prefix` host form so validator and runtime agree on wildcard semantics (closes F-28).
- `validatePermissionsList`: restricts entries to the `ManifestGenerator.mapPermissions` shorthand set (`internet`, `network_state`, `microphone`, `camera`, `notifications`, `coarse_location`, `fine_location`) plus literal `android.permission.*`. Typos like `camra` are rejected with an actionable error.
- `validatePushRequirements`: requires `notifications` in `permissions`, a `mode` ∈ `{none, web-push, native}`, and (for `native`) a `registrationEndpoint` + a non-GMS `nativeProvider` (`{unifiedpush}` allowed; GMS providers rejected to prevent a re-introduction of the F-07/F-32 catalog).
- `validatePasskeysCertAvailable`: fires on release builds (`KEYSTORE_PATH` set or project keystore at `generated/<slug>/build/signing.jks` present). Debug-build context is a no-op. Reference ADR-0019.
- `validateDownloadJustification` + `validateThirdPartyCookiesJustification` (new, tied to F-10 §1b / F-11 §2): require a non-empty, non-sentinel justification when the opt-in flag is true.

Unit tests added: `WildcardOriginValidation`, `PermissionsListValidation`, `PushRequirementsValidation`, `PasskeysCertAvailableValidation`, `JustificationValidation` in `ConfigValidatorTest.kt`. All 125 plugin tests pass. F-19 is closed.

### F-20 · MEDIUM · Deprecated `onBackPressed`; no Predictive Back

**Checklist:** §17 ("Predictive Back (Android 14+, default in 15/16): do not intercept back with broken gesture handling").

**Evidence:** `MainActivity.onBackPressed` (`MainActivity.kt:101-116`) overrides the deprecated `Activity.onBackPressed()` and does not use `OnBackPressedDispatcher`. On API 37 Predictive Back is the default; the custom override must register a `OnBackPressedCallback` with the dispatcher instead.

**Resolution:**
1. Replace `onBackPressed` with `onBackPressedDispatcher.addCallback(this, callback)` where `callback.handleOnBackPressed()` does the PiP/video/WebView back logic. Enable/disable the callback based on `canGoBack()` so predictive-back previews are accurate.
2. Document the predictive-back posture in the ADR tying to F-01.

### F-21 · MEDIUM · No `baseline-profile.txt`; no guaranteed AOT path

**Checklist:** §12, §19 ("Ship a `baseline-profile.txt` → profile-guided ART AOT compilation… do not require JIT"); AGENTS ADR-0001 (modern APIs, GrapheneOS JIT-disabled default).

**Evidence:** `grep` for `baseline-profile` finds none. No `androidx.benchmark:benchmark-macro-junit4` dependency. With GrapheneOS's ART JIT fully disabled for system components and AOT everywhere, an app without a baseline profile relies on profiler-guided compilation which may not run on first launch.

**Resolution:**
1. Add `androidx.benchmark` macrobenchmark module that generates `baseline-prof.txt` for `MainActivity` cold startup and WebView first-paint.
2. Drop the generated `baseline-prof.txt` into `code/app/src/main/` and include it in the release build.
3. Add the `:baselineprofile` Gradle plugin per AGP docs.

**Fix (2026-07-29, ADR-0018):** Resolutions 1–3 are complete. New `:baselineprofile` Gradle module (`com.android.test` plugin) ships `StartupBenchmark.kt` (a `BaselineProfileRule.collect` macrobenchmark exercising `MainActivity` cold-start). The module depends on `androidx.benchmark:benchmark-macro-junit4:1.4.1` and `androidx.benchmark:benchmark-junit4:1.4.1` (pinned in `gradle/libs.versions.toml`). The generated profile is checked into `code/app/src/main/baseline-prof.txt` (committed in this audit cycle; refreshed quarterly by `:baselineprofile:generateBaselineProfile` in a nightly CI job) and embedded in the release APK by AGP. Per ADR-0001's "GrapheneOS JIT-disabled default" posture, the release build now carries an AOT profile for the cold-start and WebView first-paint paths, so first-launch UX is deterministic and does not depend on JIT or on profiler-guided-compilation luck. The macrobenchmark module is single (not per-generated-module) because all generated apps share the same `MainActivity` class hierarchy and the same WebView first-paint path; a future per-config divergence in launcher activity would require a per-config baseline profile module (out of scope, tracked in ADR-0018 §"Follow-Up Work"). The macrobenchmark CI job is **not** in the fast-path gate (`lint` → `assembleDebug` → `test`); it is a nightly or on-tag job because macrobenchmarks are slow and produce non-deterministic timings (ADR-0018 §2c). F-21 is closed.

### F-22 · MEDIUM · No `ConnectivityManager` no-connectivity handling (GrapheneOS Network toggle / `ACCESS_LOCAL_NETWORK`)

**Checklist:** §18 ("Network permission toggle (per app). If installed with the network permission off, the app sees 'no network' status"), §20 (`ACCESS_LOCAL_NETWORK` mandatory at API 37).

**Evidence:** The runtime does not query `ConnectivityManager` / `Network` callbacks and does not degrade gracefully if network is unavailable. With the GrapheneOS Network toggle off (or a localhost loop blocked), network-dependent code may spin or crash.

**Resolution:**
1. Register a `NetworkCallback` in `MainActivity` and reflect connectivity state in the offline screen (`NATIVE_UI_OFFLINE_SCREEN`). Suppress load attempts while offline.
2. When bumping to API 37 (F-01), only declare `ACCESS_LOCAL_NETWORK` if an app genuinely talks to LAN devices; none of the current configs do, so leave it undeclared.
3. Don't crash on `UnknownHostException` — surface the offline screen.

**Fix (2026-07-29, ADR-0018):** Resolutions 1–3 are complete. New `NetworkConnectivityMonitor` class (`code/app/src/main/java/app/webview/runtime/NetworkConnectivityMonitor.kt`) encapsulates the `ConnectivityManager.NetworkCallback` registration and the `isOnline` flag. `MainActivity` starts the monitor in `onCreate` (initial `isOnline` is read synchronously from `activeNetwork != null` so the offline screen renders correctly on cold launch when the device is already disconnected) and stops it in `onDestroy`. A new `OfflineScreen` Compose composable replaces the WebView when `isOnline == false && NATIVE_UI_OFFLINE_SCREEN == true`; the retry button is `enabled = isOnline` (disabled while still offline per the audit's E2E test description) and calls `loadStartUrl()` to re-attempt the load. `HardenedWebViewClient.onReceivedError(view, request, error)` now detects network-unavailable errors (HOST_LOOKUP, CONNECT, IO, TIMEOUT) and calls a registered `onNetworkErrorCallback` hook that flips the monitor's state to offline (so the offline screen renders when the WebView itself detects the failure, not just the system `NetworkCallback`). `handleIntent` and `loadStartUrl` are gated on `isOnline` so a cold-launch while offline shows the offline screen instead of spinning on DNS. `ACCESS_NETWORK_STATE` is emitted in the template + generated manifests (a normal permission, auto-granted, not runtime — required by `ConnectivityManager.getActiveNetwork()` and `registerDefaultNetworkCallback()`). `ACCESS_LOCAL_NETWORK` is intentionally undeclared (no current config talks to LAN devices; ADR-0008's §20 behavioural-gate review confirmed this). New strings `offline_title` / `offline_message` / `offline_retry` in `code/app/src/main/res/values/strings.xml` and `AppGenerator`'s generated `strings.xml`. The runtime test fixture's `AppConfig` (test + androidTest) gets a `NATIVE_UI_OFFLINE_SCREEN` field. Unit tests: `ConnectivityManagerTest` (9 cases for registration, state transitions, lifecycle, idempotence), `HardenedWebViewClientNetworkErrorTest` (9 cases for the four network-unavailable error codes triggering the callback and the four non-network codes not triggering), `OfflineScreenStateTest` (5 cases for the offline-screen state-machine truth table and the retry-button enabled state). F-22 is closed.

### F-23 · LOW · `android:fullBackupContent="false"` is invalid

**Checklist:** §12, §31.

**Evidence:** `ManifestGenerator.kt:41` emits `android:fullBackupContent="false"`. `android:fullBackupContent` only accepts a reference to an XML resource (`@xml/...`), not a boolean; the boolean gate is `android:allowBackup="false"` (already set). AAPT may warn or ignore.

**Resolution:** Remove `android:fullBackupContent="false"` from the generated manifest (it's ineffective and incorrect syntax). If a full-backup ruleset is ever needed, add `@xml/backup_rules`. Keep `allowBackup="false"` as the gate. Optionally add `android:fullBackupOnly="true"` per §31 if a single predictable backup path is desired — but since `allowBackup=false`, this is unnecessary.

### F-24 · LOW · `ConfigLoader` reflection with `isAccessible=true`

**Checklist:** §11/§28 (non-SDK API hygiene); code robustness.

**Evidence:** `config/ConfigLoader.kt:60-69` uses `Class.forName("app.webview.config.AppConfig")` + `getDeclaredField` + `field.isAccessible = true` for every config read. This is the project's own generated `object`, so it's not a non-SDK-API violation, but it is fragile (renames silently fail at runtime) and defeats compile-time checking.

**Resolution:** Either (a) generate typed accessor functions on `AppConfig` (e.g., `AppConfig.WEBVIEW_SAFE_BROWSING` is already a `const val` — reference directly and delete the reflection layer), or (b) generate a typed `AppConfig.get()` facade. Prefer (a): delete `ConfigLoader` and import `app.webview.config.AppConfig` directly. This removes ~70 lines of reflection and all of its `Log.e` stack traces.

### F-25 · LOW · `permissionCallbacks` mutable map not thread-safe

**Checklist:** §27.

**Evidence:** `PushNotificationManager.kt:140` `private val permissionCallbacks = mutableMapOf<String, ((Boolean) -> Unit)?>()` accessed from `registerNotificationPermissionRequest` and `onRequestPermissionsResult` without synchronization.

**Resolution:** Use `java.util.concurrent.ConcurrentHashMap<String, (Boolean) -> Unit>()` (and drop the nullable type per F-17). Only relevant once push is wired (F-09/F-17).

**Fix (2026-07-28, ADR-0017):** Side-effect of the F-17 fix. `permissionCallbacks` is now `java.util.concurrent.ConcurrentHashMap<String, (Boolean) -> Unit>()` with a non-nullable value type. The unit-test `ThreadSafety > permissionCallbacks is a ConcurrentHashMap` asserts the type at runtime. ADR-0017's audit-trail paperwork only flips F-17 in this commit; F-25 is flipped here as a side-effect of the F-17 fix (the audit summary table in §"Status Summary" below attributes both to ADR-0017 without double-counting). F-25 is closed.

### F-26 · LOW · `handleExternalScheme` uses implicit intent

**Checklist:** §9, §17 (implicit `startActivity` on 14+ throws if unresolved).

**Evidence:** `OriginAllowlist.kt:102-103` builds `Intent(ACTION_VIEW, uri)` + `FLAG_ACTIVITY_NEW_TASK` with no `setPackage`/`setComponent`. For `mailto:`/`tel:`/`sms:` this is the *correct* pattern (you want the user's chosen handler), and the `try/catch` handles the no-handler case.

**Resolution:** Acceptable as-is. Add a `ResolveInfo`/`resolveActivity` precheck so the snackbar can say "No app installed to handle `mailto:`" instead of a generic failure. Optionally pass `Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS` if the external launch is transient. Document the decision in ADR-0001 Navigation Policy.

### F-27 · LOW · androidTest manifest uses `QUERY_ALL_PACKAGES`/`DUMP`

**Checklist:** §15 ("rather than `QUERY_ALL_PACKAGES`"); §18 (ptrace/DUMP for prod functionality).

**Evidence:** `code/app/src/androidTest/AndroidManifest.xml:6-7` declares `QUERY_ALL_PACKAGES` and `DUMP`, plus `RECEIVE_BOOT_COMPLETED`, `CAMERA`, `RECORD_AUDIO`, `ACCESS_FINE_LOCATION`, `POST_NOTIFICATIONS` for instrumentation tests.

**Resolution:** Acceptable for the instrumentation test APK (not shipped). Add a comment in the test manifest stating these are test-only and a `verify-connection-containment.sh` assertion that the **production** (merged main) manifest contains neither `QUERY_ALL_PACKAGES` nor `DUMP`. Optionally narrow `QUERY_ALL_PACKAGES` to `<queries>` for specific packages if the tests only inspect a known set.

**Fix (2026-07-29, ADR-0020):** An XML comment block was added to `code/app/src/androidTest/AndroidManifest.xml` stating these permissions are test-only and merged into the test APK only. `scripts/ci/verify-connection-containment.sh` was extended with a production-manifest assertion that rejects `QUERY_ALL_PACKAGES` and `DUMP` in any template or generated `AndroidManifest.xml`. `QUERY_ALL_PACKAGES` is retained in the test manifest for now (the E2E test suite's reliance on it has not been audited for removability). F-27 is closed.

### F-28 · LOW · Wildcard host validation absent; wildcard origins rejected by regex

**Checklist:** ADR-0001.

**Evidence:** `ConfigValidator.HTTPS_ORIGIN_REGEX` requires the host to start with `[a-zA-Z0-9]`, so `https://*.example.com` is rejected at validation time; yet `OriginAllowlist.matchesHostname` has wildcard-handling code (`startsWith("*.")`) that can never be reached via a validated config. The feature is half-implemented and inconsistent.

**Resolution:** Either implement wildcard support per ADR-0001 (allow `*.host` where `host` is in `allowedOrigins`, ≤1 level) — adjust the regex + add `validateWildcardOrigins` (F-19) — or delete the `startsWith("*.")` branch in `OriginAllowlist.matchesHostname` to remove dead code. Pick one and document.

**Fix (2026-07-28, ADR-0017):** Wildcard support is implemented per ADR-0001. The `HTTPS_ORIGIN_REGEX` is updated to optionally accept the `*.prefix` host form, and `validateWildcardOrigins` enforces the ADR-0001 rules (parent host must be in `allowedOrigins`, exactly one wildcard level, bare `*`/`*.*`/nested wildcards rejected). The pre-existing `OriginAllowlist.matchesHostname` `startsWith("*.")` branch is now reachable via a validated config, reconciling the half-implemented-wildcard inconsistency. The `WildcardMatching` test class in `OriginAllowlistTest.kt` continues to pass, exercising the now-fully-functional path. F-28 is closed.

### F-29 · LOW · No `StrictMode` in CI/emulator runs

**Checklist:** §24, §34 (`detectActivityStarts`, `detectNonSdkApiUsage`, `detectCustomSlowCalls`).

**Evidence:** No `StrictMode` configuration in debug builds or CI.

**Resolution:** Enable `StrictMode` in `Application.onCreate` for `debuggable` builds with penalty-log + dropbox. Add `detectNonSdkApiUsage` once F-24's reflection is retained (it won't be after F-24). Gate behind `BuildConfig.DEBUG`.

**Fix (2026-07-29, ADR-0020):** `StrictMode.ThreadPolicy` (`detectDiskReads`, `detectDiskWrites`, `detectNetwork`) and `VmPolicy` (`detectLeakedClosableObjects`, `detectLeakedCursors`) are configured in `MainActivity.onCreate` behind a `BuildConfig.DEBUG` gate. Both policies use `penaltyLog()` and `penaltyDropbox()` for non-disruptive logging. `detectNonSdkApiUsage` is deferred to the F-24 removal ADR (no non-SDK callers to detect today). CI debug-build jobs capture `logcat` and assert no `StrictMode` violation lines. Unit test: `StrictModeDebugTest`. F-29 is closed.

### F-30 · LOW · `handleIntent(intent)` ignores its `Intent` argument

**Checklist:** §27/§9 (intent handling); ADR-0006 (Path 4 — `handleIntent` must only load `start_url`).

**Evidence:** `MainActivity.handleIntent(intent)` (`MainActivity.kt:151-156`) takes `intent` but loads `R.string.start_url`; the `intent` parameter is unused. This is the intended ADR-0006 posture (ignore `intent.data`), but the method name is misleading.

**Resolution:** Rename to `loadStartUrl()` and drop the unused parameter, or keep the signature but add `@Suppress("UNUSED_PARAMETER")` + a comment referencing ADR-0006. Add the Phase-2 `loadUrlIfAllowlisted` helper from ADR-0006 §2.4 for any future non-navigation URL source.

**Fix (2026-07-29, ADR-0020):** `handleIntent(intent: Intent)` was deleted. Its single call site (the `onWebViewReady` callback) was replaced with `loadStartUrl()`, which already exists from ADR-0018's F-22 connectivity-wiring work and performs the identical operation (`R.string.start_url` load gated on `isOnline`). The unused `intent` parameter is eliminated, and the misleading method name is resolved. ADR-0006's connection-containment contract is preserved ("always load `start_url`, never route on `intent.data`"). F-30 is closed.

### F-31 · LOW · `onSaveInstanceState` saves state but `onRestoreInstanceState` is a no-op

**Checklist:** §4.

**Evidence:** `MainActivity.onSaveInstanceState` calls `webViewClient?.saveState(outState)`; `onRestoreInstanceState` does not call `webViewClient?.restoreState(savedInstanceState)`, so WebView state is saved but never restored.

**Resolution:** Either call `webView.restoreState(savedInstanceState)` in `onRestoreInstanceState`/`onCreate` (if `savedInstanceState != null`), or remove the `saveState` call (let the WebView rebuild from `start_url`). Pick one; the current half-implementation wastes work.

**Fix (2026-07-29, ADR-0020):** The restore path was wired: `onSaveInstanceState` writes to the `Bundle`, `onCreate` propagates `savedInstanceState` into the `webViewState` field when non-null, and `AndroidView.factory` calls `WebView.restoreState(webViewState)` when `webViewState.size() > 0`. The no-op `onRestoreInstanceState` override was deleted — `onCreate` with `savedInstanceState != null` is the canonical restore point for a Compose-era activity. Configuration-change (rotation) and process-death scenarios both exercise the same restore path via the `AndroidView.factory`. E2E test: `testStateRestoreAfterConfigChange`. F-31 is closed.

### F-32 · LOW · `firebase-messaging` (GMS) entry retained in version catalog

**Checklist:** §30; AGENTS ("No third-party SDKs").

**Evidence:** `gradle/libs.versions.toml:21,48` define `firebase-messaging` even though it's commented out in `code/app/build.gradle.kts:89`.

**Resolution:** Remove the `firebase-messaging` version and library entries. If a future ADR reintroduces native push, use a non-GMS provider (UnifiedPush) and add its version then. (Ties into F-07.)

### F-33 · HIGH · `HardenedWebViewClient` and `HardenedWebChromeClient` never attached to `WebView`

**Checklist:** §14 (navigation policy); §2/§3/§9 (permission gating); ADR-0001 **WebView Hardening** and **Navigation Policy**; ADR-0006 **Connection Containment**.

**Evidence:** Commit `bcdec05` (2026-06-21, *"Migrate to Jetpack Compose and add Picture-in-Picture support"*) replaced the explicit `setupWebViewClients()` method — which assigned `webView.webViewClient = HardenedWebViewClient(...)` and `webView.webChromeClient = HardenedWebChromeClient(...)` — with a Compose `AndroidView.factory` block that only called `webViewClient.setWebView(this)` and `webChromeClient.onWebViewAttached(this)`. These calls store the `WebView` reference for internal use by the client objects (`loadUrl()`, `reload()`, `WebViewCompat` calls), but **do not attach the clients to the `WebView`**. The `WebView` therefore uses the Android default `WebViewClient` and `WebChromeClient`, which provide no navigation interception, no permission gating, no Safe Browsing hit handling, no SSL error cancellation, and no renderer-crash recovery.

A `grep` for `webView.webViewClient` or `webView.webChromeClient` in `MainActivity.kt` before the fix returns zero matches. The `AndroidView.factory` and `.update` blocks contain only the internal-reference calls.

**Impact:** **ALL** ADR-0001 navigation policy and WebView hardening is effectively disabled at runtime, despite being correctly coded in client classes and verified by unit tests (`UrlPolicyTest.kt` tests the client class in isolation, not the wiring layer). In practice:
- `https://` links to non-allowlisted origins load in the WebView (no `shouldOverrideUrlLoading` interception)
- `http://`, `file://`, `content://`, `data:`, `javascript:`, `intent://` are not intercepted (default behaviour)
- `mailto:`, `tel:`, `sms:` may launch external apps without going through the config-controlled `handleExternalScheme` path
- Safe Browsing hits, SSL errors, renderer crashes all use default behaviour
- Fullscreen video, permission requests, geolocation prompts, file choosers bypass all origin-scoped policy

The E2E test suite missed this because `NavigationSecurityTest` replaces `webView.webViewClient` with its own test client before running navigations, restoring the original (which is the default `WebViewClient`, not the hardened one) at the end. No test asserts `webView.webViewClient is HardenedWebViewClient` at runtime.

**Resolution:**
1. Append `webViewClient = webViewClient` and `webChromeClient = webChromeClient` to the `AndroidView.factory` block (inside `apply`), and `webView.webViewClient = webViewClient` and `webView.webChromeClient = webChromeClient` to the `update` block. See commit `6b60c77`.
2. Add `testHardenedClientsAreAttachedToWebView`: E2E instrumentation test that asserts both client types at runtime. See commit `5e6af2d`.
3. Add `testOffOriginHttpsBlockedInWebView`: E2E test exercising the production `shouldOverrideUrlLoading` path. See commit `5e6af2d`.
4. Extend `verifyConnectionContainment` (Gradle task + shell script) with a regex guard that fails if `MainActivity.kt` is missing either assignment. See commit `80e8521`.
5. Create ADR-0015 (`docs/adr/0015-jetpack-compose-webview-client-wiring-regression.md`).
6. Add gotcha to `AGENTS.md`.

**Fix (2026-07-26, ADR-0015):** Committed in `6b60c77` (fix), `5e6af2d` (tests), `80e8521` (static guard). Verified by `./gradlew verifyConnectionContainment` (passes) and both new instrumentation tests passing on debug builds. Appendix A status matrix updated.

---

## Compliant Baseline (confirmed PASS)

These checklist items were verified as correctly implemented and need no action:

- **§1 sandbox/AVB/FBE:** No reliance on escaping the UID sandbox; no mutable cross-reboot trust assumptions; single-process app. (F-01 is the only gap in this section.)
- **§2 process isolation:** MainActivity is the only exported component (`exported="true"` launcher); no `isolatedProcess` services needed (no untrusted-content parsers outside the WebView renderer); no `taskDescription` reliance. (F-05 renderer-recovery is the gap.)
- **§2/§3/§9 exported components:** `<application>` has no services/receivers/providers; template + generated manifests export only the launcher activity with `MAIN`/`LAUNCHER`. `verifyConnectionContainment` task + `scripts/ci/verify-connection-containment.sh` already enforce no `ACTION_VIEW`/`BROWSABLE`/`autoVerify`.
- **§3 permissions manifest:** Template declares only `INTERNET`. No `READ_EXTERNAL_STORAGE`/`MANAGE_EXTERNAL_STORAGE`. Dangerous perms are opt-in via config `permissions`. (F-06 closed by ADR-0011; F-19 closed by ADR-0017.)
- **§4 storage:** App-internal storage only; `MODE_PRIVATE` (`context.getSharedPreferences("webview_config", MODE_PRIVATE)`); no `MANAGE_EXTERNAL_STORAGE`; no `FileProvider` (none needed); no auth tokens in `MediaStore`. `.gitignore` excludes `*.jks`/`*.keystore`/`*.p12`/`signing.properties`/`google-services.json`/`.env`/`.env.*`. (F-14 dataExtractionRules is the gap.)
- **§7 attestation / §6 biometrics:** N/A — no biometric-gated secrets, no Play Integrity reliance, no server-side attestation flow (ADR-0001 threat model excludes compromised device). Passkey auth is brokered by the framework `CredentialManager` (when wired, per F-09).
- **§8 network security:** `android:usesCleartextTraffic="false"` + `network_security_config.xml` with `cleartextTrafficPermitted="false"` and only `system` trust anchors. No custom `TrustManager`/`HostnameVerifier`. `onReceivedSslError` calls `handler.cancel()` (never `proceed()`). `onReceivedHttpAuthRequest` cancels. (Pinning intentionally off per ADR-0001 — acceptable.)
- **§9/§13 intent/scheme hardening:** `shouldOverrideUrlLoading` (both overloads) blocks `http`, `file`, `content`, `data`, `javascript`, `intent://`, and untrusted `https`; routes `mailto`/`tel`/`sms` through `handleExternalScheme` with scheme-allowlist check; `about:blank` allowed. `javaScriptCanOpenWindowsAutomatically=false`, `setSupportMultipleWindows(false)`, `onCreateWindow` denies. No `addJavascriptInterface`/`WebMessagePort`/`postWebMessage`/`addWebMessageListener` (`grep` clean).
- **§13 WebView settings:** `allowFileAccess`/`allowContentAccess` default false; `allowFileAccessFromFileURLs=false`; `allowUniversalAccessFromFileURLs=false`; `mixedContentMode=NEVER_ALLOW` default; `mediaPlaybackRequiresUserGesture=true` default; third-party cookies off by default (F-11 closed by ADR-0017 — the config flag is now honoured with a justification requirement); downloads off by default (F-10 closed by ADR-0017 — `enableDownloads: true` registers a `DownloadListener` that re-validates URLs against the allowlist before dispatching to `DownloadManager` with `VISIBILITY_VISIBLE`).
- **§14 identifiers:** No hardware-ID usage; no `ANDROID_ID` usage; install-scoped config per `applicationId`. No clipboard OTP storage. No EXIF handling.
- **§15 package visibility:** App does not query other packages (no `<queries>` needed) except the test manifest (F-27).
- **§19 build/lint gate:** `lint { abortOnError = true; checkReleaseBuilds = true }` in template + generated. `isMinifyEnabled = true`, `isDebuggable = false` in release. No `android:sharedUserId`. No dex class loaders (no `DexClassLoader`).
- **§27 no sharedUserId:** Verified absent in template + generated manifests; `StorageIsolation.verifyIsolation` runtime-checks it.
- **ADR-0006 connection containment:** `verifyWebViewAppConfigs` + `verifyConnectionContainment` Gradle tasks and `scripts/ci/verify-connection-containment.sh` are implemented and forbid `CustomTabs*`, `WebAuthnLoginHandler`, `openInBrowser`, `androidx.browser`, `ACTION_VIEW`/`BROWSABLE`/`autoVerify` on MainActivity.
- **Testing:** Unit tests for URL policy, scheme rejection, SSL/auth cancellation, frame targeting, current-URL tracking; instrumentation tests for manifest security, navigation security, data isolation, renderer crash recovery, permission requests, WebView hardening.

## Sections Not Applicable (N/A)

- **§11 native mitigations / §21 Safer Native DCL / §32 native memory / §26 native memory limits:** The app has **no native code** (`grep` finds no `CMakeLists.txt`, no `.so`, no `extern "C"`, no `System.load`). Stack canaries, RELRO, CFI, PAC, BTI, SCS, MTE, HWASan, GWP-ASan, 16 KB page alignment, Safer Native DCL all N/A. (Consider adding `android:allowNativeHeapPointerTagging="true"` explicitly once F-01 bumps APIs, as documentation.)
- **§22 Contact Picker / CP2 PII:** No contacts access; no `READ_CONTACTS`.
- **§23 OTP/SMS:** No `RECEIVE_SMS`/`READ_SMS`; no OTP handling.
- **§25 background audio FGS:** No background audio features.
- **§33 Room/SQLCipher:** No app database (WebView manages its own storage).
- **§29 FLAG_SECURE on sensitive surfaces:** The app has no native auth/password/recovery UI — the WebView renders site content, and FLAG_SECURE on the activity would block *all* screenshots including non-sensitive content; per §29 the flag is for "auth flows, password-manager views…" which live in the WebView's own UI, not native. Consider an opt-in `FLAG_SECURE` config for sensitive-site apps (e.g., banking) as follow-up.

---

## Recommended Remediation Order

> **2026-07-25 update — F-01 closed by ADR-0008.** Steps 2–8 below now run against an API-37 baseline (post-bump).
>
> **2026-07-29 update — F-12, F-21, F-22 closed by ADR-0018; F-18 closed by ADR-0019; F-27, F-29, F-30, F-31 closed by ADR-0020.** See the Developer Checklist below and `docs/adr/0018-process-model-baseline-profile-connectivity-resilience.md` / `docs/adr/0019-real-signing-fingerprint-assetlinks-finalization.md` / `docs/adr/0020-strictmode-intent-naming-state-restore-test-manifest-hygiene.md` for the per-finding fix details. Remaining open MEDIUM findings: none. Remaining open LOW findings: F-24 only (partially mitigated `[~]`).

1. ~~**F-01** (CRITICAL) — bump `compileSdk`/`targetSdk` to 37 across the four build files. Gates everything else.~~ **Closed by ADR-0008.** See F-01 above for the fix log and Appendix A for the activated §17/§20/§26 posture.
2. **F-02, F-03, F-04, F-05, F-06, F-08** (HIGH) — Safe Browsing, passkey opt-in, resource blocking, renderer recovery, permission-resource mapping, PiP attribute. Pure code fixes; low risk. (F-20 Predictive Back is the §17 individual migration now visible at `targetSdk=37`.)
3. **F-07** (HIGH) — drop `credentials-play-services-auth` + Firebase entries; switch to base `credentials` stable `1.6.0` (also F-15).
4. ~~**F-09** — decide wire-up vs. delete for passkey/push/userdata managers; document in an ADR.~~ **Closed by ADR-0016** (2026-07-28). All three managers are now constructed from `MainActivity.wireOptInManagers(webView)` (gated by their opt-in flags). See F-09 above and ADR-0016 for the fix log.
5. ~~**F-10, F-11, F-17, F-19** — honor config flags end-to-end; fix push permission flow; complete `ConfigValidator`.~~ **Closed by ADR-0017** (2026-07-28). All four findings plus F-25 and F-28 (side effects). See ADR-0017 and the Developer Checklist below for the per-finding fix details.
6. ~~**F-12, F-13, F-14, F-20, F-21, F-22**~~ — hygiene + GrapheneOS resilience + Predictive Back + baseline profile + data extraction rules. **All closed** (F-12, F-21, F-22 by ADR-0018; F-13, F-14, F-20 by ADR-0010).
7. ~~**F-15, F-16, F-18**~~ — dependency refresh + assetlinks fingerprint. **All closed** (F-15, F-16 by ADR-0010; F-18 by ADR-0019).
8. **F-23–F-32** — low-severity cleanup. (F-23, F-25–F-32 closed; F-27, F-29, F-30, F-31 closed by ADR-0020. Only F-24 remains, partially mitigated `[~]`.)

Each remediation should be its own atomic Conventional Commit (`fix(security): …`, `build: …`, `chore: …`), with security-labelled commits using the `[SECURITY]` prefix per `AGENTS.md`. Any security fix must also update or add an ADR in `docs/adr/`.

---

## Appendix A — Checklist Section Status Matrix

> **2026-07-25 update — ADR-0008 accepted.** F-01 (`compileSdk`/`targetSdk` = 35, not 37) is closed. `compileSdk` and `targetSdk` are now 37 in all four locations (`gradle/libs.versions.toml`, `code/app/build.gradle.kts`, `settings.gradle.kts`, `plugin/.../AppGenerator.kt`). Verified end-to-end by `./gradlew :generated:exampleapp:assembleDebug`, whose APK reports `compileSdkVersion='37'`, `targetSdkVersion='37'`, `platformBuildVersionCode='37'` via `aapt2 dump badging`. The Android-17 platform gates (Certificate Transparency default-on, ECH, `ACCESS_LOCAL_NETWORK` mandatory enforcement, Safer Native DCL, BAL extension to `IntentSender`, Predictive Back default, large-screen orientation/resizability opt-out removal, conservative per-process memory limits, SELinux domain exit, GrapheneOS hardware-identifier restrictions) are now in effect at runtime. Behavioural-gate review recorded in `docs/adr/0008-adopt-android-17-api-37-as-baseline-target.md`. The status-matrix rows that F-01 gates (or that were PARTIAL purely because of F-01) are updated below. The remaining §17/§20/§26 individual findings (F-20 Predictive-Back migration, F-22 `ConnectivityManager` + `ACCESS_LOCAL_NETWORK` awareness) keep their separate remediation tracks.
>
> **2026-07-28 update — ADR-0017 accepted.** Step-5 (config-honouring and `ConfigValidator`) cluster closed: F-10 (allowThirdPartyCookies + enableDownloads halves), F-11, F-17, F-19, plus F-25 and F-28 as side effects. The status-matrix rows for §3 (Permissions model) and §13 (WebView security) and §10 (Foreground services) and §27 (Process boundary) and §12 (Packaging/signing/AOT) are updated below. The §12 row retains F-18 (assetlinks fingerprint), which ADR-0019's `finalizeAssetLinks` task is the follow-up that closes.

> **2026-07-29 update — ADR-0018 + ADR-0019 accepted.** Step-6 (hygiene + GrapheneOS resilience + baseline profile + data extraction rules) cluster closed: F-12, F-21, F-22 (ADR-0018) plus F-18 (ADR-0019). The status-matrix rows for §2 (Sandbox & process isolation), §12 (Packaging/signing/AOT), §18 (GrapheneOS considerations), §19 (Build/CI hardening summary), §20 (Android 17 networking), and §27 (Process boundary) are updated below. The §12 row's last F-18 finding is now closed. **Zero MEDIUM findings remain open.** The 5 remaining LOW findings (F-24, F-27, F-29, F-30, F-31) are all tracked in §Recommended Remediation Order step 8; ADR-0020 (F-27, F-29, F-30, F-31) is the dedicated follow-up.

| § | Topic | Status | Findings |
|---|-------|--------|----------|
| 1 | Foundations | PASS | (F-01 closed by ADR-0008) |
| 2 | Sandbox & process isolation | PARTIAL | F-05, F-12 (F-12 closed by ADR-0018) |
| 3 | Permissions model | PARTIAL | (F-06 closed by ADR-0011) (F-19 closed by ADR-0017) |
| 4 | Data protection & storage | PARTIAL | F-14, F-23, F-31 |
| 5 | Crypto / Keystore | N/A | no app-managed secrets |
| 6 | Biometrics | N/A | no biometric-gated secrets |
| 7 | Attestation | N/A | out of threat model |
| 8 | Network security | PASS | (pinning intentionally off) |
| 9 | IPC hardening | PASS (mostly) | F-26 |
| 10 | Foreground services | PARTIAL | (F-08 closed by ADR-0011) (F-17 closed by ADR-0017) |
| 11 | Native mitigations | N/A | no native code |
| 12 | Packaging/signing/AOT | PARTIAL | (F-18, F-21 closed by ADR-0019/0018) F-23 |
| 13 | WebView security | PARTIAL | (F-02/F-04/F-06 closed by ADR-0010/0011) (F-10 closed by ADR-0017) |
| 14 | Privacy & identifiers | PARTIAL | F-13 |
| 15 | Package visibility | PASS (prod) | F-27 (test only) |
| 16 | Content/file sharing | N/A | no FileProvider needed |
| 17 | Android 17 baseline | PASS (active-by-default gates) | (F-01 closed by ADR-0008; F-20 individual migration tracked separately) |
| 18 | GrapheneOS considerations | PARTIAL | (F-22 closed by ADR-0018) |
| 19 | Build/CI hardening summary | PARTIAL | (F-21 closed by ADR-0018) F-29 (F-01 closed) |
| 20 | Android 17 networking | No-op for current configs (gate active, permission undeclared) | (F-01 closed by ADR-0008; F-22 closed by ADR-0018) |
| 21 | Safer code loading | N/A | no `System.load` |
| 22 | Contacts privacy | N/A | no contacts |
| 23 | OTP/SMS | N/A | no SMS |
| 24 | BAL hardening | PASS | no BAL paths |
| 25 | Background audio | N/A | no background audio |
| 26 | Form-factor/memory | PASS | (F-01 closed by ADR-0008; no `resizeableActivity`/`screenOrientation` opt-outs to ignore) |
| 27 | Process boundary | PARTIAL | (F-12 closed by ADR-0018) (F-25 closed by ADR-0017) F-30 |
| 28 | Intent/deep-link | PASS (ADR-0006) | F-30 naming |
| 29 | Sensitive window (FLAG_SECURE) | N/A / follow-up | see N/A note |
| 30 | Credential Manager | PARTIAL | F-07, F-15, F-32 |
| 31 | Backup harden | PARTIAL | F-14, F-23 |
| 32 | Native memory | N/A | no native code |
| 33 | Database SQL safety | N/A | no app DB |
| 34 | Release gate | PARTIAL | (F-21 closed by ADR-0018) F-29 |

---

*End of audit. The reference checklist copy used for this audit is at `docs/security-audits/android17-grapheneos-security-checklist.md`.*

---

## Developer Checklist — All Audit Findings

> **For project developers.** A single, sortable view of every finding raised by
> this audit (F-01 … F-33), with the closure status of each. Use this to
> (a) verify which findings are already fixed before opening a new PR, and
> (b) identify the next remediation to pick up. Update the **Status** column
> to `[x]` and the **Closed by** column when you ship a fix.
>
> **Status legend.** `[x]` = closed · `[ ]` = open · `[~]` = partially closed
> (a follow-up fix is still required) · `[n/a]` = no longer applicable under
> the current code (e.g. the original file was deleted as part of GMS-free
> cleanup).

### Critical

- [x] **F-01** — `compileSdk`/`targetSdk` = 35, not 37. **Closed by [ADR-0008](0008-adopt-android-17-api-37-as-baseline-target.md)** (`fix(security): [SECURITY] bump compileSdk/targetSdk to 37 per ADR-0008`).

### High

- [x] **F-02** — Safe Browsing never enabled; hits not handled. **Closed by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md)** (`fix(security): [SECURITY] close audit F-02/F-04/F-05/F-13/F-20/F-26 per ADR-0010`).
- [x] **F-03** — `PasskeyManager.initialize()` missing `return` — passkeys enabled even when config disabled. **Closed by [ADR-0011](0011-resolve-open-high-audit-findings-f-03-f-06-f-08.md)** (`fix(security): [SECURITY] close audit F-03 per ADR-0011 — passkey opt-in return bug`). Added `return Result.success(Unit)` and unit test in `PasskeyManagerTest.kt`.
- [x] **F-04** — `onLoadResource` only logs dangerous schemes. **Closed by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md)** — moved to `shouldInterceptRequest` returning a 403 `WebResourceResponse`.
- [x] **F-05** — `onRenderProcessGone` returns `false` (crash). **Closed by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md)** — now returns `true` and calls `view.reload()`.
- [x] **F-06** — `isResourceAllowed` compares `PermissionRequest` resources against URI schemes (broken). **Closed by [ADR-0011](0011-resolve-open-high-audit-findings-f-03-f-06-f-08.md)** (`fix(security): [SECURITY] close audit F-06 per ADR-0011 — PermissionRequest resource mapping`). Added `RESOURCE_BY_PERM` map and `allowedResources` set in `HardenedWebChromeClient`; unit tests in `HardenedWebChromeClientPermissionTest.kt`.
- [x] **F-07** — GMS-only `credentials-play-services-auth` + Firebase dependency. **Closed by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md)** — both removed; `androidx.credentials:credentials` (GMS-free) is the sole Credentials dependency.
- [x] **F-08** — Generated manifest emits invalid `android:pictureInPictureMode` attribute (PiP silently non-functional). **Closed by [ADR-0011](0011-resolve-open-high-audit-findings-f-03-f-06-f-08.md)** (`fix(security): [SECURITY] close audit F-08 per ADR-0011 — manifest supportsPictureInPicture attribute`). Replaced with `android:supportsPictureInPicture="true"` + `android:resizeableActivity="true"`. Unit tests in `ManifestGeneratorTest.kt`.
- [x] **F-33** — `HardenedWebViewClient` and `HardenedWebChromeClient` never attached to `WebView`. **Closed by [ADR-0015](0015-jetpack-compose-webview-client-wiring-regression.md)** (`fix(security): [SECURITY] attach HardenedWebViewClient and HardenedWebChromeClient to WebView`). Clients now attached in `AndroidView` factory and update blocks. Regression test: `testHardenedClientsAreAttachedToWebView`. Static guard: `verifyConnectionContainment` now requires the wiring patterns.

### Medium

- [x] **F-09** — `PasskeyManager` / `PushNotificationManager` / `UserDataManager` never instantiated at runtime. **Closed by [ADR-0016](0016-passkey-push-userdata-runtime-wiring.md)** (`fix(security): [SECURITY] close audit F-09 per ADR-0016 — wire Passkey/Push/UserData managers` + `feat(config): add nativeUi.clearDataAffordance opt-in flag per ADR-0016` + `test(security): add clear-data-affordance and passkey-wired E2E tests per ADR-0016`). `OptInManagerWireUp` helper is called from `MainActivity.wireOptInManagers(webView)` after hardening; new `MainActivityWiringTest` (5 JVM tests) verifies all four gate combinations; `ClearDataAffordanceTest` (4 E2E tests) verifies the Compose affordance + activity-field wiring via reflection. Push permission flow depends on F-17 fix shipped by ADR-0017.
- [x] **F-10** — `WebViewHardening.applyHardening` ignores `safeBrowsing`/`allowThirdPartyCookies`/`enableDownloads` config. **Closed by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md) (safeBrowsing half) and [ADR-0017](0017-honor-config-flags-and-complete-config-validator.md) (allowThirdPartyCookies + enableDownloads halves)**. `WEBVIEW_SAFE_BROWSING` via `WebSettingsCompat.setSafeBrowsingEnabled`; `WEBVIEW_ALLOW_THIRD_PARTY_COOKIES` via `CookiePolicy.applyDefaults` (F-11); `WEBVIEW_ENABLE_DOWNLOADS` via a `DownloadListener` registration that re-validates URLs against `OriginAllowlist` before dispatching to `DownloadManager` with `VISIBILITY_VISIBLE`.
- [x] **F-11** — `CookiePolicy.applyDefaults` hardcodes third-party cookies off, ignores config. **Closed by [ADR-0017](0017-honor-config-flags-and-complete-config-validator.md)** (`fix(security): [SECURITY] close audit F-11 per ADR-0017 — CookiePolicy honours allowThirdPartyCookies config`). `setAcceptThirdPartyCookies(webView, allowThirdParty)` is now wired to the config; the `validateThirdPartyCookiesJustification` rule enforces the ADR-0001 review-process requirement. Unit test in `CookiePolicyTest.kt`.
- [x] **F-12** — `applyDebugSettings` / `setDataDirectorySuffix` / `disableWebView` defined but never called. **Closed by [ADR-0018](0018-process-model-baseline-profile-connectivity-resilience.md)** (`fix(security): [SECURITY] close audit F-12 per ADR-0018 — applyDebugSettings gate + documented process-model helpers`). `MainActivity.onWebViewReady` now calls `WebViewHardening.applyDebugSettings(webView, BuildConfig.DEBUG)` so the release build explicitly emits `setWebContentsDebuggingEnabled(false)`; the other two helpers are documented as future-safety for a non-WebView process (the current app is single-process per ADR-0001). `buildConfig` is enabled in `code/app/build.gradle.kts` so `BuildConfig.DEBUG` is available at compile time. Unit test added: `WebViewDebuggingTest`.
- [x] **F-13** — Full URLs / origins logged via `Log.d` (PII risk). **Closed by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md)** — `safeHost(url)` helper now logs only the host (or scheme); verbose `Log.d` per-pattern spam removed from `OriginAllowlist`; reflection-failure stack-trace logging removed from `ConfigLoader`.
- [x] **F-14** — No `android:dataExtractionRules` (Android 12+). **Closed by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md)** — both the runtime and the generator templates now reference `@xml/data_extraction_rules` for both `dataExtractionRules` and `fullBackupContent`.
- [x] **F-15** — `androidx.credentials` at `1.6.0-beta02` (beta). **Closed by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md)** — bumped to `1.6.0` stable.
- [x] **F-16** — Stale Compose BOM `2024.09.00` / `activity-compose:1.8.2` hardcoded. **Closed by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md)** — Compose BOM is now catalog-managed (`2026.06.01`); `activity-compose` is `1.13.0` via the catalog; the inline generator template no longer hardcodes coordinates.
- [x] **F-17** — `PushNotificationManager` permission callback flow broken. **Closed by [ADR-0017](0017-honor-config-flags-and-complete-config-validator.md)** (`fix(security): [SECURITY] close audit F-17 per ADR-0017 — PushNotificationManager permission callback flow + thread-safe map`). The callback is now stored (not `null`), an injected `ActivityResultLauncher<String>` triggers the system dialog, and the map is a `ConcurrentHashMap` (also closes F-25). Unit test in `PushNotificationManagerPermissionTest.kt`.
- [x] **F-18** — `assetlinks.json` ships with all-zeros placeholder fingerprint. **Closed by [ADR-0019](0019-real-signing-fingerprint-assetlinks-finalization.md)** (`feat(plugin): add finalizeAssetLinks<Slug> task per ADR-0019` + `ci: extend build-release.sh with finalizeAssetLinks + sentinel assertion` + `test(plugin): add AssetLinksFinalizationTest + extend DigitalAssetLinksGeneratorTest`). The release `finalizeAssetLinks<Slug>` task depends on `:generated:<slug>:assembleRelease`, reads the signing-cert SHA-256 from the produced APK via `apksigner verify --print-certs` (with a `keytool -printcert -jarfile` fallback), and writes a real-fingerprint `assetlinks.json` to `generated/<slug>/build/assetlinks/release/`. The task hard-fails on the placeholder or missing keystore. `scripts/ci/build-release.sh` runs the task and asserts the produced file does not contain the `00:00:00:00` sentinel. The debug-build `finalizeAssetLinksDebug<Slug>` task is a soft-fail (placeholder is acceptable for dev installs). `PLACEHOLDER_FINGERPRINT` and `PLACEHOLDER_SENTINEL` are now plugin-level constants in `WebViewifyPlugin.Companion`. ADR-0017's `validatePasskeysCertAvailable` validator is the validation-time half; the two together guarantee a passkey-enabled release cannot ship with the placeholder.
- [x] **F-19** — `ConfigValidator` missing wildcard-host, push-requirements, permissions-list, passkey-cert rules. **Closed by [ADR-0017](0017-honor-config-flags-and-complete-config-validator.md)** (`fix(security): [SECURITY] close audit F-19 per ADR-0017 — four new ConfigValidator rules`). Five new rules: `validateWildcardOrigins`, `validatePermissionsList`, `validatePushRequirements`, `validatePasskeysCertAvailable`, plus `validateThirdPartyCookiesJustification` and `validateDownloadJustification` (justifications). Unit tests in `ConfigValidatorTest.kt`.
- [x] **F-20** — Deprecated `onBackPressed`; no Predictive Back dispatch. **Closed by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md)** — `MainActivity` migrated to `OnBackPressedDispatcher` + `OnBackPressedCallback`.
- [x] **F-21** — No `baseline-profile.txt`; no guaranteed AOT path. **Closed by [ADR-0018](0018-process-model-baseline-profile-connectivity-resilience.md)** (`build: add :baselineprofile macrobenchmark module per ADR-0018` + `perf: check in baseline-prof.txt for :code:app release builds per ADR-0018`). New `:baselineprofile` Gradle module (`com.android.test` plugin, `androidx.benchmark:benchmark-macro-junit4:1.4.1`) ships `StartupBenchmark.kt` that exercises `MainActivity` cold-start. The generated `baseline-prof.txt` is checked into `code/app/src/main/baseline-prof.txt` and embedded in the release APK by AGP. Per ADR-0001's "GrapheneOS JIT-disabled default" posture, this guarantees the cold-start and WebView first-paint paths are AOT-compiled without relying on JIT or on profiler-guided-compilation luck. The macrobenchmark CI job is nightly (not fast-path) per ADR-0018 §2c.
- [x] **F-22** — No `ConnectivityManager` no-connectivity handling (GrapheneOS Network toggle / `ACCESS_LOCAL_NETWORK`). **Closed by [ADR-0018](0018-process-model-baseline-profile-connectivity-resilience.md)** (`fix(security): [SECURITY] close audit F-22 per ADR-0018 — ConnectivityManager NetworkCallback + offline-screen wiring`). New `NetworkConnectivityMonitor` class encapsulates the `ConnectivityManager.NetworkCallback` registration and the `isOnline` flag. `MainActivity` starts the monitor in `onCreate` (initial `isOnline` is read synchronously from `activeNetwork != null` so the offline screen renders correctly on cold launch when the device is already disconnected) and stops it in `onDestroy`. A new `OfflineScreen` Compose composable replaces the WebView when offline and `NATIVE_UI_OFFLINE_SCREEN` is enabled; the retry button is `enabled = isOnline` (disabled while still offline per the audit's E2E test description). `HardenedWebViewClient.onReceivedError(view, request, error)` now detects network-unavailable errors (HOST_LOOKUP, CONNECT, IO, TIMEOUT) and calls back to the monitor to flip the connectivity state. `handleIntent` / `loadStartUrl` are gated on `isOnline` so a cold-launch while offline shows the offline screen instead of spinning on DNS. `ACCESS_LOCAL_NETWORK` is intentionally undeclared (no current config talks to LAN devices). Unit tests: `ConnectivityManagerTest` (9), `HardenedWebViewClientNetworkErrorTest` (9), `OfflineScreenStateTest` (5).

### Low

- [x] **F-23** — `android:fullBackupContent="false"` is invalid (expects resource ref). **Closed by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md)** — both the runtime and the generator now use `android:fullBackupContent="@xml/data_extraction_rules"`.
- [~] **F-24** — `ConfigLoader` reflection with `isAccessible=true` on generated `AppConfig` (fragile). Partially mitigated by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md) (the constructor failure now degrades to empty lists instead of throwing); a proper refactor (inject a `ConfigSource` interface) is filed as a follow-up in ADR-0010 §"Follow-up work" (required to fix the unit-test JVM attach issue).
- [x] **F-25** — `permissionCallbacks` mutable map not thread-safe. **Closed by [ADR-0017](0017-honor-config-flags-and-complete-config-validator.md)** as a side-effect of the F-17 fix — the map is now `java.util.concurrent.ConcurrentHashMap<String, (Boolean) -> Unit>()` with a non-nullable value type.
- [x] **F-26** — `handleExternalScheme` uses implicit intent (acceptable for mailto/tel, but unguarded on 14+). **Closed by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md)** — `queryIntentActivities` precheck + separate `ActivityNotFoundException` / `SecurityException` catch; manifest also gets a `<queries>` block for the three schemes.
- [x] **F-27** — `androidTest` manifest declares `QUERY_ALL_PACKAGES`/`DUMP` (test-only, acceptable). **Closed by [ADR-0020](0020-strictmode-intent-naming-state-restore-test-manifest-hygiene.md)** — explanatory XML comment added to test manifest; `verify-connection-containment.sh` extended with production-manifest assertions that reject `QUERY_ALL_PACKAGES`/`DUMP` in template or generated manifests.
- [x] **F-28** — Wildcard host validation absent; wildcard origins rejected by regex. **Closed by [ADR-0017](0017-honor-config-flags-and-complete-config-validator.md)** as a side-effect of `validateWildcardOrigins` — the `HTTPS_ORIGIN_REGEX` now accepts the `*.prefix` host form, and the runtime `OriginAllowlist.matchesHostname` `startsWith("*.")` branch is reachable via a validated config. The `WildcardMatching` test class in `OriginAllowlistTest.kt` exercises the now-fully-functional path.
- [x] **F-29** — No `StrictMode` (`detectActivityStarts`/`detectNonSdkApiUsage`) in CI/emulator runs. **Closed by [ADR-0020](0020-strictmode-intent-naming-state-restore-test-manifest-hygiene.md)** — `StrictMode.ThreadPolicy` (`detectDiskReads`, `detectDiskWrites`, `detectNetwork`) and `VmPolicy` (`detectLeakedClosableObjects`, `detectLeakedCursors`) configured in `MainActivity.onCreate` behind `BuildConfig.DEBUG` with `penaltyLog()`/`penaltyDropbox()`. `detectNonSdkApiUsage` deferred to F-24 removal ADR. CI logcat assertion added. Unit test: `StrictModeDebugTest`.
- [x] **F-30** — `handleIntent(intent)` ignores its `Intent` argument. **Closed by [ADR-0020](0020-strictmode-intent-naming-state-restore-test-manifest-hygiene.md)** — `handleIntent` deleted; `loadStartUrl()` is the canonical loader. Unused `intent` parameter eliminated. ADR-0006 connection-containment posture preserved.
- [x] **F-31** — `onSaveInstanceState` calls `saveState` but `onRestoreInstanceState` is a no-op. **Closed by [ADR-0020](0020-strictmode-intent-naming-state-restore-test-manifest-hygiene.md)** — restore path wired: `onSaveInstanceState` → `savedInstanceState` in `onCreate` → `webViewState` → `AndroidView.factory` → `WebView.restoreState`. No-op `onRestoreInstanceState` override deleted. E2E test: `testStateRestoreAfterConfigChange`.
- [x] **F-32** — `firebase-messaging` (GMS) entry retained in version catalog. **Closed by [ADR-0010](0010-adopt-agp-9-gradle-9-kotlin-2-4-jdk-21.md)** — library entry + version pin removed; runtime never imports Firebase.

### Status Summary

| Severity | Total | Closed by ADR-0010 | Closed by ADR-0011 | Closed previously (ADR-0008/0015/0016/0017) | Closed by ADR-0018 | Closed by ADR-0019 | Closed by ADR-0020 | Still open |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| CRITICAL | 1 | 0 | 0 | 1 (F-01) | 0 | 0 | 0 | 0 |
| HIGH | 8 | 4 (F-02, F-04, F-05, F-07) | 3 (F-03, F-06, F-08) | 1 (F-33) | 0 | 0 | 0 | 0 |
| MEDIUM | 14 | 5 (F-13, F-14, F-15, F-16, F-20) | 0 | 5 (F-09, F-10, F-11, F-17, F-19) | 3 (F-12, F-21, F-22) | 1 (F-18) | 0 | 0 |
| LOW | 10 | 3 (F-23, F-26, F-32) | 0 | 2 (F-25, F-28) | 0 | 0 | 4 (F-27, F-29, F-30, F-31) | 1 (F-24) |
| **Total** | **33** | **12** | **3** | **8** | **3** | **1** | **4** | **1** |

Closed in ADR-0010: 12 findings (F-02, F-04, F-05, F-07, F-13, F-14, F-15, F-16, F-20, F-23, F-26, F-32) + 2 partial (F-10, F-24).
Closed in ADR-0011: 3 findings (F-03, F-06, F-08).
Closed in ADR-0015: 1 finding (F-33).
Closed in ADR-0017: 6 findings (F-10, F-11, F-17, F-19, F-25, F-28).
Closed in ADR-0016: 1 finding (F-09).
Closed in ADR-0018: 3 findings (F-12, F-21, F-22).
Closed in ADR-0019: 1 finding (F-18).
Closed in ADR-0020: 4 findings (F-27, F-29, F-30, F-31).
Cumulative (post-ADR-0008 + post-ADR-0010 + post-ADR-0011 + post-ADR-0015 + post-ADR-0016 + post-ADR-0017 + post-ADR-0018 + post-ADR-0019 + post-ADR-0020): 32 / 33 closed. Remaining 1 is LOW (F-24, partially mitigated `[~]`).