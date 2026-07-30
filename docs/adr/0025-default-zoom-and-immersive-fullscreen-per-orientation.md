# ADR 0025: Default Zoom and Immersive Fullscreen Per Display Orientation

Status: Proposed

Date: 2026-07-30

## Context

The current zoom config option, `webView.zoom: true|false`, is a boolean toggle that enables or disables built-in zoom controls. It provides no way to control the initial zoom scale or display mode a user sees when a page loads. Deployers have expressed a need for per-orientation display tuning — for example, showing a page at 85% vertical zoom for readability on phones, and 67% horizontal zoom for context on tablets. Similarly, hiding system bars (immersive/edge-to-edge fullscreen) is desirable for media-heavy sites displayed in landscape orientation.

This ADR covers two display-tuning decisions that share the same config pattern, parsing logic, and orientation-triggered application path:

- **Default zoom** — setting `WebSettings.setInitialScale()` per display orientation.
- **Default immersive fullscreen** — hiding system bars per display orientation via `WindowInsetsControllerCompat.hide()`.

The decisions could have been split into two ADRs per the ADR atomicity guideline. They are combined here because sharing the map-of-maps schema (`vertical` / `horizontal` keys under a parent config key) and the orientation-change re-application path would make two ADRs redundant and harder for deployers that want both options to evaluate together. If one decision is adopted without the other, the shared schema structure supports independent use — the config parser handles each key independently.

### Current Architecture Baseline

- `webView.zoom: true|false` enables or disables `WebSettings.builtInZoomControls` and `setSupportZoom` (see `WebViewHardening.kt:30-33`).
- `nativeUi` is the established config section for display-related user-experience flags (`systemBarGradient`, `pipEnabled`, `topBar`, etc.), parsed in `ConfigParser.kt:131-142`.
- Generated `AppConfig.kt` constants feed reflection helpers (`ConfigLoader.kt`) at runtime.
- `MainActivity.kt` already calls `enableEdgeToEdge()` for system bar edge-to-edge rendering (ADR-0022).

## Scope

This ADR decides:

- **Config schema** — new sub-keys under `nativeUi` for per-orientation zoom and fullscreen.
- **Schema nesting** — map-of-maps with `vertical` / `horizontal` keys for each parent key.
- **Nullability** — absent or `null` values mean the app does not override the display default.
- **Value bounds** — zoom is an integer 1–100 representing percentage; fullscreen is a boolean.
- **Runtime mechanism** — `setInitialScale()` for zoom and `WindowInsetsControllerCompat.hide()` for immersive fullscreen, applied at page load and re-applied on orientation change.

This ADR does not decide:

- Orientation locking — `screenOrientation` and `setRequestedOrientation()` are ignored for apps targeting Android 17 (API 37) on displays with sw ≥ 600dp (see `kb://android/about/versions/17/changes/ff-restrictions-ignored`). This ADR only hides or shows system bars; it does not lock device rotation.
- User-adjustable zoom presets — the deployer sets defaults; pinch-zoom overrides them. If the user adjusts zoom, the value does not persist across page loads. This is acceptable as "default" implies initial state.
- Animated transitions when switching between zoom/fullscreen states on orientation change.
- Memory caching of zoom state across process-death recovery.

## What Changed Since Prior ADRs

No prior ADR governs display zoom or fullscreen behavior. The current `webView.zoom` (boolean, added per ADR-0003 §Config Schema Deviations) only controls whether zoom controls are present.

Related decisions that set context:

- ADR-0022 introduced `nativeUi.systemBarGradient` and dynamic system bar rendering — establishing `nativeUi` as the section for display-experience options.
- ADR-0023 and ADR-0024 integrated scroll-based color sampling and coroutine lifecycle into `MainActivity.kt`.
- ADR-0017 established the config-flag-honoring pattern: every config key must flow from YAML → `WebViewAppConfig` → `AppGenerator` → generated `AppConfig.kt` → runtime via `ConfigLoader`.

## Decision Drivers

- **Config consistency** — all display-experience options live under `nativeUi`.
- **Deployer flexibility** — independent values per orientation, independent opt-in.
- **Security** — no new JS bridge, no orientation locking (user controls rotation), no new permissions.
- **Android 17 compatibility** — orientation restrictions ignored on large screens; only bar visibility is controllable.
- **Reversibility** — defaults to no change. Apps without the config are unaffected.
- **Schema parsimony** — map-of-maps avoids four flat keys (`defaultZoomVertical`, `defaultZoomHorizontal`, `defaultFullscreenVertical`, `defaultFullscreenHorizontal`) that are hard to scan.

## Decision

We will add two new sub-keys under `nativeUi` in `config.yaml`:

- `defaultZoom` — nullable map with `vertical` and `horizontal` keys, each an integer 1–100 (percentage) or absent/`null` (native WebView default).
- `defaultFullscreen` — nullable map with `vertical` and `horizontal` keys, each a boolean or absent/`null` (do not alter system bar visibility).

YAML schema:

```yaml
nativeUi:
  defaultZoom:
    vertical: 85
    horizontal: 67
  defaultFullscreen:
    vertical: false
    horizontal: true
```

At runtime, the app applies the configured values per orientation:

- **Zoom** — calls `WebSettings.setInitialScale(zoom)` when the current orientation matches the configured orientation. Applied on every page load. Pinch-zoom by the user overrides; the override does not persist across page navigations.
- **Fullscreen** — calls `WindowInsetsControllerCompat.hide(WindowInsetsCompat.Type.systemBars())` when the current orientation matches and `defaultFullscreen` is `true` for that orientation. System bars remain swipe-revealable for user access.

On orientation change (detected via `Configuration.ORIENTATION_PORTRAIT` / `ORIENTATION_LANDSCAPE` in a `ComponentCallbacks.onConfigurationChanged()` listener), the app re-evaluates and re-applies both zoom and fullscreen for the new orientation.

## Rationale

### `nativeUi` placement over separate top-level section

`nativeUi` already groups display-experience flags (`systemBarGradient`, `pipEnabled`, `topBar`, `pullToRefresh`). Zoom presets and immersive fullscreen are the same category of deployer-controlled display tuning. A separate top-level key would fragment display-related options and force deployers to consult two sections.

### Map-of-maps over flat keys

Flat keys (`defaultZoomVertical`, `defaultZoomHorizontal`, `defaultFullscreenVertical`, `defaultFullscreenHorizontal`) are hard to scan and error-prone to type. The map-of-maps form groups related options, making config files more readable. It also generalizes — if a future ADR adds a third orientation category, the pattern extends naturally.

### Nullable values over mandatory values

Absent or `null` values mean "do not override" — the app uses the WebView provider's native defaults. This is a safe default: most sites render correctly at 100% zoom, and most deployers only need per-orientation tuning for specific form-factor edge cases. Mandatory values would force every deployer to explicitly set defaults they do not need.

### `setInitialScale()` over `WebSettings.textZoom`

`textZoom` (accessible via `WebSettingsCompat.setTextZoom()`) scales only text, not layout. It produces readable fonts but creates broken layouts — images, buttons, and containers do not scale proportionally. `setInitialScale()` scales the entire viewport, preserving the page's relative proportions. It is the correct primitive for a "default zoom level" feature.

### Immersive mode over orientation locking

Android 17 ignores `screenOrientation`, `setRequestedOrientation()`, and aspect ratio restrictions for apps targeting API 37 on displays with sw ≥ 600dp. Orientation locking is unreliable at our targetSdk. Hiding system bars (immersive mode) achieves the user's stated goal ("fullscreen") — displaying the WebView content without status or navigation bar chrome — while respecting device rotation.

## Alternatives Considered

### Status Quo: No Per-Orientation Display Config

Retain the current boolean `webView.zoom` and do not add zoom presets or fullscreen config.

**Pros:** No new config complexity. Existing apps unaffected.
**Cons:** Deployers cannot tune display experience per orientation. Tablet and foldable deployments lack zoom presets for readability.
**Reason rejected:** The deployer requirement for per-orientation tuning is explicit. The config approach is reversible (opt-in, nullable defaults).

### Option A: Separate Top-Level Config Section

Create a new config section (e.g., `display`) at the root level of `config.yaml` instead of nesting under `nativeUi`.

**Pros:** Clear separation from other `nativeUi` flags.
**Cons:** Fragments display-related options across two config sections. Deploys with many apps must consult multiple sections. Adds a new top-level key to the already extensive config schema.
**Reason rejected:** `nativeUi` is the established section for display-experience options. Nesting keeps the schema consistent.

### Option B: Single Orientation-Agnostic Keys

Use single `defaultZoom` (integer) and `defaultFullscreen` (boolean) without `vertical` / `horizontal` nesting.

**Pros:** Simpler YAML. Fewer config keys to parse and validate.
**Cons:** Cannot express different display preferences per orientation. A site that needs 85% zoom in portrait but 67% in landscape cannot be configured.
**Reason rejected:** The deployer requirement is explicitly per-orientation. The map-of-maps pattern generalizes cleanly.

### Option C: `WebSettings.textZoom` Instead of `setInitialScale()`

Scale only page text via `textZoom` rather than the entire viewport via `setInitialScale()`.

**Pros:** `textZoom` is a stable API. Scales fonts proportionally across different font sizes.
**Cons:** Does not scale layout elements — images, buttons, and containers break. Unsuitable as a "default zoom level" feature. Better suited for an accessibility feature (e.g., a user-facing text-only zoom) that is out of scope for this ADR.
**Reason rejected:** `setInitialScale()` preserves the page's visual proportions. `textZoom` is the wrong primitive for a layout-level zoom feature.

### Option D: Lock Orientation Along With Fullscreen

Use `setRequestedOrientation()` to lock the device to a specific orientation (e.g., landscape) when immersive fullscreen is enabled.

**Pros:** Provides a controlled viewing mode on supported devices. Useful for video-first sites.
**Cons:** `screenOrientation` and `setRequestedOrientation()` are ignored for apps targeting Android 17 (API 37) on displays with smallest width ≥ 600dp. Our targetSdk is 37. The lock would silently fail on tablets and foldables. See `kb://android/about/versions/17/changes/ff-restrictions-ignored`.
**Reason rejected:** The locking mechanism is unreliable at our targetSdk. Immersive bar-hiding achieves the stated "fullscreen" goal without depending on a deprecated orientation-restriction API.

## Security Analysis

| Concern | Impact | Mitigation |
|---------|--------|------------|
| `setInitialScale()` applied on page load | Negligible | Scales the WebView viewport. No JS evaluation. No new permissions. |
| `WindowInsetsControllerCompat.hide()` hides system bars | Low | Bars remain swipe-revealable. User can access system controls at any time. Consistent with edge-to-edge pattern (ADR-0022). |
| Orientation change listener | Low | Uses `ComponentCallbacks.onConfigurationChanged()`. No sensor access. No orientation locking. |
| Zoom value injection | Low | Validated at config parse time: integer 1–100. Out-of-range values rejected by `ConfigValidator`. |
| No JS bridge involved | — | Both mechanisms are purely native WebView settings. Consistent with ADR-0001. |

## Consequences

### Positive

- Deployers can tune per-orientation zoom for readability (e.g., 85% portrait, 67% landscape).
- Immersive fullscreen removes system bar chrome for media-heavy sites in landscape.
- Safe defaults — absent config keys are ignored. Apps without the feature are unaffected.
- Consistent with existing `nativeUi` config pattern and ADR-0017's config-flag-honoring model.

### Negative

- `setInitialScale()` is reset on each page navigation. User pinch-zoom does not persist across page loads. This is expected behavior — the feature sets a "default" initial state, not a persistent user preference.
- Immersive fullscreen hides both status and navigation bars. On swipe-heavy sites, the absence of visible bars may confuse users unfamiliar with swipe-reveal gestures. The bars are accessible by swiping from screen edges.
- One additional `ComponentCallbacks` listener and one orientation-check branch on page load.

### Neutral

- Existing `webView.zoom` (boolean, zoom controls toggle) remains unchanged. The two are independent: `webView.zoom` controls whether pinch-zoom controls are present; `defaultZoom` controls initial scale.
- Apps that do not configure `defaultZoom` or `defaultFullscreen` are completely unaffected — their config keys are `null` and the runtime skips the corresponding code paths.
- The config parser and validator additions are gated under nullable fields — no breaking changes to existing `config.yaml` files.

## Config Layer Changes

### `nativeUi.defaultZoom`

- **Type**: Map with optional `vertical?: Int` and `horizontal?: Int` keys.
- **Range**: 1–100. Represents percentage of default viewport scale.
- **Default**: Absent/`null` — app does not call `setInitialScale()`.

### `nativeUi.defaultFullscreen`

- **Type**: Map with optional `vertical?: Boolean` and `horizontal?: Boolean` keys.
- **Default**: Absent/`null` — app does not call `WindowInsetsControllerCompat.hide()`.

### Validation Rules

- Zoom value outside [1, 100] is rejected with an actionable error.
- Non-integer zoom values are rejected at parse time.
- `defaultZoom` and `defaultFullscreen` are independent — each is valid without the other.

## References

- ADR-0003: Build Pipeline, Config Schema, and Layout Architecture Deviations (initial `webView.zoom` as boolean)
- ADR-0017: Honor Config Flags End-to-End and Complete ConfigValidator (config-flag-honoring model)
- ADR-0022: Dynamic System Bar Color — Page-Color Blending (established `nativeUi` as display-experience section)
- [Android `WebViewSettings.setInitialScale`](https://developer.android.com/reference/android/webkit/WebSettings#setInitialScale(int))
- [Android `WindowInsetsControllerCompat.hide`](https://developer.android.com/reference/androidx/core/view/WindowInsetsControllerCompat#hide(int))
- Android 17 orientation restriction removal: `kb://android/about/versions/17/changes/ff-restrictions-ignored`
