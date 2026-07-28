# ADR 0003: Build Pipeline, Config Schema, and Layout Architecture Deviations

Status: Proposed

Date: 2026-06-21

## Context

This document records build pipeline, config schema, layout architecture, and Gradle plugin deviations from ADR-0001 that were not covered in ADR-0002 (which focused on security fixes and new features).

## Build Pipeline Deviations

### 1. Gradle Plugin Architecture

**ADR-0001 specifies:**
- Suggested commands: `./gradlew validateWebViewAppConfigs`, `./gradlew generateWebViewApps`, `./gradlew assembleAllWebViewAppsRelease`, `./gradlew bundleAllWebViewAppsRelease`, `./gradlew printWebViewAppArtifacts`
- Per-app commands: `./gradlew :generated:exampleapp:assembleRelease`, `./gradlew :generated:exampleweb:bundleRelease`

**Implementation adds:**
- `cleanBeforeAssemble` task in generated apps that deletes `build/` directory before assemble
- `cleanAllGeneratedApps` task that cleans all generated subproject build outputs
- `cleanApkName_<slug>` task that renames APKs to include app ID in filename
- `afterEvaluate` deferred task dependency registration replacing broken `tasks.named("assembleDebug")` calls
- `tasks.configureEach` hook that depends on `:generateWebViewApps` for all tasks except `generateWebViewApps` and `pluginJar`

**File**: `plugin/src/main/java/app/webview/generator/WebViewifyPlugin.kt` (lines 56-98, 106-136, 158-225)

### 2. Artifact Naming Convention

**ADR-0001 specifies:**
```text
exampleapp/app.webview.exampleapp-1.0.0+100.aab
exampleapp/app.webview.exampleapp-1.0.0+100.apk
exampleapp/assetlinks.json
```

**Implementation adds:**
- APK renaming to include slug name: `build/outputs/apk/<slugName>/<appId>-<version>+<versionCode>.apk`
- AAB naming follows standard AGP convention (not customized)
- Asset links stored at `build/assetlinks/<appId>/assetlinks.json`

**File**: `plugin/src/main/java/app/webview/generator/WebViewifyPlugin.kt` (lines 175-193)

### 3. Settings.gradle.kts Bootstrap

**ADR-0001 does not mention:**
- Dynamic project inclusion for generated apps
- Build file bootstrapping for generated modules

**Implementation adds:**
- `bootstrapGeneratedBuildFile()` function in `settings.gradle.kts` that generates stub `build.gradle.kts` for new apps
- Auto-inclusion of `generated:<slug>` projects
- Deferred task dependency registration using `afterEvaluate` with null checks

**File**: `settings.gradle.kts` (lines 42-104)

### 4. APK Renaming Feature

**ADR-0001 does not mention:**
- Post-assemble APK renaming to include app ID in filename

**Implementation adds:**
- `cleanApkName_<slug>` task registered per generated app
- APK files renamed from `app.webview.exampleweb-1.0.0+100.apk` to `exampleweb/app.webview.exampleweb-1.0.0+100.apk`
- Triggered by `assembleRelease` finalization

**File**: `plugin/src/main/java/app/webview/generator/AppGenerator.kt` (lines 175-193)

## Config Schema Deviations

### 1. New Config Fields

**ADR-0001 schema example:**
```yaml
nativeUi:
  topBar: false
  pullToRefresh: true
  offlineScreen: true

appLinks:
  enabled: true
  hosts:
    - exampleapp.example.com
```

**Implementation adds:**
- `NativeUiConfig` with `topBar`, `pullToRefresh`, `offlineScreen` boolean flags (defaults: `false`, `true`, `true`)
- `AppLinksConfig` with `enabled` flag and `hosts` list
- `SigningConfig` with `keyAlias` field
- `WebViewConfig.zoom` boolean (default: `true`)
- `PushNotificationsConfig.nativeProvider` string (default: `"none"`)
- `PushNotificationsConfig.allowedOrigins` list

**File**: `plugin/src/main/java/app/webview/generator/config/WebViewAppConfig.kt` (lines 43-68)

### 2. Config Validation Gaps

**ADR-0001 requires:**
- "Reject broad wildcard hosts by default, but allow if the wildcard is for all subdomains of an already allowed origin, up to 1 level"
- "Dangerous permissions must be disabled unless explicitly enabled"
- "`pushNotifications.enabled` requires `notifications` permission, a supported provider, a registration endpoint, and E2E tests"
- "Passkeys cannot be enabled unless signing certificate fingerprints are available for asset-link generation"

**Implementation status:**
- Wildcard host validation: **NOT IMPLEMENTED**
- Dangerous permission validation: **PARTIALLY IMPLEMENTED** - `mapPermissions()` allows any permission through
- Push notification permission validation: **NOT IMPLEMENTED**
- Passkey certificate validation: **NOT IMPLEMENTED**

**File**: `plugin/src/main/java/app/webview/generator/ConfigValidator.kt`

### 3. Permission Mapping Inconsistency

**ADR-0001 requires:**
- "requests only resources enabled in the app config"

**Implementation adds:**
- `mapPermissions()` shortcut mapping: `internet`, `network_state`, `microphone`, `camera`, `notifications`, `coarse_location`, `fine_location`
- Any permission string not in shortcuts is passed through unchanged
- No validation that permission requests are scoped to configured permissions

**File**: `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt` (lines 61-79)

## Layout Architecture Deviations

### 1. SwipeRefreshLayout with fitsSystemWindows

**ADR-0001 does not mention:**
- Layout hierarchy changes
- System window inset handling

**Implementation adds:**
- `SwipeRefreshLayout` wrapper around `WebView` in `activity_main.xml`
- `android:fitsSystemWindows="true"` on SwipeRefreshLayout for automatic top inset handling
- WebView insets listener with padding on all 4 sides and height adjustment
- Pull-to-refresh gesture integration

**File**: `code/app/src/main/res/layout/activity_main.xml` (lines 2-13)

### 2. Theme Configuration

**ADR-0001 does not mention:**
- Theme resource configuration
- Status bar and navigation bar styling

**Implementation adds:**
- `Theme.WebViewRuntime` extending `Theme.AppCompat.NoActionBar`
- `windowBackground`, `statusBarColor`, `navigationBarColor`, `windowLightStatusBar`, `colorAccent` configuration
- `windowLightNavigationBar` for API 27+

**File**: `code/app/src/main/res/values/themes.xml` (lines 3-9)
**File**: `code/app/src/main/res/values-v27/themes.xml` (lines 3-5)

### 3. Manifest Configuration Changes

**ADR-0001 requires:**
- "Only the launcher activity is exported by default"
- "If verified app links are enabled, the same activity may be exported with an `autoVerify` intent filter for configured hosts"
- "Disable Android Auto Backup by default with `android:allowBackup=\"false\"`"

**Implementation adds:**
- `android:allowBackup="false"` and `android:fullBackupContent="false"` in generated manifest
- `android:usesCleartextTraffic="false"` in generated manifest
- `android:networkSecurityConfig="@xml/network_security_config"` in generated manifest
- `android:configChanges="orientation|screenSize|screenLayout|keyboardHidden"` on activity
- `autoVerify` intent filter for configured app link hosts when `appLinks.enabled` is true

**File**: `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt` (lines 31-59)

## Plugin/Gradle Generator Deviations

### 1. Digital Asset Links Generation

**ADR-0001 specifies:**
- "The generated `assetlinks.json` must use the release signing certificate fingerprint that the website will verify"

**Implementation adds:**
- `DigitalAssetLinksGenerator` class with `generate()` method
- Hardcoded placeholder fingerprint: `"00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00"`
- Host-based app link relation inclusion when `config.appLinks.enabled` is true

**File**: `plugin/src/main/java/app/webview/generator/WebViewifyPlugin.kt` (lines 138-156)

### 2. Task Registration Pattern

**ADR-0001 does not mention:**
- Gradle task registration patterns
- Deferred dependency registration

**Implementation adds:**
- `cleanBeforeAssemble` task per generated app
- `cleanAllGeneratedApps` aggregated task
- `cleanApkName_<slug>` per-app APK renaming task
- `afterEvaluate` deferred task dependency registration
- `tasks.configureEach` hook for auto-dependency on `:generateWebViewApps`

**File**: `plugin/src/main/java/app/webview/generator/WebViewifyPlugin.kt` (lines 100-225)

### 3. APK Output Structure

**ADR-0001 specifies:**
```text
exampleapp/app.webview.exampleapp-1.0.0+100.aab
exampleapp/app.webview.exampleapp-1.0.0+100.apk
exampleapp/assetlinks.json
```

**Implementation adds:**
- APK files renamed to `build/outputs/apk/<slugName>/<appId>-<version>+<versionCode>.apk`
- AAB files follow standard AGP naming (not customized)
- Asset links stored at `build/assetlinks/<appId>/assetlinks.json`

**File**: `plugin/src/main/java/app/webview/generator/WebViewifyPlugin.kt` (lines 185-214)

## Summary

| Category | Count | Severity |
|---|---|---|
| Build pipeline additions (clean tasks, APK renaming) | 4 | Medium |
| Config schema extensions (nativeUi, appLinks, zoom) | 5 | Low |
| Config validation gaps (wildcards, push, passkeys) | 4 | High |
| Layout architecture (SwipeRefreshLayout, themes) | 3 | Low |
| Plugin/Gradle generator (assetlinks, task registration) | 4 | Medium |
| Permission mapping inconsistency | 1 | High |
| Placeholder fingerprint in assetlinks | 0 (closed by ADR-0019 — `finalizeAssetLinks<Slug>` task + sentinel-gated CI script) | Medium → closed |

The implementation deviates from ADR-0001 primarily in build pipeline automation, config schema extensions, and layout architecture. The most significant remaining concerns are:

1. **Permission mapping inconsistency** using URI schemes instead of Android permission strings
2. **APK renaming** changes artifact layout from ADR-0001 specification

### Build-pipeline `finalizeAssetLinks<Slug>` step (per ADR-0019)

Downstream of `assembleRelease`, the per-slug `finalizeAssetLinks<Slug>` Gradle task (registered by `WebViewifyPlugin.registerFinalizeAssetLinksTasks`) does the following:

1. Locate the produced release APK at `generated/<slug>/build/outputs/apk/release/`.
2. Read the signing-cert SHA-256 from the APK via `apksigner verify --print-certs` (with a `keytool -printcert -jarfile` fallback) — both are pinned in the toolchain (build-tools 37.0.0 per ADR-0008, Temurin 21 per ADR-0010).
3. Hard-fail if the release APK is missing, the fingerprint is not extractable, or the computed fingerprint matches the `PLACEHOLDER_FINGERPRINT` sentinel.
4. Write a real-fingerprint `assetlinks.json` to `generated/<slug>/build/assetlinks/release/assetlinks.json`.

The CI script `scripts/ci/build-release.sh` runs the task and asserts the produced file does not contain the `00:00:00:00` sentinel substring. Together with ADR-0017's `validatePasskeysCertAvailable` validator, this guarantees a passkey-enabled release cannot ship with the placeholder. The debug-build `finalizeAssetLinksDebug<Slug>` task is a soft-fail (placeholder acceptable for dev installs) and writes to `build/assetlinks/debug/`.

## References

- ADR-0001: Secure Lightweight Android WebView Template Apps
- [ADR-0017](0017-honor-config-flags-and-complete-config-validator.md): Honor Config Flags End-to-End and Complete ConfigValidator (F-19's `validatePasskeysCertAvailable` is the validation-time half paired with ADR-0019's runtime half)
- [ADR-0019](0019-real-signing-fingerprint-assetlinks-finalization.md): Real Signing-Fingerprint `assetlinks.json` Finalization (closes F-18; `finalizeAssetLinks<Slug>` task + sentinel-gated CI script)
- Gradle Plugin Development Guide: https://docs.gradle.org/current/userguide/plugin_plugin_extension_reference.html
- Android Manifest Documentation: https://developer.android.com/guide/topics/manifest/manifest-inblock-xml
