# ADR 0022: Dynamic System Bar Color — Page-Color Blending for Status and Navigation Bars

Status: Accepted (Revised)

Date: 2026-07-30

## Context

WebViewify apps currently render system bars (status bar, navigation bar) with a fixed `#000000` (pure black) background, controlled by `Theme.WebViewRuntime` in `values/themes.xml`. The app already uses `enableEdgeToedge()` — the WebView draws under both system bars, and the platform applies a translucent scrim over them.

Many web pages display distinct background colors across their visible viewport — a green header, a brown footer, a white content area. The fixed-black system bars create a jarring visual disconnect between the OS chrome and the page content.

The Android platform's dynamic color API (`WindowInsetsControllerCompat.setSystemColor` or direct `window.setStatusBarColor()` / `setNavigationBarColor()`) only supports a single solid color for each bar — there is no API to set different colors per bar. ADR-0022 introduces a Compose-based approach that draws solid-color overlays in the system bar regions, sourced from the actual pixel colors of the current page.

### Scope

This ADR decides:

- **How page colors are captured** — native `PixelCopy.request()` pixel sampling vs. JavaScript-based extraction vs. HTML meta tags.
- **How system bar colors are rendered** — Compose solid-color overlay composables vs. Compose gradient overlay composables vs. platform `setStatusBarColor`/`setNavigationBarColor` API vs. platform dynamic color API.
- **When sampling occurs** — page load only vs. scroll-based vs. frame-rate.
- **How icon appearance adapts** — luminance-based auto-detection vs. fixed light/dark icons.
- **Opt-in model** — per-app config key gated under `nativeUi`.

This ADR does not decide:

- Exact composable rendering details — these are implementation details.
- Foldable device handling (mid-window status bars) — out of scope for the initial implementation.
- Any changes to `enableEdgeToEdge()` behavior or the existing `windowInsetsPadding` chain.
- How the offline screen's theme is affected — it remains unaffected by this feature.

## Decision Drivers

- **No JS-native bridge**: ADR-0001's security model prohibits `addJavascriptInterface` and discourages JS-native communication. The color extraction mechanism must not introduce a new JS bridge.
- **Independent top/bottom colors**: The feature requires different colors for the status bar and navigation bar, derived from the topmost and bottommost colors of the visible viewport. The platform API does not support this.
- **Performance**: PixelCopy captures a Bitmap from the composited framebuffer. Sampling frequency must minimize overhead. Page-load only was selected over scroll-based tracking.
- **Contrast safety**: System bar icons must remain legible against the bar background. Icon appearance must adapt to sampled color brightness.
- **Opt-in**: The feature incurs a per-page-load cost. Apps with known color schemes or running on low-end devices should be able to opt out.
- **No new permissions**: The implementation must not require additional Android permissions.
- **Graceful degradation**: The feature must not crash or break the WebView when capture fails, on pre-API 29 devices, or when the page is blank.

## Decision

We will use **native pixel sampling** via `PixelCopy.request(Window, Rect, Bitmap, Listener, Handler)` to extract the topmost and bottommost pixel colors from the visible WebView viewport on each page load, render **Compose solid-color overlay composables** in the system bar regions, and **auto-adapt icon appearance** based on a luminance threshold of the sampled colors. The feature is gated behind an opt-in `nativeUi.systemBarGradient` config key (default `false`).

Each bar receives a single opaque fill color matching the sampled region: the status bar uses the topmost sample, the navigation bar uses the bottommost sample. The overlay is a simple `drawRect` — no gradient or alpha interpolation.

A 300ms delay after `onPageFinished` ensures the compositor finishes rendering. If extraction fails, the feature falls back to the existing static black system bars.

## Revision: Gradient → Solid Color

When the gradient approach (`Brush.verticalGradient`) was initially proposed, the plan was to fade each bar from the sampled page color into transparent at the content boundary. In practice, this produced an unsatisfactory result:

- The fade created a visible seam where transparent bar pixels met the page content
- Pages with high-contrast headers produced muddy transitions at the bar edges
- The alpha interpolation added draw complexity for negligible visual benefit

The decision was revised to use a **solid opaque fill** for each bar. The bar color now matches the sampled pixel color exactly, eliminating the seam at the content boundary. The overlay is a single `drawRect` per bar — simpler to implement, faster to draw, and visually indistinguishable from a system bar that was always themed to that color.

The `SystemBarGradientOverlay` composable was renamed to `SystemBarSolidOverlay` and its `Brush` parameters replaced with a plain `Color`.

## Rationale

### Native pixel sampling over JavaScript

`PixelCopy.request(Window, Rect, Bitmap, Listener, Handler)` captures pixels from the window's composited framebuffer into a `Bitmap` for sampling at coordinates `(0, Y-top)` and `(X, Y-bottom)`. The WebView region within the window is located via `getLocationInWindow()`. Unlike the deprecated `capturePicture()`, PixelCopy captures the hardware-composited result — CSS gradients, composited layers, and images are all present in the captured bitmap. This approach requires no `evaluateJavascript`.

JavaScript-based approaches (`getComputedStyle(document.body)`, `<meta name="theme-color">`) are unreliable: body background color ignores nested elements, headers and footers, and inline styles. The `theme-color` meta tag is optional and represents the author's intent, not the actual rendered content.

### Compose solid-color overlay over platform API

The Android `setStatusBarColor` / `setNavigationBarColor` API accepts a single solid color per bar. It cannot set different colors for the status bar and navigation bar simultaneously. Compose `drawRect` overlays fill the exact space defined by each bar's height, producing a seamless match between the sampled page color and the bar.

The gradient approach (originally considered) was rejected during implementation: alpha fading produced visible seams at content boundaries and muddy transitions on high-contrast pages. A solid fill is visually indistinguishable from a platform-themed bar.

### Page-load-only sampling over scroll-based

The user requirement is "on page load only." Scroll-based sampling (`OnScrollChangedContainerScrollViewCallback`) would invoke `PixelCopy.request()` frequently — an expensive operation that causes measurable jank. Page-load-only sampling occurs once per navigation on the main looper's event queue, and is sufficient for the common use case (static page color schemes change on navigation, not during scroll).

### Luminance-based icon adaptation over fixed appearance

Icon colors (white or dark) are set globally for both bars via `WindowInsetsControllerCompat.isAppearanceLightStatusBars` / `isAppearanceLightNavigationBars`. Fixed light or dark icons would create low contrast on certain page colors. A luminance threshold (average luminance > 0.5 → dark icons; ≤ 0.5 → white icons) auto-adapts to the sampled colors, maintaining legibility across different page color schemes.

### Opt-in config over always-on

The per-page-load Bitmap allocation (up to ~10MB on a 1080×2400 display) adds GC pressure. The feature benefits interactive, multi-page websites — static sites or apps with known color schemes may not benefit. An opt-in key lets deployers enable the feature selectively.

## Alternatives Considered

### Status Quo: Fixed Black System Bars

Current behavior: both system bars render with `#000000` background and white icons (via `setAppearanceLightStatusBars = false`, `setAppearanceLightNavigationBars = false`). System bars receive a translucent scrim from the platform's `enableEdgeToEdge()`.

**Pros:** No runtime cost, no new config complexity, works on all API levels.
**Cons:** Visual disconnect between system bars and page content.
**Decision:** Retained as the default. The solid-color feature is opt-in.

### Option A: Single Color via `setStatusBarColor` / `setNavigationBarColor`

Set each bar's color to the sampled top/bottom color using the platform API directly. No Compose overlay — the platform fills each bar.

**Pros:** Simpler — no Compose composables needed. Leverages platform rendering.
**Cons:** The platform API cannot set different colors for the status bar and navigation bar simultaneously when the page's top and bottom colors differ. A single color choice would leave one bar mismatched.
**Decision:** Rejected. The Compose overlay supports independent colors per bar without additional API surfaces.

### Option B: JavaScript-Based Color Extraction

Use `evaluateJavascript("getComputedStyle(document.body).backgroundColor")` or read `<meta name="theme-color">` to determine page colors.

**Pros:** No Bitmap allocation — only a small JS return value.
**Cons:** Violates the spirit of ADR-0001's "no JS-native bridges" constraint. Inaccurate — `body` background does not represent visible header/footer colors. `theme-color` meta tag is optional. JS evaluation can fail or return CSS colors that don't match the actual rendered color on screen.
**Decision:** Rejected. Native pixel sampling is more accurate and security-compliant.

### Option C: Scroll-Based Color Sampling

Sample colors on every scroll event using `WebView.OnScrollChangedContainerScrollViewCallback` (API 36+) or a custom scroll listener.

**Pros:** Colors update as the user scrolls — top/bottom colors would reflect the current viewport in real time.
**Cons:** Prohibitively expensive — `PixelCopy.request()` per scroll event causes jank. API 36+ only (minSdk is 26). Undocumented APIs on older versions are blocked by platform restrictions.
**Decision:** Rejected. Page-load-only sampling is sufficient and has negligible overhead compared to scroll-based.

### Option D: Chromium `onCreateSystemUiOverlay()`

Delegate system bar color to the WebView internals via the Chromium-only `onCreateSystemUiOverlay()` extension.

**Pros:** Platform-aware color extraction, potentially optimized by the Chromium renderer.
**Cons:** API not available in `android.webkit.WebChromeClient`. Uses a single color for all bars.
**Decision:** Rejected. API not available on Android WebView.

### Option E: Gradient Overlay (Superseded)

Render each bar with a `Brush.verticalGradient` that fades from the sampled page color to transparent at the content boundary.

**Pros:** Smooth visual transition between the bar and the page content.
**Cons:** Visible seam where transparent pixels meet page content. Muddy transitions on high-contrast pages. Unnecessary draw complexity for negligible visual benefit.
**Decision:** Superseded. Solid fill is visually indistinguishable from a themed bar and eliminates edge artifacts. See the **Revision** section above.

## Security Analysis

| Concern | Impact | Mitigation |
|---------|--------|------------|
| PixelCopy Bitmap allocation | Low | PixelCopy is asynchronous. Once per page load only. Bitmap recycled immediately on callback. No persistent storage. |
| Pixel data from WebView | None | Reduced to two ARGB `Int` values. No pixel array persisted or transmitted. |
| Window contrast enforcement disabled | Low | `isAppearanceLightStatusBars` / `isAppearanceLightNavigationBars` are purely visual. Feature is opt-in. |
| Icon appearance manipulation | None | `isAppearanceLightStatusBars` / `isAppearanceLightNavigationBars` are visual settings. |
| No JS evaluation | — | Purely native. No `evaluateJavascript`, `addJavascriptInterface`, or JS bridge. |
| No new permissions | — | `PixelCopy.request()`, window APIs, Compose draws require no additional permissions. |
| Pre-API 29 degradation | Low | Platform scrim may interfere on older devices. Feature does not crash. |
| PixelCopy failure codes | None | Non-success codes (`ERROR_SOURCE_INVALID`, `ERROR_DESTINATION_INVALID`, `ERROR_TIMEOUT`, `ERROR_UNKNOWN`, `ERROR_SOURCE_NO_DATA`) fallback to static black (`0xFF000000`) preserving current behavior. |

## Consequences

### Positive

- System bars match the page content color exactly, eliminating the disconnect between OS chrome and WebView content.
- No JS bridge required — the security model (ADR-0001) is preserved.
- Modern, hardware-accelerated PixelCopy API replaces the deprecated `capturePicture()` — better composited-content accuracy.
- Callback fires asynchronously on the main looper — no manual thread management.
- Icon colors adapt automatically to sampled brightness, maintaining contrast.
- Opt-in — no impact on apps that don't enable the feature.
- Solid-color overlay is a single `drawRect` per bar — minimal draw overhead.

### Negative

- Per-page-load Bitmap allocation (~10MB on typical displays) adds GC pressure. PixelCopy allocates the bitmap before the capture.
- Pre-API 29 devices see degraded results (platform scrim interferes with solid color).
- One new config key under `nativeUi` — requires dual-template sync (ADR-0005).
- Feature is limited to portrait/single-display layouts — foldables with mid-window status bars are a future enhancement.

### Neutral

- Not a replacement for `<meta name="theme-color">` — this renders a solid bar color; the platform's theme-color handling via `enableEdgeToEdge()` is unaffected.
- Offline screen is unaffected — the overlay only renders when the WebView is visible and a color sample exists.
- The `windowInsetsPadding(systemBars)` chain (per AGENTS.md and ADR-0012) is not modified; the overlay composables fill the space the padding already defined.

## References

- ADR-0001: Secure Lightweight Android WebView Template Apps (security model, no JS-native bridges)
- ADR-0005: Stub Build Gradle for Generated Modules (dual-template sync requirement)
- ADR-0015: Jetpack Compose WebView Client Wiring Regression (F-33: clients attached explicitly)
- [Android `PixelCopy`](https://developer.android.com/reference/android/view/PixelCopy)
- [Android `View.getLocationInWindow()`](https://developer.android.com/reference/android/view/View#getLocationInWindow(int%5B%5D))
- [Android `WindowInsetsControllerCompat`](https://developer.android.com/reference/androidx/core/view/WindowInsetsControllerCompat)
- [Android `Window.isStatusBarContrastEnforced`](https://developer.android.com/reference/android/view/Window#isStatusBarContrastEnforced())