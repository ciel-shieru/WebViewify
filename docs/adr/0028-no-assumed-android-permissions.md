# ADR-0028: No assumed Android permissions — all permissions must be YAML-declared

## Status

Proposed

## Date

2026-07-31

## Context

ADR-0001's permission policy states: *"Default manifest includes only `android.permission.INTERNET`."* Dangerous permissions (camera, microphone, geolocation, notifications, downloads) are opt-in via the YAML `permissions` list.

The implementation partially violates this principle in three places:

1. **Config default** (`plugin/.../config/WebViewAppConfig.kt:84`) — `permissions` defaults to `listOf("internet")`, meaning an app with no `permissions` section in YAML still gets `INTERNET`.

2. **Generator** (`plugin/.../ManifestGenerator.kt:22`) — `ACCESS_NETWORK_STATE` is unconditionally appended to every generated manifest, regardless of YAML content. If the mapped permission list is empty, a fallback to `INTERNET` exists (line 26). This means every app always gets both `INTERNET` and `ACCESS_NETWORK_STATE` by default.

3. **Base manifest** (`code/app/src/main/AndroidManifest.xml:4,10`) — Hard-codes both `INTERNET` and `ACCESS_NETWORK_STATE` in the shared runtime template. Since generated modules depend on `code/app` source files and share the same namespace (`app.webview.runtime`), AGP's manifest merge propagates these permissions into every generated app, regardless of YAML configuration.

### Why this matters

A deployer building a WebView app should have explicit control over what permissions their app declares on Google Play. Declaring `INTERNET` when it is not needed — for instance, an app loading only local content or a kiosk-mode app with no web requests — increases the app's attack surface and fails least-privilege audits. `ACCESS_NETWORK_STATE` is a normal permission (auto-granted, not runtime), but it signals network-aware behavior and should be declared only when the app actually uses `ConnectivityManager`.

### Prior art

- ADR-0017 (F-19) established the `permissions` shorthand set and validation in `ConfigValidator.validatePermissionsList`.
- ADR-0018 (F-22) introduced `NetworkConnectivityMonitor` which calls `ConnectivityManager.registerDefaultNetworkCallback()`, requiring `ACCESS_NETWORK_STATE`. The justification was that it is a "normal permission required by `ConnectivityManager.getActiveNetwork()`. This permission is always present in the manifest."

## Decision Drivers

- **Least privilege** — an app should declare only the permissions it actually needs.
- **Config-driven** — all permissions must flow from YAML, not from code assumptions.
- **Auditability** — a security reviewer should be able to look at the YAML and know exactly what permissions the app declares.
- **No behavioral regression** — apps that previously worked should not break. The offline-screen feature (`nativeUi.offlineScreen`) depends on `ACCESS_NETWORK_STATE` and must continue to work.

## Considered Options

- **Option A**: Remove all assumed permissions; auto-derive `ACCESS_NETWORK_STATE` from `nativeUi.offlineScreen`.
- **Option B**: Remove all assumed permissions; remove auto-derivation. Everything must be explicit in YAML, including `ACCESS_NETWORK_STATE`.
- **Option C**: Keep `INTERNET` as a hard-coded default (status quo for INTERNET only). Remove `ACCESS_NETWORK_STATE` auto-add.

## Decision

We will implement **Option A**: remove all assumed permissions from config, generator, and base manifest. Auto-derive `ACCESS_NETWORK_STATE` when `nativeUi.offlineScreen` is `true`, because the offline-screen feature is inextricably coupled to `ConnectivityManager` and cannot function without it.

## Rationale

**Why not Option B (pure explicit):** The offline-screen (`nativeUi.offlineScreen`) uses `ConnectivityManager.registerDefaultNetworkCallback()` which requires `ACCESS_NETWORK_STATE` at the OS level. The permission is a normal permission — auto-granted at install time, not a runtime permission. Requiring a deployer to remember to add `network_state` whenever they enable `offline_screen: true` is a discoverability hazard. Auto-deriving it mirrors how platform features like `android:hardwareAccelerated="true"` are always enabled — it is a plumbing concern, not a security policy decision the deployer should need to make.

**Why not Option C (keep INTERNET default):** ADR-0001's "Only `INTERNET` by default" was written to mean "INTERNET is the only permission you get without asking." It was not meant to codify INTERNET as an assumption. With `usesCleartextTraffic="false"`, `network_security_config`, and origin-allowlist enforcement, an app without `INTERNET` is functionally well-protected — it simply won't load web content. This is a valid configuration for a skeleton app or a locally-served content app. Forcing `INTERNET` prevents the deployer from achieving the goal of "no network access."

## Consequences

Positive:
- A deployer can build an app with zero permissions by omitting the `permissions` key entirely.
- Manifest inspection now reflects only what the deployer explicitly configured (plus auto-derived permissions for enabled features).
- Consistent with the least-privilege principle across all permission categories.

Negative:
- Existing apps that relied on the implicit `INTERNET` default must now add `internet` to their YAML `permissions` list. This is a breaking change for deployers who have not explicitly declared permissions.
- Deployers enable `nativeUi.offlineScreen` without understanding it auto-adds `ACCESS_NETWORK_STATE`. Mitigation: ADR documentation and generator log output.

Neutral or operational:
- `MainActivity` must gate `NetworkConnectivityMonitor.start()` behind a runtime check on the `PERMISSIONS` config constant, to avoid a `SecurityException` on Android 5.1+ when the permission is absent. Without the permission, `ConnectivityManager.registerDefaultNetworkCallback()` throws; the guard prevents this crash.
- `code/app/src/main/AndroidManifest.xml` becomes permission-free, carrying only `<queries>` elements and activity declarations. Generated manifests (which are independent XML files in `generated/<slug>/src/main/`) are the sole source of permission declarations.

## Alternatives Considered

### Option B: Pure explicit — no auto-derivation

Every permission, including `ACCESS_NETWORK_STATE`, would require an explicit YAML entry. Benefits include maximal transparency and no hidden behavior. Drawbacks include the discoverability hazard for `nativeUi.offlineScreen` users and the fact that `ACCESS_NETWORK_STATE` is a normal permission with no security risk — it auto-grants at install and provides only boolean connectivity state. The cost of requiring a deployer to know to add `network_state` outweighs the marginal privacy benefit.

### Option C: Keep INTERNET as hard-coded default

`INTERNET` remains in the base manifest and config default. `ACCESS_NETWORK_STATE` is removed from the generator. This partially addresses the problem (dangerous permissions are opt-in) but leaves `INTERNET` as an assumption. This is inconsistent: if we accept "INTERNET is always needed" for one permission, the principle erodes and other "always needed" arguments emerge.

### Status quo

No change. Existing code continues to assume `INTERNET` and `ACCESS_NETWORK_STATE` for all generated apps. This leaves the least-privilege audit finding unresolved: a security reviewer cannot determine the actual permission set from the YAML alone.

## Implementation

| Step | File | Change |
|------|------|--------|
| 1 | `plugin/.../config/WebViewAppConfig.kt:84` | `permissions` default: `listOf("internet")` → `emptyList()` |
| 2 | `plugin/.../ManifestGenerator.kt:15-27` | Remove unconditional `ACCESS_NETWORK_STATE` add. Remove `INTERNET` fallback. Add auto-derive `ACCESS_NETWORK_STATE` when `nativeUi.offlineScreen == true`. |
| 3 | `code/app/src/main/AndroidManifest.xml` | Remove `<uses-permission android:name="android.permission.INTERNET" />` and `<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />`. |
| 4 | `code/app/src/main/java/.../MainActivity.kt` | Gate `NetworkConnectivityMonitor.start()` behind a check for `"network_state"` in `AppConfig.PERMISSIONS`. |
| 5 | Tests | Update `ConfigParserTest`, `ConfigValidatorTest`, `ManifestSecurityTest` to reflect new defaults. |

### Guard in `MainActivity` (pseudo-code)

```kotlin
val hasNetworkState = AppConfig.PERMISSIONS.contains("network_state")
if (hasNetworkState && isOfflineScreenEnabled) {
    connectivityMonitor = NetworkConnectivityMonitor(
        connectivityManager = getSystemService(ConnectivityManager::class.java),
        onConnectivityRestored = { loadStartUrl() },
    ).also { monitor ->
        monitor.start()
        isOnline.value = monitor.isOnline
    }
}
```

When `hasNetworkState` is false, `isOnline` defaults to `true` (its declared default), so the offline screen will never trigger — which is correct because the app has no way to detect disconnection.

## Related ADRs

- [ADR-0001](0001-secure-android-webview-template-apps.md) — "Default manifest includes only `android.permission.INTERNET`" (amended by this ADR to remove even that assumption).
- [ADR-0017](0017-honor-config-flags-and-complete-config-validator.md) — F-19 permissions-list validation.
- [ADR-0018](0018-process-model-baseline-profile-connectivity-resilience.md) — F-22 `ConnectivityManager` + `ACCESS_NETWORK_STATE`.
