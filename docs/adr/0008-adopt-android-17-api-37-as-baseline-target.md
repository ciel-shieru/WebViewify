# ADR 0008: Adopt Android 17 (API 37) as the Baseline Target

Status: Accepted

Date: 2026-07-25

## Context

The Android 17 / GrapheneOS security audit dated 2026-07-25 (`docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`) records **1 CRITICAL finding**, F-01:

> `compileSdk`/`targetSdk` = 35 (Android 15), not 37 (Android 17). The entire checklist is scoped to API 37; nearly every §17/§20–§26 behavior is gated on `targetSdk=37` and is therefore not in effect.

The audit's reference checklist (`docs/security-audits/android17-grapheneos-security-checklist.md`) is scoped exclusively to `targetSdkVersion=37` / `compileSdk=37` (§1, §17, §19). Every Android-17-specific platform gate it specifies is keyed off `targetSdk=37`:

- §17 — Certificate Transparency default-on, Encrypted Client Hello (ECH) when both library and server support it, Predictive Back as the default gesture model, large-screen form-factor handling, conservative per-process memory limits.
- §20 — `android.permission.ACCESS_LOCAL_NETWORK` runtime permission (NEARBY_DEVICES group) is **mandatory** at `targetSdk=37` for direct local-network I/O.
- §21 — Safer Dynamic Code Loading extended to `System.load()` native libraries (throws `UnsatisfiedLinkError` for writable `.so`).
- §22 — ContactsContract CP2 PII column removal (`ACCOUNT_NAME`, `ACCOUNT_TYPE`, `ACCOUNT_TYPE_AND_DATA_SET` removed from the `Data` view) and `StrictColumns`/`StrictGrammar` for non-`READ_CONTACTS` queries.
- §23 — OTP-SMS 3-hour delay for standard `SMS_RECEIVED_ACTION` broadcasts.
- §24 — BAL restrictions extended to `IntentSender` (including immutable `PendingIntent.send()` from background).
- §25 — Background audio FGS-or-exact-alarm-with-`USAGE_ALARM` enforcement.
- §26 — Removal of legacy opt-outs for `android:resizeableActivity="false"` and fixed `android:screenOrientation` on large screens (`smallestScreenWidthDp >= 600`).

In addition, §1 records the GrapheneOS-relevant consequence that an app with a low `targetSdkVersion` lands in the more-permissive legacy SELinux domain (`untrusted_app_25`/`_27`-era) and loosens GrapheneOS hardware-identifier restrictions.

### Current State

`compileSdk = 35` and `targetSdk = 35` appear in **four** locations that must all be bumped together, otherwise the runtime template, the generated per-app modules, and the version catalog disagree:

| File | Lines | Role |
|---|---|---|
| `code/app/build.gradle.kts` | 9, 14 | Runtime template app. |
| `settings.gradle.kts` (`bootstrapGeneratedBuildFile`) | 100, 108 | Inline `build.gradle.kts` template inlined into every generated app at configuration time. |
| `plugin/src/main/java/app/webview/generator/AppGenerator.kt` | 111 | Inline build-file template emitted by the Gradle plugin for generated modules. |
| `gradle/libs.versions.toml` | 5–7 | Version-catalog entries (`compileSdk`, `minSdk`, `targetSdk`) consumed by the runtime template and (after F-16 lands) by the generated builds. |

`minSdk = 26` is fine and unchanged.

### Why this is CRITICAL rather than HIGH

F-01 is the gating remediation for the entire audit. The audit's "Recommended Remediation Order" puts F-01 first precisely because every other checklist finding that references §17/§20–§26 is conditional on the API bump actually taking effect. Examples of conditional findings:

- **F-22** (`ConnectivityManager` no-connectivity handling / `ACCESS_LOCAL_NETWORK`) is recorded as "PENDING — gated on F-01" in Appendix A for §20.
- **F-20** (Predictive Back) depends on the API-37 default gesture model being in effect; the deprecation warning in the lint baseline is only emitted when targeting API 37.
- Appendix A records §17 as "FAIL", §20 and §26 as "PENDING", and §19 as "PARTIAL — gated on F-01".

Without this bump the project is, with respect to the Android-17 baseline, "shipping an Android 15 app and labelling it Android-17-hardened" — a posture that contradicts ADR-0001's *"Secure, lightweight, and modern"* objective and AGENTS.md's *"Always use the latest versions"* / *"never use outdated or deprecated dependencies, libraries, or Android APIs"* rules.

## Decision

1. **Set `compileSdk = 37` and `targetSdk = 37`** in all four locations listed above in a single atomic Conventional Commit. The commit message uses the `[SECURITY]` prefix per `AGENTS.md` because F-01 is a CRITICAL security finding that violates the ADR-0001 "modern APIs" invariant (`fix(security): [SECURITY] adopt Android 17 (API 37) as baseline target per ADR-0008`).
2. **Pin Android SDK Platform 37 and build-tools 37** in the project toolchain. Where possible this is done via `mise.toml` (per AGENTS.md *"Use `mise` to install packages… where possible, and always maintain the project's `mise.toml`"*). The Android SDK manager exposes these as `platforms;android-37` and `build-tools;37.x`. The `ANDROID_HOME` environment variable already points at `/path/to/user/.android-sdk`; the SDK manager is invoked non-interactively from the install step. If `mise` cannot install the SDK packages, they are installed via the `sdkmanager` CLI and the fallback is documented in `README.md` together with the explicit versions and a `sha256` of each downloaded package's manifest (per AGENTS.md *"Always pin all software versions, including adding digests/hashes"*). Where AGP requires a specific `buildToolsVersion`, it is pinned explicitly rather than left to AGP's default.
3. **Re-run `./gradlew clean lint test`** after the bump and resolve every new API-37 lint error. Expected lint deltas (validated against the audit's §17/§20–§26 enumeration):
   - New `NewApi` warnings for any call site that requires API 37 (none anticipated — the runtime does not yet call API-37 APIs directly; this ADR does not introduce new API surface, only activates platform gates).
   - `PackageManager.NEW_TASK_*` / `Intent.FLAG_ACTIVITY_NEW_TASK` lint expects on implicit external intents (relevant to F-26 — out of scope here, see Follow-Up).
   - `OnBackPressed` deprecation warning on `MainActivity.onBackPressed` (relevant to F-20 — out of scope here, see Follow-Up).
   - Any `BLOCKED_SCHEME` / mixed-content warning dependent on the bumped `targetSdk` (none expected; mixed-content handling is unchanged).
4. **Document the behavioral-gate review below so the post-bump platform posture is fully recorded.** This is a paperwork step — no code is changed by it — but it is what ADR-0008 is required to deliver per the F-01 Resolution item 4.

### Behavioral-Gate Review After the Bump

For each Android-17 platform gate, the table records how the post-bump WebViewify posture changes from "platform gate not in effect (targetSdk=35)" to "platform gate in effect (targetSdk=37)". Findings marked **separate ADR / separate fix** are *not* introduced by ADR-0008; they are listed here as required context for any reader reviewing the gating remediation. Their remediation is the subject of separate findings from the same audit.

| § | Platform gate at `targetSdk=37` | Effect on WebViewify after the bump | Disposition in ADR-0008 |
|---|---|---|---|
| §17 | Certificate Transparency default-on for all TLS connections | CT logs are now enforced for every WebView HTTPS connection. `network_security_config.xml` does not opt out, so the default-on posture stands. No code change. | **Active by default.** Tracked here. |
| §17 | Encrypted Client Hello (ECH) used when library and server both support it | The WebView provider (Vanadium on GrapheneOS, Chrome/System WebView on AOSP) gains ECH whenever the upstream WebView implementation enables it. The runtime does not configure `<domainEncryption>`; it inherits the WebView provider's defaults. | **Inherits WebView provider posture.** Tracked here. |
| §17 | Predictive Back is the default gesture model | `MainActivity.onBackPressed` is now both deprecated (already a lint `deprecation` warning) and inconsistent with the predictive-back UX contract. The visual back-button preview will fall back to the no-op system frame. | **Gate active.** Fix is **F-20** — out of scope here. |
| §20 | `ACCESS_LOCAL_NETWORK` mandatory | The runtime does not perform local-network I/O and no `apps/*/config.yaml` declares a LAN host. The permission is therefore **not declared** (declaring it would force a runtime permission dialog with no functional benefit). The GrapheneOS Network toggle continues to control WAN connectivity as before. | **No-op for WebViewify** — permission intentionally undeclared. Tracked here. |
| §21 | Safer Native DCL: `System.load()` requires read-only `.so` | The runtime has **no native code** (`grep` finds no `CMakeLists.txt`, no `.so`, no `System.load*`, no `extern "C"`). The gate is therefore in effect but vacuous. | **N/A — no native code.** Recorded for future guard against accidental native-code introduction. |
| §22 | CP2 PII columns removed; `StrictColumns`/`StrictGrammar` for non-`READ_CONTACTS` queries | The runtime has no contacts access and no `READ_CONTACTS` permission. | **N/A — no contacts access.** |
| §23 | OTP-SMS 3-hour delay for standard `SMS_RECEIVED_ACTION` | The runtime has no `RECEIVE_SMS`/`READ_SMS` and no SMS handling. | **N/A — no SMS handling.** |
| §24 | BAL restrictions extended to `IntentSender`; new `ActivityOptions#setPendingIntentBackgroundActivityStartMode(MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE)` | Audit confirms **no BAL paths** exist (Appendix A §24 = PASS). `PendingIntent` is not constructed anywhere in the runtime; the activity has only `MAIN`/`LAUNCHER`. | **No-op for WebViewify.** Tracked here. |
| §25 | Background audio FGS-or-exact-alarm-with-`USAGE_ALARM` | No background audio features; no `mediaPlayback` foreground service; no `AudioFocusRequest`. | **N/A — no background audio.** |
| §26 | Large-screen `resizeableActivity="false"` / fixed `screenOrientation` ignored on `smallestScreenWidthDp >= 600` | `grep` of the repo's manifests finds **no** `android:screenOrientation` and **no** `android:resizeableActivity` attribute today. The runtime already lets the system default both, so the new gate is a no-op for the template app. `ManifestGenerator.kt` must ensure generated manifests also do not emit `resizeableActivity="false"` or a fixed orientation. | **No-op for current code.** Adds a lint guard for the generator (see Follow-Up). |
| §26 | Conservative per-process memory limits; offending processes killed with `ApplicationExitInfo.REASON_OTHER` + `getDescription()` substring `MemoryLimiter:AnonSwap` | The gate activates for every app, including WebViewify. There is no app-level opt-out and no manifest attribute (`am memory-limiter` is adb-only). The runtime has no in-process caching that would balloon the WebView renderer, but crash-monitoring code (none today) should treat `REASON_OTHER` + `MemoryLimiter:AnonSwap` as a recognisable signal. | **Active by default.** Crash-monitoring hook tracked here (no code added by this ADR). |
| §1 / GrapheneOS | Legacy SELinux domain retired; hardware-identifier restrictions tighten | At `targetSdk=35` the runtime lands in a legacy SELinux domain; at `targetSdk=37` the app is placed in the modern `untrusted_app` lineage and GrapheneOS's hardware-identifier restrictions (per `android.os.Build.getSerial()`/`getMeid()` etc.) tighten automatically. No code reads hardware identifiers, so this is behavioural-only. | **Active by default, behavioural-only.** Tracked here. |

The review confirms that **no code change beyond the four-line `compileSdk`/`targetSdk` bump, plus the toolchain pinning of SDK Platform 37 / build-tools 37, is required by F-01 specifically**. Every other behavioural consequence is either: (a) a no-op for the current code (no native code / no contacts / no SMS / no BAL / no background audio / no `screenOrientation` / no `resizeableActivity` today), (b) automatically enforced by the platform once `targetSdk=37` is set (CT, ECH, SELinux domain, conservative memory limits), or (c) gated on a *separate* audit finding (F-20 / F-22) that gets its own remediation.

## Non-Goals

- **Re-fixing F-02–F-32.** They are separate audit findings with their own commits. ADR-0008 is scoped to the gating remediation (F-01) and the behavioural-gate review that F-01's Resolution item 4 requires. Specifically:
  - F-02 (Safe Browsing enablement) and F-04 (`shouldInterceptRequest` for dangerous subresource schemes) get their own security-fix commits with `[SECURITY]` prefix.
  - F-03 (passkey opt-in `return`) and F-09 (passkey/push/UserData wiring-or-delete decision) — the audit suggests the latter gets documented in **ADR-0009** ("Passkey/Push runtime wiring"). ADR-0008 does not pre-empt that decision.
  - F-05 (renderer-crash recovery), F-06 (permission-resource mapping), F-07 (GMS-free dependency cleanup), F-08 (PiP manifest attribute) — each is an independent atomic fix.
  - F-19 (`ConfigValidator` extensions, including any `android.permission.ACCESS_LOCAL_NETWORK`-aware rule for `apps/<slug>/config.yaml` configs that declare LAN hosts) is a separate change; the §20 gate is documented here, the validator work is not.
  - F-20 (Predictive Back), F-21 (baseline profile), F-22 (`ConnectivityManager` + `ACCESS_LOCAL_NETWORK` awareness), F-26 (`mailto:`/`tel:` implicit-intent resolveActivity precheck), F-29 (`StrictMode` in CI), F-34 (release gate) — separate fix commits and possibly separate ADRs.
- **Adding new API calls that require API 37.** The bump is purely to activate platform gates. The runtime continues to target the `minSdk = 26` API surface. Any future use of API-37-only APIs (e.g., `ContactsPickerSessionContract`, `ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE`) requires a separate ADR and is not introduced here.
- **Revising ADR-0001's threat model or navigation policy.** The bump does not change the policy; it activates the platform enforcement of the existing policy.
- **Changing `minSdk`.** Stays at 26 (Android 8.0). The runtime's audience includes older GrapheneOS-eligible devices; lowering the floor is out of scope and raising it is not needed for any platform gate covered here.

## Consequences

### Positive

- Every Android-17 platform gate is now in effect: Certificate Transparency default-on for all WebView HTTPS connections; ECH inherited from the WebView provider; legacy SELinux domain exit; GrapheneOS hardware-identifier restrictions tightened; conservative per-process memory limits enforced.
- The audit's Appendix A status matrix moves §17 from "FAIL" to "PASS (active-by-default gates)", §20 from "PENDING" to "No-op for current configs (gate active, permission undeclared)", §26 from "PENDING" to "PASS (no `resizeableActivity`/`screenOrientation` opt-outs to ignore)", and §1 from "PARTIAL" to "PASS".
- The reference checklist (`docs/security-audits/android17-grapheneos-security-checklist.md`) is now defensible: the project it audits ships what it claims to ship. Subsequent remediations of F-02–F-32 are no longer "fixes for a checklist the app doesn't yet target".
- The lint baseline will surface new deprecation warnings (`onBackPressed`, implicit-`startActivity` from `FLAG_ACTIVITY_NEW_TASK` paths) that were previously hidden because the API-37 lint model was not active. This is a net positive: latent contract violations become visible.

### Negative

- SDK Platform 37 and build-tools 37 must be installed on every build host (CI, developer machine, release signer). Without the platform installed, `./gradlew lint` and `:generated:*:assembleDebug` will fail with `Failed to find target with hash string android-37`. The toolchain pin in `mise.toml` (or, failing that, an explicit `sdkmanager "platforms;android-37" "build-tools;37.0.0"` step documented in `README.md`) is mandatory.
- Existing instrumentation tests that assert on `targetSdk`-dependent behaviour (e.g., the Predictive Back contract) may need their assertions revisited — the audit recorded `RendererRecoveryTest`, `ManifestSecurityTest`, `NavigationSecurityTest`, `DataIsolationTest`, `PermissionRequestTest`, and `WebViewHardeningTest` as the relevant E2E coverage and each should be re-run after the bump.
- Some lint `NewApi` or `ObsoleteLintCustomCheck` warnings may surface from transitive dependencies whose lint `targetSdk`-aware rules expect API 37. The `lint { abortOnError = true; checkReleaseBuilds = true }` gate already in place means release builds will not pass with unexplained lint failures; any genuine lint errors must be triaged (and, where they originate in a transitive dependency, suppressed at the dependency-use site with a comment referencing this ADR).

## Implementation Plan

Each step is an atomic Conventional Commit. Steps 1 and 2 are dependencies for step 3; steps 3 and 4 are grouped into a single commit so the build never sees `targetSdk=37` declared before the SDK platform is installed.

1. **Toolchain pinning** — `chore(build): pin Android SDK platform 37 + build-tools 37` (or `tools/mise` equivalent). Adds explicit versions and, where applicable, digests/hashes per AGENTS.md.
2. **Documentation** — this ADR (`docs(adr): add ADR-0008 — adopt Android 17 (API 37) as baseline target`). Status set to `Accepted`.
3. **Build-file bump** — `fix(security): [SECURITY] bump compileSdk/targetSdk to 37 per ADR-0008`. Single commit touching all four locations (`code/app/build.gradle.kts`, `settings.gradle.kts`, `plugin/.../AppGenerator.kt`, `gradle/libs.versions.toml`). Run `./gradlew clean` first (per `AGENTS.md` build-failure rule *"Always clean all caches and `generated/` before retrying"*), then `./gradlew lint test --no-daemon`, then regenerate every `generated/<slug>/` module and rebuild with `:generated:<slug>:assembleDebug`.
4. **Audit-trail commit** — `docs(security): record ADR-0008 acceptance in the security audit's status matrix` — updates the audit's Appendix A `§17`, §20, §26 rows to reflect the activated gates. This is the paperwork step that closes F-01.

## Follow-Up Work

The bump activates the §17 / §20–§26 gates but does not remediate the **individual** findings that depend on those gates being active. They are listed here so that ADR-0008 readers can find the downstream work; each is owned by its finding ID, not by this ADR:

- **F-20** — `MainActivity.onBackPressed` migration to `OnBackPressedDispatcher` + `OnBackPressedCallback` for the predictive-back contract (now in effect at `targetSdk=37`).
- **F-21** — `baseline-profile.txt` + `androidx.benchmark` macrobenchmark module (relevant to §12/§19 and the GrapheneOS JIT-disabled AOT default).
- **F-22** — `ConnectivityManager.NetworkCallback` registration and `ACCESS_LOCAL_NETWORK`-aware logic (§18/§20; only matters once a config declares a LAN host or the GrapheneOS Network toggle needs graceful handling).
- **F-09** — wire-up-vs-delete decision for `PasskeyManager` / `PushNotificationManager` / `UserDataManager`; the audit suggests **ADR-0009** "Passkey/Push runtime wiring" as the dedicated ADR.
- **F-26** — `OriginAllowlist.handleExternalScheme` `resolveActivity` precheck and `try/ActivityNotFoundException` UX (§9/§17).
- **F-29** — `StrictMode` configuration in `debuggable` builds (`detectActivityStarts`, `detectNonSdkApiUsage`, `detectCustomSlowCalls`), §24/§34.
- **F-19** — `ConfigValidator` extensions (wildcard hosts, push requirements, permission allowlist, passkey cert availability) — relevant because F-01 activates the platform gate whose specific permission (`ACCESS_LOCAL_NETWORK`) the validator must learn to reason about if a future config does local-network I/O.
- Generator guard: a lint-or-test assertion that `ManifestGenerator` never emits `android:resizeableActivity="false"` or a fixed `android:screenOrientation` for `targetSdk=37` (per §26). Recorded separately; not part of ADR-0008.

## References

- ADR-0001: Secure Lightweight Android WebView Template Apps (`docs/adr/0001-secure-android-webview-template-apps.md`)
- ADR-0007: Enforce Origin Allowlist on Non-Main-Frame Navigations (`docs/adr/0007-enforce-origin-allowlist-on-non-main-frame-navigations.md`)
- Security audit (2026-07-25): `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md` (F-01 and Appendix A §17/§20/§26 status matrix)
- Reference checklist: `docs/security-audits/android17-grapheneos-security-checklist.md` (§1, §17, §19, §20–§26)
- Android 17 behaviour changes: https://developer.android.com/about/versions/17/behavior-changes-17
- Android 17 features (CT default-on, ECH, Safer Native DCL, Contact Picker): https://developer.android.com/about/versions/17
- AGENTS.md rules: *"Always use the latest versions"*, *"Always pin all software versions, including adding digests/hashes"*, *"Build failures — Always clean all caches and `generated/` before retrying"*.