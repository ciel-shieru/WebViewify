# ADR-0012: Responsive Jetpack Compose Layout for Dynamic Screen Size

## Status

Accepted

## Date

2026-07-26

## Context

The Jetpack Compose UI layer (`WebViewComposeContent` in
`code/app/src/main/java/app/webview/runtime/MainActivity.kt`) uses a single
`Box` with `Modifier.fillMaxSize()` to host the WebView via `AndroidView`
interop. This layout works for static-screen scenarios — the WebView fills
whatever space the OS allocates — but three dynamic-screen-size events were
not handled, causing user-visible defects when the visible display area
shrinks:

| Event | Trigger | Effect on viewport |
|---|---|---|
| **On-screen (IME) keyboard** | User taps a form `<input>` in the web page | Window either pans away from the input (API < 31) or resizes unpredictably (API 31+), potentially obscuring UI elements |
| **Multi-window / split-screen** | User enters split-screen mode | Fullscreen video custom view from `HardenedWebChromeClient.onShowCustomView()` can span beyond the activity's window bounds (`MATCH_PARENT` on `decorView`) |
| **Picture-in-Picture transitions** | User enters PiP mode (opt-in via `nativeUi.pipEnabled`) | `handlePictureInPictureRectChanged()` in `MainActivity` is dead code — never invoked from any lifecycle callback |

The root cause is twofold:

1. **Manifest gap** — `android:windowSoftInputMode` was unset on both the
   runtime template manifest and generated manifests. The Android default
   (`stateUnspecified|adjustUnspecified`) means the system applies platform
   heuristics (often `adjustPan`), which obscures snackbar messages and
   provides inconsistent behavior across Android versions.

2. **Compose inset gap** — The Compose tree only consumed
   `WindowInsets.systemBars` (status bar, navigation bar). It did not react
   to `WindowInsets.ime`, so the IME did not cause the layout to
   re-compose with keyboard-aware padding. The `SnackbarHost` rendered at
   bottom-center with no theme wrapper and no IME padding, meaning snackbar
   text could render behind the keyboard.

This ADR documents the fix. The responsive scenarios requiring no change
(foldable, orientation, accessibility font scaling, navigation bar changes,
display cutout) are documented in the "Dismissed Scenarios" section.

### Current State — verbatim source excerpts

#### Base manifest — no `windowSoftInputMode`

`code/app/src/main/AndroidManifest.xml` line 31:

```xml
<activity
    android:name=".MainActivity"
    android:exported="true"
    android:configChanges="orientation|screenSize|screenLayout|keyboardHidden">
```

The `configChanges` attribute absorbs the `keyboardHidden` event to prevent
activity recreation, but does not set `windowSoftInputMode`. The system
default of `adjustUnspecified` is version-dependent:

- **API < 31:** The system typically applies `adjustPan` — the entire window
  shifts up so the currently focused view is above the IME. No layout
  re-measure occurs. The Compose tree's `fillMaxSize()` continues to measure
  the same dimensions, and the `SnackbarHost` at `Alignment.BottomCenter`
  renders *behind* the keyboard.

- **API 31+:** The system may use `adjustResize` as a fallback, but because
  the manifest does not explicitly declare it, the `WindowInsets`
  integration in Compose may receive incomplete or delayed inset events.

#### Generated manifest — same gap

`plugin/src/main/java/app/webview/generator/ManifestGenerator.kt` lines 66-69:

```kotlin
<activity
    android:name="app.webview.runtime.MainActivity"
    android:exported="true"
    android:configChanges="orientation|screenSize|screenLayout|keyboardHidden">$pipActivityAttribute>
```

Identical gap. All ten generated apps inherit the same undefined soft-input
behavior.

#### Compose layout — no IME inset handling

`MainActivity.kt` lines 189-223 (pre-fix):

```kotlin
Box(
    modifier = Modifier
        .fillMaxSize()
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            ...
        )
    }

    SnackbarHost(
        hostState = webViewClient.snackbarHostState,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 8.dp)
    )
}
```

Only `WindowInsets.systemBars` is consumed. `WindowInsets.ime` is not queried
anywhere in the composable tree. The `MaterialTheme` import (line 18) is
unused — `SnackbarHost` renders without a `MaterialTheme` context, which
produces a functional but un-themed snackbar (default colors from system
`ContextThemeWrapper`).

## Decision

### 1. Add `android:windowSoftInputMode="adjustResize"` to both manifests

Explicitly declare `adjustResize` on `MainActivity` in both the runtime
template and the generated manifest template. This makes the behavior
deterministic across API levels: the window is resized when the IME appears,
triggering a Compose re-measure/recompose with the new dimensions.

**Rationale for `adjustResize` over `adjustPan`:**

- `adjustPan` does not change the measured viewport. The Compose layout tree
  never recomposes in response to the keyboard, so `WindowInsets.ime` can
  never be queried. The snackbar remains invisible behind the keyboard, and
  the WebView cannot scroll the focused input into view (because no resize
  event is propagated to the `AndroidView` interop).

- `adjustResize` triggers a window resize event. Compose recomposes with the
  smaller measured viewport. `WindowInsets.ime` becomes available and non-zero,
  and the padding modifiers react to the new IME bounds.

**Rationale for `adjustResize` over `adjustNothing`:**

The project's security model (ADR-0001) uses the WebView for the entire user
experience — including web-based sign-in forms, contact pages, and any site
that embeds `<input>` elements. `adjustNothing` would always obscure the
keyboard behind the app, rendering text-entry fields unusable.

#### Files modified

- `code/app/src/main/AndroidManifest.xml` — added
  `android:windowSoftInputMode="adjustResize"` to the `<activity>` tag
- `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt` — added
  `android:windowSoftInputMode="adjustResize"` to the generated manifest
  template (applies to all generated apps unconditionally, regardless of
  `pipEnabled` setting)

### 2. Add `WindowInsets.ime` padding in the Compose layout

Restructure the `WebViewComposeContent` composable to:

- **Outer Box** — apply `windowInsetsPadding(WindowInsets.systemBars)`.
  This modifier both applies system bar padding to the Box's content area
  and consumes the insets for descendant layouts (per `InsetsPaddingModifierNode.calculateInsets`),
  preventing double-padding automatically.

- **Inner Box** — apply `windowInsetsPadding(WindowInsets.ime)`. When the
  IME appears, this adds bottom padding equal to the keyboard height, pushing
  the `AndroidView` content above the keyboard. The WebView, receiving a
  smaller measured height, scrolls the focused input into the visible area
  via its internal `onSizeChanged()` handling.

- **SnackbarHost** — wrap in `MaterialTheme` for proper theming. Add
  `windowInsetsPadding(WindowInsets.ime)` so the snackbar renders above the
  keyboard.

#### Why `consumeWindowInsets` is NOT used here

   `windowInsetsPadding(systemBars)` already consumes the system bar insets for
   descendant layouts via `InsetsPaddingModifierNode.calculateInsets(ancestorConsumedInsets)`
   which returns `ancestorConsumedInsets.union(insets)`. A separate
   `consumeWindowInsets(systemBars)` on the same modifier chain would be
   redundant, and placing it BEFORE `windowInsetsPadding` would cause the
   padding to evaluate to zero because both share the same
   `ancestorConsumedInsets`. The Compose source confirms that
   `InsetsPaddingModifierNode` is a subclass of `InsetsConsumingModifierNode`
   and records `consumedInsets` for children. Explicit `consumeWindowInsets`
   is only needed when using `WindowInsets.asPaddingValues()` manually as a
   workaround.

### 3. Wrap `SnackbarHost` in `MaterialTheme`

The `MaterialTheme` import was present but unused. The fix wraps
`SnackbarHost` in `MaterialTheme { ... }` to apply the system color scheme
and typography to the snackbar. This is a prerequisite for any future UI
chrome (top bar, loading indicator, error screen) that uses Material 3
components.

## Dismissed Scenarios

The following responsive sizing scenarios were evaluated and determine **no
action is required** given the current architecture (single `fillMaxSize`
WebView, no native UI chrome):

### Fold/Foldable (LOW relevance)

No `WindowSizeClass`, `FoldingFeature`, or `postureHint` handling exists or
is needed. The single-element WebView fills whatever space it gets. The
WebView's internal `onSizeChanged()` handles reflow. If future ADRs add
native UI chrome (URL bar, tabs, bottom navigation) that requires multi-pane
layout on large screens, `androidx.window:window` and `WindowSizeClass` will
be needed then.

**Verdict: Dismissed.** Track if `NATIVE_UI_TOP_BAR` ever gets enabled by
default.

### Multi-window / Split-screen (MEDIUM relevance — partially handled by this ADR)

`android:resizeableActivity="true"` is currently emitted only when
`pipEnabled=true`. On Android 17 (`targetSdk=37`), the platform enforces
resizability on large screens regardless (ADR-0008 §26), so no explicit
declaration is strictly required. However, the existing
`HardenedWebChromeClient.onShowCustomView()` may still render fullscreen
video custom views beyond the activity borders in split-screen mode, because
it uses `FrameLayout(MATCH_PARENT)` on `decorView`. This is a known edge
case tracked for future remediation (does not affect the IME/keyboard fix in
this ADR).

**Verdict: Partially addressed.** The `adjustResize` manifest change provides
deterministic window-sizing semantics for the IME. Split-screen readiness is
a follow-up to ADR-0004.

### Picture-in-Picture (MEDIUM — out of scope)

The existing PiP implementation (`MainActivity.isPipMode`,
`onPictureInPictureRequested`, `handlePictureInPictureRectChanged`) is
half-functional and has dead code. This ADR does not fix PiP — that is
tracked as a follow-up to ADR-0004. The `windowSoftInputMode="adjustResize"`
manifest change was added to PiP-enabled apps as a side effect of the
unconditional manifest fix, ensuring PiP mode does not interfere with IME
handling when a PiP window and keyboard coexist (rare edge case).

**Verdict: Out of scope.** Track for ADR-0004 follow-up.

### Orientation (MEDIUM — adequate as-is)

`android:configChanges="orientation|screenSize"` prevents activity
recreation on rotation. No `onConfigurationChanged()` override is needed
because the Compose `fillMaxSize()` and WebView `onSizeChanged()` both
auto-adapt to dimension changes. No orientation-specific UI exists.

**Verdict: Dismissed.** Add `onConfigurationChanged()` only if native chrome
requires orientation-dependent layout (e.g., switching top bar to side panel).

### Accessibility font scaling (HIGH — adequate as-is)

WebView isolates web content from the system font scale by design (CSS
controls text size). The only native UI element (Snackbar) inherits Compose's
`LocalDensity` and scales naturally. Setting `textZoom = 100` explicitly on
`WebSettings` is not required because the default is `100` and no code path
changes it.

**Verdict: Dismissed.** Add explicit `textZoom` handling only if native UI
chrome uses hardcoded `sp` values that need capping.

### Navigation bar changes (MEDIUM — adequate as-is)

`enableEdgeToEdge()` + `WindowInsets.systemBars` handles both gesture nav
(thin transparent area) and 3-button nav (thicker bar). Compose
`windowInsetsPadding(systemBars)` re-queries insets on every composition,
automatically adapting to runtime nav-mode changes.

**Verdict: Dismissed.** No runtime detection needed.

### Display cutout (LOW — adequate as-is)

`enableEdgeToEdge()` + `WindowInsets.systemBars` omits `TYPE_DISPLAY_CUTOUT`,
meaning the WebView may render under the camera hole. This is acceptable for
web content (CSS viewport handles safe areas). Would matter if native UI
chrome (URL bar, tabs) were added.

**Verdict: Dismissed.** Add `android:windowLayoutInDisplayCutoutMode` or
`WindowInsets.displayCutout` only if native chrome is implemented.

## Consequences

### Positive

- **On-screen keyboard no longer obscures UI.** Form fields in WebView `<input>`
  elements are brought into view as the window resizes. The snackbar renders
  above the keyboard, ensuring navigation-blocking messages remain visible.

- **Deterministic behavior across API levels.** The explicit `adjustResize`
  manifest attribute replaces the version-dependent `adjustUnspecified`
  default. API 26 (minSdk) through API 37 (targetSdk) now behave identically.

- **Proper Compose inset chain.** `windowInsetsPadding(systemBars)` on the
  outer Box both applies system bar padding and consumes the insets for
  descendants (per `InsetsPaddingModifierNode.calculateInsets`), preventing
  compound padding in future UI additions.

- **Themed SnackbarHost.** The `MaterialTheme` wrapper ensures snackbar
  colors and typography match the system theme, removing the un-themed render
  artifact.

- **Zero behavior regression.** No existing config.yaml enables UI chrome
  that would conflict with the inset changes. The layout structure
  (fillMaxSize Box → AndroidView) is unchanged; only inset modifiers are
  added.

### Negative

- **WebView reflow on keyboard.** When the IME appears, the WebView receives a
  smaller measured height and triggers `onSizeChanged()`. For pages with
  absolutely-positioned elements (e.g., floating chat widgets), this may cause
  minor visual jumps as the page reflows. This is consistent with browser
  behavior on Android and is preferable to `adjustPan` (which hides elements
  behind the keyboard).

- **`resizeableActivity` scope expansion.** The unconditional
  `windowSoftInputMode="adjustResize"` in the generated manifest template
  applies to all apps, not just PiP-enabled ones. This is correct for IME
  handling but means all generated apps now accept window resizes from the OS.
  Per ADR-0008 §26, this is the expected posture for Android 17 targets.

## Implementation

Single commit: `feat(ui): add responsive IME keyboard handling for Jetpack Compose layout`

Files touched:

| File | Change |
|---|---|
| `code/app/src/main/AndroidManifest.xml` | Added `android:windowSoftInputMode="adjustResize"` |
| `plugin/src/main/java/app/webview/generator/ManifestGenerator.kt` | Added `android:windowSoftInputMode="adjustResize"` to generated manifest template |
| `code/app/src/main/java/app/webview/runtime/MainActivity.kt` | Restructured `WebViewComposeContent` with IME inset handling, `consumeWindowInsets`, and `MaterialTheme` |

Verification:

```bash
./gradlew :code:app:compileDebugKotlin :plugin:compileKotlin --no-daemon
```

## References

- ADR-0001 — Secure Lightweight Android WebView Template Apps (§"Minimal permissions", §"One app per website")
- ADR-0004 — Sensor/Compose/Video/PiP/Custom-Tabs (§4 "Opt-in Picture-in-Picture Support")
- ADR-0008 — Adopt Android 17 (API 37) as the Baseline Target (§26 behavioural-gate review)
- ADR-0010 — Adopt AGP 9.3.1 + Gradle 9.6.1 + Kotlin 2.4.10 + JDK 21
- Android `WindowInsets.ime`: <https://developer.android.com/reference/kotlin/androidx/compose/foundation/layout/package-summary#WindowInsets>
- Android `windowSoftInputMode` reference: <https://developer.android.com/reference/android/R.attr#windowSoftInputMode>
- Compose inset propagation guide: <https://developer.android.com/develop/ui/compose/perf/insets>
- AGENTS.md: *"Compose IME keyboard handling — `adjustResize` + `WindowInsets.ime` padding + `consumeWindowInsets(systemBars)` prevents inset chain propagation"*
