# ADR 0024: Scroll-Based System Bar Color Sampling — Revisiting Page-Color Update Triggers

Status: Proposed

Date: 2026-07-30

Predecessors: ADR-0022, ADR-0023

Amends: ADR-0022 (Option C: Scroll-Based Color Sampling rejection)

## Context

ADR-0022 introduced dynamic system bar colors via native pixel sampling on page load only, using `PixelCopy.request()` to capture the topmost and bottommost pixels of the visible WebView viewport. The sampling trigger fires from `HardenedWebViewClient.onPageFinished` and `onPageCommitVisible` (SPA/PWA navigations, per ADR-0023).

ADR-0023 optimized the sampling mechanism: a single 1×1 `PixelCopy` per sample instead of a full-viewport bitmap, reducing allocation from ~10 MB to ~16 bytes. It also integrated `suspendCancellableCoroutine` for structured concurrency.

The current system bar color only updates when the page navigates. As the user scrolls through content with different background regions, the system bar color remains stale — reflecting the color at the viewport's initial position, not the current topmost/bottommost page regions.

ADR-0022 **rejected** scroll-based sampling (Option C) as "prohibitively expensive" — invoking `PixelCopy.request()` per scroll event would cause measurable jank on full-viewport captures. ADR-0023's reduction to 1×1 sampling changes the cost calculation: a scroll-triggered sample now allocates ~16 bytes, not ~10 MB.

This ADR decides whether to enable scroll-based color sampling, how to throttle scroll-triggered samples, and how to integrate with the existing page-load sampling path.

### Scope

This ADR decides:

- **Whether to enable scroll-based sampling** — in addition to the existing page-load-only trigger.
- **Scroll detection mechanism** — `View.OnScrollChangeListener` (API 23+) vs. other approaches for minSdk = 26.
- **Debounce strategy** — 300ms coroutine `delay()` to limit sampling frequency.
- **Page-load guard** — whether scroll sampling is suppressed until the first `onPageFinished` fires.
- **Config gating** — separate opt-in key vs. sharing with `nativeUi.systemBarGradient`.

This ADR does not decide:

- The 1×1 pixel sampling mechanism — unchanged per ADR-0023.
- Overlay rendering logic — solid-color overlay per ADR-0022 revision is unchanged.
- Icon appearance adaptation — luminance-based auto-detection per ADR-0022 is unchanged.
- The 300ms compositor delay — still required after scroll settle; value unchanged.
- How the offline screen's theme is affected — it remains unaffected by this feature.

## What Changed Since ADR-0022

ADR-0022's Option C ("Scroll-Based Color Sampling") was rejected on cost grounds: full-viewport `PixelCopy` (~10 MB per sample) on every scroll event would cause jank and measurable GC pressure. ADR-0023's 1×1 sampling reduces the per-sample cost to ~16 bytes (two `Bitmap(1, 1, ARGB_8888)` allocations). This change makes scroll-based sampling viable at the same cost profile as any other discrete sample — no longer "prohibitively expensive."

All other aspects of ADR-0022 remain valid: the solid-color overlay approach, luminance-based icon adaptation, opt-in config gating, and security analysis are unchanged.

## Decision Drivers

- **Performance**: 1×1 sampling (16 bytes) makes scroll-triggered samples cost-effective. Debounce prevents unnecessary sampling during rapid scroll.
- **Visual continuity**: System bar colors should reflect the current viewport. Stale colors on scroll create a persistent visual disconnect.
- **Security**: No JS bridge involved. Same PixelCopy surface as page-load sampling. No new permissions required.
- **Backward compatibility**: No new config key needed. Existing `nativeUi.systemBarGradient` gates both page-load and scroll sampling.
- **Minimal disruption**: Page-load sampling remains the primary trigger. Scroll sampling is supplementary — if scroll sampling fails, page-load sampling still works.
- **Graceful behavior**: Blank initial pages (before content renders) should not produce misleading system bar colors.

## Decision

We will enable **scroll-based color sampling** in addition to the existing page-load trigger, gated under the shared `nativeUi.systemBarGradient` config key (no new opt-in). Sampling fires on scroll events via `View.OnScrollChangeListener`, debounced with a 300ms coroutine `delay()`. Sampling is suppressed until the first `onPageFinished` fires, preventing captures on blank or partially-rendered pages.

The scroll-based sampling mechanism is `View.OnScrollChangeListener` (available at API 23+, minSdk is 26). Each scroll event that triggers a sample reuses the existing `SystemBarColorSampler.sample()` suspend function — no duplicate sampling logic is required.

## Rationale

### Scroll sampling is now viable (cost changed)

ADR-0022's rejection of Option C was based on full-viewport `PixelCopy` (~10 MB bitmap per sample). ADR-0023's 1×1 sampling reduces the per-sample allocation to ~16 bytes. The computational cost is dominated by the PixelCopy IPC and compositor synchronization (sub-millisecond), not by memory allocation. At 16 bytes per sample, even aggressive scroll behavior (multiple samples per second) produces negligible GC pressure.

### `View.OnScrollChangeListener` over alternatives

`View.OnScrollChangeListener` (API 23+) fires on every scroll position change. It is available at minSdk 26, requires no WebView-specific extension APIs, and does not require overriding protected methods on `WebView`. The listener receives `(view, scrollX, scrollY, oldScrollX, oldScrollY)` — the full scroll delta, which allows skipping samples when only `scrollX` changes.

The alternative, `OnScrollChangedContainerScrollViewCallback` (API 36+), fires once per scroll gesture rather than on every scroll position change. It would eliminate redundant samples during rapid scrolling. However, our minSdk is 26, and this API is not available for the first 10 API levels we support. A single code path using `OnScrollChangeListener` is simpler to maintain than a version-gated dual-path.

### 300ms debounce over fixed throttle

A coroutine `delay(300L)` — identical to the existing page-load compositor delay — provides natural debounce: if the user scrolls continuously, the delay ensures sampling only occurs after the scroll settles. Each scroll event launches an independent `lifecycleScope.launch { delay(300L); ... }`. The last-writer-wins semantics of `sampledColorsState.value` mean that earlier (stale) samples are silently overwritten by later ones. The debounce interval prevents excessive sampling during rapid scroll, and the 1×1 cost means that even uncanceled samples produce negligible overhead.

A fixed throttle (e.g., "sample at most once per N milliseconds") would be more complex to implement correctly and provides no measurable benefit over the coroutine delay — the delay already serializes samples at the compositor boundary.

### Shared config flag over separate opt-in

Both page-load and scroll sampling use the same `SystemBarColorSampler.sample()` suspend function and render into the same `SystemBarSolidOverlay` composable. They are two triggers for the same architectural decision, not independent features. A separate key (`nativeUi.systemBarScrollGradient`) would add deployer confusion — an app could enable page-load sampling but disable scroll sampling, producing inconsistent behavior (color updates on navigation but not on scroll). Sharing the flag is simpler and reduces config surface area.

### Page-load guard over always-on sampling

The initial WebView viewport before the first page renders is blank (white or black background, depending on theming). Sampling on user-initiated scroll before the page has loaded would capture these blank-background colors, producing misleading system bar colors that persist until the next page load. A simple boolean guard (`isFirstPageLoaded`) set to `true` once in `onPageFinished` prevents this edge case. The guard is never reset — subsequent page navigations are handled by the existing page-load sampling path.

## Alternatives Considered

### Status Quo: Page-Load-Only Sampling

Retain the current behavior — system bar colors update only on page navigation (`onPageFinished`, `onPageCommitVisible`). No scroll-based sampling.

**Pros:** Proven implementation, no new scroll event handling, zero additional samples.
**Cons:** System bar color becomes stale as user scrolls to different page regions with different backgrounds.
**Reason rejected:** The user requirement is for real-time color updates on scroll. Page-load-only is insufficient.

### Option A: `OnScrollChangedContainerScrollViewCallback` (API 36+)

Use the newer, gesture-level scroll callback instead of `View.OnScrollChangeListener`. Fires once per scroll gesture rather than on every scroll position change.

**Pros:** Fewer redundant samples — one sample per gesture, not per pixel change.
**Cons:** minSdk is 26. This API does not exist for API levels 26–35. Would require a version-gated code path. The `OnScrollChangeListener` + debounce combination provides equivalent behavior at the cost of a few extra 16-byte samples.
**Reason rejected:** Adds unnecessary complexity for a negligible benefit. The debounce and 1×1 cost make the per-gesture optimization premature.

### Option B: Separate Config Key (`nativeUi.systemBarScrollGradient`)

Gate scroll sampling behind its own opt-in flag, independent from `nativeUi.systemBarGradient`.

**Pros:** Deployers can tune behavior — enable page-load sampling but disable scroll sampling on known-color-scheme pages.
**Cons:** Two config keys for what is essentially one feature. Deployers enabling page-load but disabling scroll sampling would observe inconsistent behavior (color updates on navigation but not on scroll). No meaningful use case for the split.
**Reason rejected:** Adds config complexity without corresponding benefit. Both triggers serve the same purpose.

### Option C: Always-On Scroll Sampling (No Page-Load Guard)

Enable scroll sampling immediately after the WebView is created, without waiting for the first `onPageFinished`.

**Pros:** Colors update as soon as the user scrolls, even during initial page load.
**Cons:** Blank or partially-rendered pages produce incorrect system bar colors. Captured colors may reflect the default background or loading indicator, not actual page content. The stale color persists until the next page navigation overwrites it.
**Reason rejected:** The page-load guard is a low-cost safeguard (one boolean field) that prevents a visible visual defect.

### Option D: Scroll Sampling with URL Deduplication

Track the current URL and skip scroll sampling if the URL has not changed since the last sample.

**Pros:** Prevents redundant samples on pages with static backgrounds.
**Cons:** The URL does not change during scroll — deduplication would never fire. For in-page scroll, the viewport content changes even if the URL stays the same. This approach conflates two different concepts: URL stability (page navigations) and viewport content (scroll position).
**Reason rejected:** The deduplication concept is invalid for the scroll use case. The debounce and 1×1 cost make this optimization unnecessary.

## Security Analysis

| Concern | Impact | Mitigation |
|---------|--------|------------|
| PixelCopy allocation on scroll | Low | 16 bytes per sample (two 1×1 bitmaps), recycled immediately. Same allocation profile as ADR-0023. |
| Scroll-event spam | Low | 300ms debounce limits effective sampling rate. Un-canceled coroutines are bounded by `lifecycleScope`. |
| Blank-page sampling | Low | `isFirstPageLoaded` guard suppresses sampling until first `onPageFinished`. |
| Coroutine scope leak | Low | Bound to `lifecycleScope`; auto-cancels on `onDestroy`. |
| Concurrent PixelCopy with page-load | Negligible | Page-load and scroll paths share the same `sample()` function. Last-writer-wins on `sampledColorsState.value`. Non-overlapping sampling rects are independent. |
| No new permissions | — | `View.OnScrollChangeListener` and PixelCopy require no additional permissions. |
| No JS evaluation | — | Purely native. Consistent with ADR-0001 security model. |

## Consequences

### Positive

- System bar colors reflect the current viewport in real time as the user scrolls — eliminating visual disconnect on pages with varying background colors.
- 1×1 allocation cost (~16 bytes/sample) is negligible — no measurable GC pressure or compositor overhead.
- 300ms debounce naturally limits sampling during rapid scroll — no throttle infrastructure needed.
- Shared config flag — no new deployer configuration surface area.
- Page-load sampling remains the primary trigger — scroll sampling is supplementary, not a replacement. Failure in scroll sampling is transparently degraded.

### Negative

- Slightly more frequent PixelCopy IPC calls during active scroll sessions (bounded by debounce). On extreme cases (continuous rapid scroll), multiple 16-byte allocations per second may accumulate before GC collects them. This is not expected to be measurable on modern devices.
- One additional nullable callback field (`onScrollForSampling`) and one boolean flag (`isFirstPageLoaded`) in `HardenedWebViewClient`.

### Neutral

- Existing page-load sampling behavior is unchanged — scroll sampling is additive.
- Apps that do not enable `nativeUi.systemBarGradient` are completely unaffected.
- The `sampledColorsState.value` (Compose `MutableState`) update path is the same for both triggers — no rendering-layer changes.
- The `SystemBarSolidOverlay` composable receives the same `SampledBarColors` data shape — no UI-layer changes.

## References

- ADR-0022: Dynamic System Bar Color — Page-Color Blending for Status and Navigation Bars
- ADR-0023: PixelCopy Optimizations — 1×1 Sampling, SPA Navigation, and Coroutine Integration
- ADR-0001: Secure Lightweight Android WebView Template Apps (no JS-native bridges)
- [Android `View.OnScrollChangeListener`](https://developer.android.com/reference/android/view/View.OnScrollChangeListener)
- [Android `PixelCopy`](https://developer.android.com/reference/android/view/PixelCopy)
