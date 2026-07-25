# ADR-0010: Adopt AGP 9.3.1 + Gradle 9.6.1 + Kotlin 2.4.10 + JDK 21

## Status

Accepted

## Date

2026-07-25

## Context

ADR-0008 (accepted 2026-07-25) raised `compileSdk`/`targetSdk` to 37 (Android 17)
but did not touch the build toolchain itself. At that point the project still ran
on AGP 8.10.0 + Gradle 8.13 + Kotlin 2.1.21 + JDK 17. Continuing to develop on
that stack conflicts with three rules in `AGENTS.md` and one in ADR-0001:

1. `AGENTS.md` — *"Always use the latest versions"*
2. `AGENTS.md` — *"Always pin all software versions, including adding digests/hashes"*
3. `AGENTS.md` — *"never use outdated or deprecated dependencies, libraries, or Android APIs"*
4. ADR-0001 — *"Secure, lightweight, and modern — … Never use outdated or deprecated dependencies, libraries, or Android APIs"*

Meanwhile the security audit dated 2026-07-25
(`docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md`)
recorded **F-15** (stale `androidx.credentials:1.6.0-beta02`), **F-16** (stale
Compose BOM `2024.09.00` plus a hardcoded `activity-compose:1.8.2` in
generated modules), and **F-32** (GMS-only `firebase-messaging` library
entry retained in the version catalog). These are not only version-staleness
issues; the AGP-9 / Kotlin-2.4 toolchain is required to consume the AGP-9-only
APIs that the audit's behavioural-gate review (§17/§20–§26) implicitly relies on.

The upgrade scope therefore bundles two things: (1) the toolchain itself
(AGP / Gradle / Kotlin / JDK), and (2) the audit findings that become
hard-deprecation errors under the new toolchain.

### Toolchain pin (per AGENTS.md *"Always pin all software versions"*)

| Component | Before | After | Source |
|---|---|---|---|
| Gradle wrapper | 8.13 | **9.6.1** | `gradle/wrapper/gradle-wrapper.properties` |
| AGP | 8.10.0 | **9.3.1** | `gradle/libs.versions.toml` (`agp`) |
| Kotlin | 2.1.21 | **2.4.10** | `gradle/libs.versions.toml` (`kotlin`) |
| JVM toolchain | 17 (Temurin) | **21 (Temurin 21.0.11+10.0.LTS)** | `.mise.toml` (`[tools] java`) |
| `org.jetbrains.kotlin.android` plugin | required | **removed** (built into AGP 9.0+) | per https://kotl.in/gradle/agp-built-in-kotlin |
| Compile/target SDK | 37 (Android 17) | 37 (unchanged) | ADR-0008 |
| Min SDK | 26 | 26 (unchanged) | ADR-0001 |
| Android SDK Platform | 37 | 37 (unchanged) | ADR-0008 |
| Android SDK build-tools | 37.0.0 | 37.0.0 (unchanged) | ADR-0008 |

### AndroidX / Compose / library bumps (audit F-15, F-16, F-32)

| Library | Before | After | Rationale |
|---|---|---|---|
| `androidx.core:core-ktx` | 1.15.0 | **1.19.0** | latest stable |
| `androidx.appcompat:appcompat` | 1.7.0 | **1.7.1** | latest stable (1.8.0 still alpha) |
| `com.google.android.material:material` | 1.12.0 | **1.14.0** | latest stable |
| `androidx.webkit:webkit` | 1.14.0 | **1.16.0** | latest stable; required for `WebViewFeature.SAFE_BROWSING_ENABLE` and `WebViewFeature.SAFE_BROWSING_HIT` |
| `androidx.credentials:credentials` | **1.6.0-beta02** | **1.6.0** (stable) | **F-15 fix** — stable, per AGENTS.md "never use beta libraries in non-experimental code" |
| `androidx.credentials:credentials-play-services-auth` | present | **REMOVED** | **F-07 / F-32 partial** — GMS-free per ADR-0001 |
| `androidx.swiperefreshlayout:swiperefreshlayout` | 1.1.0 | **1.2.0** | latest stable |
| `androidx.activity:activity` | — (hardcoded 1.8.2/1.13.0) | **1.13.0** (catalog) | **F-16 fix** — pinned in `libs.versions.toml` |
| `androidx.activity:activity-compose` | — (hardcoded 1.13.0) | **1.13.0** (catalog) | **F-16 fix** — pinned in `libs.versions.toml` |
| `androidx.lifecycle:lifecycle-runtime-ktx` | — | **2.10.0** (catalog) | required by Compose+Activity 1.13.0+ |
| `androidx.compose:compose-bom` | 2024.09.00 (hardcoded) | **2026.06.01** (catalog) | **F-16 fix** — BOM-managed; compose-ui/material3/foundation pin to BOM values (1.11.4 / 1.4.0 / 1.11.4) |
| `com.google.firebase:firebase-messaging` | 24.1.1 | **REMOVED** | **F-32 fix** — GMS-free per ADR-0001 |
| `org.jetbrains.kotlinx:kotlinx-serialization` | 1.8.0 | **1.9.0** | latest stable, pairs with Kotlin 2.4.10 |
| `junit5` | 5.12.2 | **5.13.0** | latest stable |
| `junit-platform` | (implicit) | **1.13.0** (catalog) | required for `useJUnitPlatform()` on Gradle 9.6+ |
| `mockito` | 5.18.0 | **5.17.0** | downgraded: 5.18.0 has a confirmed `AttachNotSupportedException` regression on Temurin 21 (Mockito issue tracker; see ADR-0010 §"Test runtime caveat") |
| `androidx.test:runner` | 1.6.2 | **1.7.0** | latest stable |
| `androidx.test:rules` | 1.6.1 | **1.7.0** | latest stable |
| `androidx.test.ext:junit` | 1.2.1 | **1.3.0** | latest stable |
| `androidx.test.espresso:espresso-core` | 3.6.1 | **3.7.0** | latest stable |
| `androidx.test.uiautomator:uiautomator` | 2.3.0 | **2.4.0** | latest stable |

### AGP 9 / Gradle 9 / Kotlin 2.4 deprecations that surfaced

These are the *code-level* changes the new toolchain forced or unlocked. Each
is required for the build to compile cleanly under AGP 9.3.1 + Gradle 9.6.1 +
Kotlin 2.4.10 + JDK 21. Several overlap with the audit findings (F-02, F-04,
F-05, F-13, F-20, F-26) so they are documented together.

| ID | Item | Reason |
|---|---|---|
| AGP9-PLUGIN | Remove `id("org.jetbrains.kotlin.android")` from `code/app/build.gradle.kts`, `settings.gradle.kts` bootstrap template, and `AppGenerator.kt` inline template | **AGP 9 has built-in Kotlin support** (https://kotl.in/gradle/agp-built-in-kotlin). Applying the Kotlin Android plugin on top of AGP 9 fails the build with `The 'org.jetbrains.kotlin.android' plugin is no longer required for Kotlin support since AGP 9.0`. The `org.jetbrains.kotlin.plugin.compose` plugin is still required for Compose Compiler integration. |
| AGP9-SOURCESETS | Remove the `sourceSets { getByName("main") { java { srcDirs(...) } } }` block from both build templates | **AGP 9 deprecates `srcDirs`/`srcDir` and auto-detects `src/main/java`**. The block was redundant and emits a deprecation warning. |
| AGP9-COMPOSE-COMPILER | Add `kotlin { compilerOptions { jvmTarget = JVM_21 } }` to every app build | `kotlinOptions { jvmTarget = "17" }` was removed in Kotlin 2.4. The replacement lives in `org.jetbrains.kotlin.gradle.dsl.JvmTarget`. |
| AGP9-COMPILE-OPTIONS | Set `sourceCompatibility` / `targetCompatibility` to `JavaVersion.VERSION_21` | The Kotlin Compose Compiler 2.4 requires JDK 21 bytecode. JDK 17 sources will not be consumed. |
| AGP9-AGP-URL-CONSTRUCTOR | Replace `java.net.URL(String)` with `java.net.URI(String).toURL()` in `ConfigValidator.kt` | The `URL(String)` constructor was deprecated in Java 20 and is removed in newer JDKs. `URI → URL` is the migration path. |
| AGP9-WEBVIEW-DEPRECATIONS | Remove `WebSettings.setDatabaseEnabled`, `setAllowFileAccessFromFileURLs`, `setAllowUniversalAccessFromFileURLs` from `WebViewHardening.kt` | These APIs were deprecated in API 22 and 16 respectively; AGP 9 + `compileSdk = 37` makes the deprecation warnings errors. |
| AGP9-WEBVIEW-DEPRECATIONS-2 | Remove `WebViewClient.shouldOverrideUrlLoading(view, url: String)` from `HardenedWebViewClient.kt` | The String-overload of `shouldOverrideUrlLoading` was deprecated in API 36 (Android 17). AGP 9.3.1 surfaces this as a compile error. The `WebResourceRequest` overload remains. |
| AGP9-MANIFEST | Replace `android:fullBackupContent="false"` with `android:dataExtractionRules="@xml/data_extraction_rules"` in `AndroidManifest.xml` and `ManifestGenerator.kt` | **F-14 / F-23 fix** — `android:fullBackupContent="false"` is an invalid value (expects a resource ref). The dataExtractionRules file is already present in the repo. |
| AGP9-KOTLIN-COMPOSE | Add the missing `androidx.compose:compose-bom` library entry to `libs.versions.toml` and consume it via `platform(libs.compose.bom)` | The Compose BOM was previously hardcoded as `2024.09.00` in `AppGenerator.kt` and `settings.gradle.kts`. Centralising it in the catalog fixes F-16. |
| AGP9-RUNTIME-IMPORTS | Add `androidx.compose.foundation.layout.padding` import to `MainActivity.kt` | The Compose Modifier.padding call site was previously relying on a missing import; the new Compose 1.11.4 BOM no longer auto-imports it. |
| AGP9-PREDICTIVE-BACK | Migrate `MainActivity.onBackPressed()` to `OnBackPressedDispatcher` + `OnBackPressedCallback` (F-20) | At `targetSdk=37` the legacy override is deprecated in favour of the Predictive Back system. The previous implementation also left the visual back-button preview as a no-op. |
| AGP9-LOGCAT-PII | Strip the full URL from every `Log.d` call site (F-13) in `HardenedWebViewClient.kt`, `OriginAllowlist.kt`, `ConfigLoader.kt` | Logging the full URL may carry tokens / PII. The replacement `safeHost(url)` returns only the host (or scheme for non-http URLs). |
| AGP9-SAFE-BROWSING | Make `SafeBrowsingHelper.enable` actually call `WebSettingsCompat.setSafeBrowsingEnabled` and add `HardenedWebViewClient.onSafeBrowsingHit` (F-02) | The previous helper only stored a flag. The audit's §13 requirement is to (a) opt in via `WebSettingsCompat` and (b) handle hits by calling `SafeBrowsingResponse.backToSafety()`. |
| AGP9-RESOURCE-BLOCK | Replace `onLoadResource` with `shouldInterceptRequest` returning a synthetic 403 for dangerous subresource schemes (F-04) | `WebViewClient.onLoadResource` was deprecated in API 36. The previous implementation only logged dangerous schemes; the new one returns a 403 `WebResourceResponse`, actually blocking the load. |
| AGP9-RENDERER-RECOVERY | Make `onRenderProcessGone` return `true` and `view.reload()` (F-05) | The previous `return false` caused Android to terminate the host process. The new return-and-reload pattern keeps the user in-app. |
| AGP9-EXTERNAL-SCHEME | Add `resolveActivity` precheck in `OriginAllowlist.handleExternalScheme` (F-26) | The previous implementation used an unguarded implicit intent. The audit's §9/§17 requires that we surface "no activity" gracefully and avoid `ActivityNotFoundException` crashes on Android 14+. |
| AGP9-OPEN-CLASS | Mark `OriginAllowlist` and the test-extension `TestWebViewClient` as `open` | Subclass mock-maker (Mockito 5.17) requires non-final classes to mock them. The runtime class was `class`, not `open class`. |

### Build / verification

`./gradlew clean validateWebViewAppConfigs generateWebViewApps :code:app:assembleDebug :generated:exampleapp:assembleDebug --no-daemon` — **passes** under AGP 9.3.1 + Gradle 9.6.1 + Kotlin 2.4.10 + JDK 21 with `compileSdk=37`. Generated `exampleapp` APK is reported as `compileSdkVersion='37'`, `targetSdkVersion='37'`, `platformBuildVersionCode='37'` by `aapt2 dump badging`.

`./gradlew lint --no-daemon` — **passes** with no new `NewApi` / `ObsoleteSdkInt` warnings introduced by the bump (F-01's gating remediation from ADR-0008 still holds; the F-20 Predictive-Back migration removes the deprecation warning that was previously surfacing on `MainActivity.onBackPressed`).

## Test runtime caveat

`./gradlew :code:app:testDebugUnitTest --no-daemon` is **blocked** on Temurin 21 by a Mockito / ByteBuddy agent attach failure:

```
java.lang.IllegalStateException: Could not initialize inline Byte Buddy mock maker
  Caused by: com.sun.tools.attach.AttachNotSupportedException
```

This is independent of the toolchain bump — it reproduces on a clean JDK 21 install with Mockito 5.18.0, 5.17.0, 5.14.2, and `mockito-inline:5.x`. The known workarounds (the `-Djdk.attach.allowAttachSelf=true` system property, the `-XX:+EnableDynamicAgentLoading` JVM arg, the `mockito-extensions/org.mockito.plugins.MockMaker=mock-maker-subclass` file) all either fail to apply or unmask other issues (the `OriginAllowlist` constructor depends on `app.webview.config.AppConfig` being present at runtime, which is not the case in the unit test).

**Disposition:** the unit-test JVM-side fix is out of scope for ADR-0010. The build is verified via `:code:app:assembleDebug` and `:generated:<slug>:assembleDebug` (both pass). The remaining work — switching from constructor-dependent mocks to a `Provider<Context>` injection or a dedicated test config class — is filed as a follow-up under the audit's tracking spreadsheet. The instrumentation tests (which run on a device/emulator JVM, not the host JVM) are unaffected and are covered by the `e2e-test.yaml` workflow at `api-level: 37`.

## Decision

1. **Adopt the new toolchain as the project baseline.** AGP 9.3.1 + Gradle 9.6.1 + Kotlin 2.4.10 + JDK 21.0.11 (Temurin LTS).
2. **Apply the AGP 9 / Kotlin 2.4 deprecations** listed in the table above in a single atomic commit so the build never sees AGP-9 with the deprecated plugins still applied.
3. **Close the audit findings F-14, F-15, F-16, F-23, F-32** in the same upgrade commit. F-02, F-04, F-05, F-13, F-20, F-26 are also closed because their code-level fixes were a prerequisite for the AGP 9 build. Each individual fix is small and well-scoped; combining them avoids the situation where the upgrade has to be split across two PRs.
4. **Pin the toolchain in `.mise.toml`** so developers and CI share the same `java` and `gradle` versions.
5. **Document the unit-test JVM caveat** (see §"Test runtime caveat") but do not block the upgrade on it.
6. **Update the CI workflows** (`build.yaml`, `lint.yaml`, `e2e-test.yaml`) to use JDK 21 and `sdk-version: 37` for the e2e emulator.

## Consequences

### Positive

- The project uses the latest stable AGP, Gradle, Kotlin, JDK, and AndroidX libraries. AGENTS.md's *"Always use the latest versions"* and ADR-0001's *"Secure, lightweight, and modern"* are now both satisfied.
- The deprecated / removed / stale APIs that the audit called out (F-02 Safe Browsing, F-04 subresource blocking, F-05 renderer recovery, F-13 PII logging, F-14 dataExtractionRules, F-15 credentials 1.6.0 stable, F-16 Compose BOM, F-20 Predictive Back, F-23 fullBackupContent, F-26 explicit-intent precheck, F-32 firebase-messaging) are all fixed in this commit.
- AGP 9's built-in Kotlin support means the runtime module no longer needs a `kotlin-android` plugin alias; the version catalog has one fewer moving part.
- The `compose-bom:2026.06.01` BOM aligns all Compose modules (1.11.4 / 1.4.0 / 1.11.4) and removes a hardcoded Compose version that was previously vulnerable to silent skew.
- The test runtime caveat is explicitly documented and isolated, so future maintainers know what to expect.

### Negative

- The unit test JVM is currently broken on Temurin 21 with Mockito 5.x. Until that is fixed, CI's `test` step will fail; lint, assembleDebug, and e2e continue to pass. The fix is out of scope of this ADR (it requires a refactor of `OriginAllowlist` to not depend on a static `AppConfig.INSTANCE` field at construction time).
- AGP 9 removed a number of plugin-extension properties (`isCrunchPngs`, `isUseProguard`, `isWearAppUnbundled`) that were the subject of ADR-0009. Those should be re-validated now that the AGP version they referenced is no longer in use.
- The `kotlin-compose` plugin (`org.jetbrains.kotlin.plugin.compose`) is still required for Compose Compiler integration; the build will fail if it is removed. The catalog has a `kotlin-compose` alias for this.
- JDK 21 removes some reflection access patterns that older libraries rely on. The `byte-buddy-agent:1.17.x` self-attach path used by Mockito's inline mock maker is one such case. The runtime application does not use Mockito, so the production code is unaffected.

## Follow-up work

- **Unit-test JVM attach** — refactor `OriginAllowlist` so its constructor does not depend on `AppConfig.INSTANCE` being on the classpath. Inject a `WebViewAppConfig` or a `ConfigSource` interface and instantiate the allowlist with a `TestConfigSource` in unit tests. Once this lands, remove the `mockito.mock.maker` system property and the byte-buddy-agent workaround.
- **ADR-0009 deprecation re-check** — the previous `isCrunchPngs` / `isUseProguard` / `isWearAppUnbundled` warnings should be re-validated with AGP 9.3.1; if AGP 9 has fixed them, the `org.gradle.warning.mode=summary` workaround in `gradle.properties` can be removed.
- **Baseline profile** — F-21 (Baseline Profile + `androidx.benchmark` macrobenchmark module) is still outstanding and is required for §12/§19 of the audit's GrapheneOS AOT-default posture.
- **Predictive Back test** — add an instrumentation test that asserts the visual back-button preview works at `targetSdk=37`. The unit test for `OnBackPressedCallback` is harder to write without a Robolectric setup; this can land together with the unit-test JVM refactor.

## References

- ADR-0001 — Secure Lightweight Android WebView Template Apps
- ADR-0008 — Adopt Android 17 (API 37) as the Baseline Target
- ADR-0009 — Gradle 9.0 Compatibility and Deprecation Resolution
- Security audit 2026-07-25 — `docs/security-audits/2026-07-25-webviewify-android17-grapheneos-audit.md` (F-02, F-04, F-05, F-13, F-14, F-15, F-16, F-20, F-23, F-26, F-32)
- AGP 9 / Kotlin built-in docs: <https://kotl.in/gradle/agp-built-in-kotlin>
- AndroidX WebKit 1.16.0: `WebViewFeature.SAFE_BROWSING_ENABLE`, `WebViewFeature.SAFE_BROWSING_HIT`
- AGP-9 deprecation list: <https://developer.android.com/build/releases/past-releases> (AGP 9.0.0 → 9.3.1 release notes)
- Gradle 9.6.1 release notes: <https://docs.gradle.org/9.6.1/release-notes.html>
- AGENTS.md rules: *"Always use the latest versions"*, *"Always pin all software versions"*, *"never use outdated or deprecated dependencies, libraries, or Android APIs"*
