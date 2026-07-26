# ADR-0013: minSdk Rollback, App Branding Icons, and Snackbar SharedFlow Architecture

## Status

Accepted

## Date

2026-07-26

## Context

This ADR documents architectural decisions and implementation patterns emerged from the
commit history that are not yet covered by existing ADRs (0001–0012). Four significant
decisions lack documentation:

1. The **minSdk rollback** from 30 → 26 after a brief attempt to raise the floor
2. The **app branding icon generation** system for per-app launcher icons
3. The **Snackbar SharedFlow** architecture for user-facing notifications
4. The **zero-lint build policy** and its suppression rules

Each section is self-contained and covers the rationale, implementation, and
ongoing maintenance implications.

---

## 1. minSdk Rollback (30 → 26) — GrapheneOS Device Compatibility

### Background

Commit `f423561` (2026-06-22) bumped `minSdk` from 26 to 30 to support the
`hasUserGesture()` API on `WebResourceRequest`, which was needed for a
JavaScript-initiated navigation dialog. The feature added an `AlertDialog`
prompt for any non-user-gesture HTTPS navigation, allowing the user to
approve or deny before loading.

### Decision

Commit `9ab8963` reverted the entire feature, restoring `minSdk = 26`. The
revert was driven by two concerns:

1. **GrapheneOS device support** — The project targets security-conscious users
   who may run GrapheneOS on older hardware. Raising minSdk to 30 excludes
   devices that were previously supported. The audience explicitly includes
   older GrapheneOS-eligible devices (minSdk = 26 is the oldest Android
   version that supports the WebView API surface required by the runtime).

2. **Feature–cost mismatch** — The JS-initiated navigation dialog used
   reflection to query `hasUserGesture()` on API 30+, adding complexity for
   a feature that was triggered only on programmatic HTTPS redirection. The
   usability benefit (preventing unintended redirects) did not justify losing
   support for the entire API 26–29 device fleet.

### What Was Removed

The revert deleted approximately 75 lines from `HardenedWebViewClient.kt`:

- `pendingJsRequestUrl` and `pendingJsRequestView` state fields
- `hasUserGesture()` reflection helper
- `showJsInitiatedRequestDialog()` with its `AlertDialog.Builder` chain
- The `!hasUserGesture(request) && scheme == "https"` branch in
  `shouldOverrideUrlLoading`

### Rationale for Keeping minSdk = 26

- **WebView API availability** — All WebView APIs used by the runtime
  (`setSafeBrowsingEnabled` via `WebSettingsCompat`, `shouldInterceptRequest`,
  `onRenderProcessGone`, `SafeBrowsingResponse.backToSafety` guarded at API 27+,
  `onSafeBrowsingHit`) are available at API 26 with appropriate guards.
- **Compose interop** — `AndroidView` composables work at minSdk 26; there
  are no Compose APIs that require a higher floor.
- **Jetpack dependencies** — The Compose BOM (`2026.06.01`) and all AndroidX
  libraries used support API 26 as their stated minimum.

### Consequences

- Devices running API 26–29 are supported, preserving GrapheneOS
  compatibility on older hardware.
- JavaScript-initiated navigations without user gesture are not
  differentiated from user-initiated navigations. The origin allowlist
  provides the primary defense against unintended cross-origin redirects.
- Any future feature that requires `hasUserGesture()` or other API 30+
  exclusives must be guarded behind `Build.VERSION.SDK_INT` checks, not
  a minSdk bump.

### Verification

```bash
# All generated apps compile and run at minSdk = 26:
./gradlew clean generateWebViewApps :generated:<slug>:assembleDebug --no-daemon
```

### References

- Commit `f423561`: `feat(security): add JS-initiated navigation dialog and bump minSdk to 30`
- Commit `9ab8963`: `Revert "feat(security): add JS-initiated navigation dialog and bump minSdk to 30"`
- AGENTS.md gotcha: *"minSdk = 26 is intentional — audience includes older GrapheneOS-eligible devices"*

---

## 2. App Branding Icon Generation

### Background

ADR-0001 (§"Desirable Layout") shows `apps/<slug>/branding/{icon.png,splash.png}`
as the preferred directory structure for per-app branding assets. However, no
implementation was specified. The branding system was introduced later,
piggybacked on commit `524466f` (OAuth2 login fix, 2026-06-27), with assets
added for all apps in commit `7bbf97a` (2026-07-26).

### Config Schema

Each app's `config.yaml` may declare:

```yaml
branding:
  icon: apps/<slug>/branding/icon.png
```

The `icon` field is optional. When absent, the default `ic_launcher` fallback
is used. The `splash.png` from ADR-0001's directory layout is **not yet implemented.**

### Data Model

```kotlin
data class BrandingConfig(
    val icon: String? = null
)
```

Parsed by `ConfigParser.parseBrandingConfig()` with no validation that the path
resolves to an existing file at parse time. Missing files are silently skipped
during `copyBrandingResources()`.

### Implementation

The icon generation runs in the Gradle plugin's `AppGenerator.copyBrandingResources()`
and produces three artifacts:

#### a. Multi-density mipmap bundles

For each density bucket, the source icon is scaled using Java AWT `ImageIO`:

| Density | Scale Factor |
|---|---|
| `mdpi` | 1× |
| `hdpi` | 1.5× |
| `xhdpi` | 2× |
| `xxhdpi` | 3× |
| `xxxhdpi` | 4× |

**Notable decisions:**

- **Java AWT dependency** — The plugin uses `javax.imageio.ImageIO` on the Gradle
  daemon JVM. This requires a full JDK (not a JRE) with AWT image decoders. The
  Gradle daemon already runs a full JDK, so this is not a practical limitation,
  but it means the plugin does not work with headless JVM distributions that lack
  AWT image format support. SVG input is not supported — only raster formats that
  `ImageIO` can decode (typically PNG, JPEG, BMP).

- **PNG-only output** — Regardless of input format, all output is PNG:
  `ImageIO.write(bufferedImage, "png", out)`. The output filename preserves the
  original extension, creating a format mismatch if non-PNG input is used. This
  is not an issue in practice because all current icons are PNG.

- **Aspect-ratio preservation** — Non-square input icons are preserved as
  non-square mipmaps. Android launcher icons conventionally expect 1:1 aspect
  ratio, so the generator relies on the source icon being square.

#### b. Adaptive icon foreground drawable

A single 1024 × 1024 `drawable/<iconName>.png` is generated with the icon
centered vertically on a transparent background. The foreground image is
1024px wide; the height is scaled proportionally to preserve aspect ratio,
with vertical centering offset computed as `(drawableSize - scaledHeight) / 2`.

#### c. Adaptive icon XML

Identical `mipmap-anydpi-v26/<iconName>.xml` and
`mipmap-anydpi-v26/<iconName>_round.xml` files are generated:

```xml
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@android:color/white" />
    <foreground android:drawable="@drawable/<iconName>" />
</adaptive-icon>
```

Both normal and round variants share the same foreground and a hardcoded white
background. No monochrome layer, no tint configuration, no separate round
foreground.

#### d. Manifest icon reference

`ManifestGenerator` resolves the icon name from the `branding.icon` path:

```kotlin
val iconName = if (config.branding.icon != null) {
    config.branding.icon.split("/").last().substringBefore(".")
} else {
    "ic_launcher"
}
```

The generated manifest uses `android:icon="@mipmap/${iconName}"`, falling
back to `ic_launcher` when no branding is configured.

### Current Adoption

All 10 apps have `branding.icon` configured:
`exampleapp-c`, `exampleapp-d`, `exampleweb`, `webapp-e`, `exampleapp-f`, `exampleapp-g`, `exampleapp-h`,
`exampleapp-i`, `exampleapp`, `exampleapp-j`. Logos are sourced from official
repositories (see commit `7bbf97a` for the full attribution mapping).

### Consequences

**Positive:**

- Each generated app has its own visually distinct launcher icon, matching the
  branded website it wraps.
- The generation is fully automated — no manual icon scaling or resource
  preparation is needed.

**Negative:**

- **No splash screen support** — ADR-0001's directory layout includes
  `splash.png` but it is not implemented. Adding it requires changes to
  `BrandConfig`, `ManifestGenerator`, and the adaptive icon XML generation.
- **No SVG input support** — Java AWT's `ImageIO` does not decode SVG. Source
  icons must be pre-converted to raster format.
- **Format extension mismatch** — If a non-PNG file is used as input, the
  output writes PNG data with the original extension, causing potential
  Android resource loading issues.
- **No density validation** — There is no check that the source icon is
  large enough for the target densities. A 64×64 source icon scaled to
  xxxhdpi (256×256) will produce pixelated artwork.

### References

- Commit `524466f`: `fix(webview): resolve OAuth2 login flow crash and enforce Custom Tabs for login URLs`
- Commit `7bbf97a`: `feat: add app logos for all 9 apps without branding`
- ADR-0001 (§"Desirable Layout")

---

## 3. Snackbar SharedFlow Architecture

### Background

Commit `dabc4c0` (2026-06-22) migrated the snackbar notification system from
View-based `Snackbar.make(view, message, Snackbar.LENGTH_LONG)` to a
Compose-native `SharedFlow` pattern. The migration was necessitated by the
Jetpack Compose migration (`bcdec05`): View-based Snackbars rendered behind
the Compose overlay, making them invisible to the user.

### Architecture

The system uses two independent event paths that converge on a single
`SnackbarHostState`:

#### Path A — SharedFlow (security events)

```
HardenedWebViewClient._snackbarMessages (MutableSharedFlow)
    → emit via showBlockedMessage() / showSnackbar()
    → collected in MainActivity via webViewClient.snackbarMessages.collect
    → webViewClient.snackbarHostState.showSnackbar(message)
```

Triggers:
- Blocked URL navigation (`showBlockedMessage`)
- User-initiated snackbar (`showSnackbar`)
- Render process crash (`_snackbarMessages.tryEmit` direct call)

#### Path B — errorState LaunchedEffect (page-load errors)

```
onReceivedSslError / onReceivedHttpError
    → setOnLoadingStateChanged(loading = false, error = "...")
    → errorState.value = error (in LaunchedEffect)
    → errorState LaunchedEffect → snackbarHostState.showSnackbar(error)
    → errorState.value = null (drain after display)
```

Triggers:
- SSL errors (`onReceivedSslError`)
- HTTP errors (`onReceivedHttpError`)
- Render process crash (also via `setOnLoadingStateChanged`)

#### SharedFlow Configuration

```kotlin
private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 1)
val snackbarMessages = _snackbarMessages.asSharedFlow()
```

- `extraBufferCapacity = 1`: queues exactly one message. A second rapid
  `tryEmit` will be silently dropped. This prevents snackbar spam from
  rapid sequential events (e.g., multiple blocked navigations in quick
  succession) but means only the first message is displayed.
- `tryEmit` (not `emit`): non-blocking emission compatible with
  WebView callback threads (not restricted to CoroutineScope context).

### Race Condition (Commit 90bfca2)

Before the fix, `showBlockedMessage` called **both** paths simultaneously:

```kotlin
open fun showBlockedMessage(view: WebView, url: String) {
    val message = "Blocked: $url"
    _snackbarMessages.tryEmit(message)
    setOnLoadingStateChanged(loading = false, error = message)  // ← removed
}
```

This caused the same `SnackbarHostState` to receive two concurrent
`showSnackbar()` calls for the same event. The second call would queue
after the first, interrupting the display and causing the message to
appear and disappear instantly (or not appear at all).

**Fix**: Removed the `setOnLoadingStateChanged` call from `showBlockedMessage`,
so blocked-URL events use only the SharedFlow path. Page-load errors
(SSL, HTTP) continue to use only the `errorState` path.

### Current Emission Map

| Event | Path | Method |
|---|---|---|
| Blocked scheme | SharedFlow | `showBlockedMessage → _snackbarMessages.tryEmit` |
| Blocked intent URL | SharedFlow | `showBlockedMessage → _snackbarMessages.tryEmit` |
| Untrusted origin | SharedFlow | `showBlockedMessage → _snackbarMessages.tryEmit` |
| Blocked `mailto`/`tel`/`sms` | SharedFlow | `showBlockedMessage → _snackbarMessages.tryEmit` |
| SSL error | errorState | `setOnLoadingStateChanged(..., error)` |
| HTTP error | errorState | `setOnLoadingStateChanged(..., error)` |
| Render crash | **Both** | `_snackbarMessages.tryEmit` + `setOnLoadingStateChanged` |

The render crash is the only event that still uses both paths — this is
intentional, as the errorState path provides page-state feedback
(loading state reset) while the SharedFlow path provides user-facing
notification. This dual-emission is safe because the errorState LaunchedEffect
checks for non-null and drains immediately, so it does not conflict with
the SharedFlow collector.

### Consequences

**Positive:**

- Snackbar messages render correctly over the Compose overlay.
- Non-blocking SharedFlow emission works from WebView callback threads.
- Buffer capacity prevents notification spam.

**Negative:**

- Two emission paths with split responsibility are a maintenance burden.
  Future changes to `showBlockedMessage` must avoid calling `setOnLoadingStateChanged`
  unless the dual-emission pattern is understood (see AGENTS.md gotcha).
- Rapid sequential snackbar messages are dropped. If this is a concern,
  the buffer capacity should be increased or a `Channel` should be used.

### References

- Commit `dabc4c0`: `fix: show blocked messages via Compose SnackbarHost, remove progress bar, fix WebView sizing, reset loading state on errors`
- Commit `90bfca2`: `fix(webview): show blocked URL snackbar message consistently`
- ADR-0004 (§2 "Migrating to Full Jetpack Compose")
- ADR-0012 (Compose inset handling, SnackbarHost theming)
- AGENTS.md: *"Compose snackbar uses `SharedFlow`, not `LaunchedEffect`"*

---

## 4. Zero-Lint Build Policy

### Background

Commit `527817a` (lint cleanup, before the AGP 9 migration) achieved
zero lint errors, zero lint warnings, and zero compiler warnings. This
established a baseline that subsequent ADRs (0009, 0010) extended with
additional suppressions. The policy is enforced by `abortOnError = true`
in the lint configuration.

### Suppression Rules (`code/app/lint.xml`)

| Rule | ID | Rationale |
|---|---|---|
| Fallback PNG launcher icons | `IconLauncherShape` | `mipmap-*/ic_launcher.png` are legacy icons for API &lt; 26. On API 26+ the adaptive icon XML is used. The suppression is per-path, not global, so new custom icons are still checked. |
| Credential Manager GMS dependency | `CredentialDependency` | Lint suggests adding `androidx.credentials:credentials-play-services-auth`. This is GMS-dependent and forbidden by ADR-0001's "no third-party SDKs" rule. The Credential Manager API works on Android 14+ without the Play Services dependency. |
| Newer version available | `NewerVersionAvailable` | Advisory only. The version catalog is curated via version bump commits (ADR-0010), not lint. |
| Gradle dependency version | `GradleDependency` | Advisory only. Suppressed for the same reason. |

### Compiler Warning Resolutions

Commit `527817a` + subsequent commits resolved compiler warnings:

- **Deprecated `WebSettings` APIs**: `settings.databaseEnabled`,
  `settings.allowFileAccessFromFileURLs`,
  `settings.allowUniversalAccessFromFileURLs` — removed entirely
  (deprecated at API 22 and API 16; surface errors at compileSdk 37).

- **Deprecated `onBackPressed`**: Replaced with
  `onBackPressedDispatcher.addCallback(backCallback)` per ADR-0010
  (F-20, Predictive Back at targetSdk 37).

- **API 30+ `insetsController`**: Guarded with `Build.VERSION.SDK_INT`
  check and `@SuppressLint` for minSdk 26 compatibility.

### Consequences

**Positive:**

- Builds fail fast on new lint violations, preventing regressions.
- The suppression list is minimal and curated (4 rules with clear
  justifications tied to ADRs).
- Zero warnings policy surfaces deprecation warnings before they become
  errors at future SDK levels.

**Negative:**

- `IconLauncherShape` suppression hides shape issues on all PNG icons
  in the mipmap directories, not just the fallback. Custom branding
  icons with shape warnings will also be suppressed. This is acceptable
  because branding icons are sourced from official logos and the AWT
  generator produces adaptive icons, not legacy PNGs.

### References

- Commit `527817a`: `fix: resolve all lint errors and Kotlin compiler warnings`
- Commit `a897d95`: `fix(security): close audit F-02/F-04/F-05/F-13/F-20/F-26 per ADR-0010`
- ADR-0009 (§"What remains: AGP-internal deprecation warnings")
- ADR-0010 (§"Deprecated WebSettings APIs removal")

---

## Appendix: Other Undocumenteded Commits

The remaining undocumenteded commits are implementation details absorbed
into existing ADRs or are single-line fixes not worthy of an ADR:

| Commit | Subject | Covered By |
|---|---|---|
| `d77f7a6` | Restore missing `Intent` import | ADR-0006 (fix for ADR-0006 commit) |
| `5fb3afd` | Switch to `includeBuild` for plugin | ADR-0003 |
| `24f353f` | Suppress AGP internal deprecations | ADR-0009 |
| `1f9befb` | Remove repositories block, bump activity-compose | ADR-0009 |
| `527817a` | Lint/compiler warning cleanup | §4 above |
| `dabc4c0` | Compose Snackbar migration | §3 above |
| `90bfca2` | Snackbar race condition fix | §3 above |
| `f423561` | JS-initiated navigation dialog + minSdk 30 bump | §1 above (reverted) |
| `9ab8963` | Revert minSdk 30 → 26 | §1 above |
| `524466f` | OAuth2 login fix + branding scaffolding | ADR-0006 (OAuth2/Custom Tabs removed); §2 above (branding) |
| `7bbf97a` | App logo assets for 9 apps | §2 above |
