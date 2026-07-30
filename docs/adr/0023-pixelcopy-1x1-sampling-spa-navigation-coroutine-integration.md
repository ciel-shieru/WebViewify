# ADR-0023: PixelCopy Optimizations — 1×1 Sampling, SPA Navigation, and Coroutine Integration

Status: Proposed

Date: 2026-07-30

Predecessor: ADR-0022

## Context

ADR-0022 introduced dynamic system bar colors via native pixel sampling. The current implementation (`SystemBarColorSampler.kt`) allocates a full-viewport `Bitmap` (up to ~10MB on a 1080×2400 display), performs one `PixelCopy.request()` call to capture the entire WebView region, then reads a 4×4 color region in two corners to determine the dominant top and bottom colors via color-simplification and majority voting.

Three improvements are proposed:

1. **Bitmap allocation reduction** — Replace the full-viewport bitmap with two simultaneous 1×1 `PixelCopy` requests, one for the topmost middle pixel and one for the bottommost middle pixel. This reduces Bitmap allocation from ~10MB to ~16 bytes total (two 1×1 ARGB_8888 bitmaps), eliminates the color-simplification logic, and removes the `sampleRegion` majority-vote path.

2. **SPA/PWA navigation detection** — `HardenedWebViewClient.onPageFinished` fires only for full document loads. PWAs and SPAs that navigate via `history.pushState` / `history.replaceState` / fragment changes (`#section`) do not trigger `onPageFinished`. The color sampler is invoked only from `onPageFinished`, so SPA navigations leave the system bar color stale. Overriding `onHistoryChanged` extends sampling to these in-page navigations.

3. **Coroutine integration** — The current `PixelCopy.request()` callback pattern nests an asynchronous callback inside a `Handler.postDelayed` block. Converting the PixelCopy call to a `suspend` function via `suspendCancellableCoroutine` eliminates callback nesting, integrates with `lifecycleScope.launch`, and enables cancellation if the Activity is destroyed before the callback fires.

These changes are backward compatible. Apps that opt out of `nativeUi.systemBarGradient` are unaffected.

### Scope

This ADR decides:

- **PixelCopy region size** — 1×1 pixel regions vs. multi-pixel regions vs. full-viewport bitmap.
- **SPA navigation trigger** — Which `WebViewClient` callback to override to detect history changes.
- **Callback deduplication** — Whether to throttle or deduplicate samples on frequent history changes.
- **Coroutine API design** — How to expose the suspend function.

This ADR does not decide:

- Gradient rendering logic — solid-color overlay per ADR-0022 revision is unchanged.
- The 300ms compositor delay — still required after SPA navigation.
- Icon appearance logic — luminance-based auto-detection per ADR-0022 is unchanged.

## Decision

### 1. Two simultaneous 1×1 `PixelCopy` requests

Replace the single full-viewport `PixelCopy.request()` with two independent 1×1 requests:

- **Top sample** at `(cx, location[1])`
- **Bottom sample** at `(cx, location[1] + webView.height - 1)`

Where `cx = location[0] + webView.width / 2` (horizontal center of the WebView region in window coordinates).

Each creates a `Bitmap(1, 1, ARGB_8888)`. After both callbacks resolve, the single pixel from each bitmap is read via `bitmap.getPixel(0, 0)`. The color-simplification logic (`simplifyColor`) and majority-vote (`sampleRegion`) are removed.

If either PixelCopy request fails, the entire sample fails and falls back to `0xFF000000`.

### 2. `onHistoryChanged` for SPA/PWA navigation detection

Override `WebViewClient.onHistoryChanged(WebView, Array<HistoryItem>)` in `HardenedWebViewClient` to trigger color sampling on history changes. Every history change triggers a sample — no URL deduplication. The 300ms delay provides natural throttling, and last-writer-wins semantics of `sampledColorsState.value` mean stale samples are overwritten.

### 3. `suspend fun sample` via `suspendCancellableCoroutine`

```kotlin
suspend fun capturePixel(activity: Activity, rect: Rect): Result<Int> =
    suspendCancellableCoroutine { cont ->
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val listener = OnPixelCopyFinishedListener { result ->
            val outcome = if (result == PixelCopy.SUCCESS) {
                Result.success(bitmap.getPixel(0, 0))
            } else {
                Result.failure(IllegalArgumentException("PixelCopy failed: $result"))
            }
            cont.resume(outcome) { }
            bitmap.recycle()
        }
        PixelCopy.request(activity.window, rect, bitmap, listener, Handler(activity.mainLooper))
        cont.invokeOnCancellation { bitmap.recycle() }
    }
```

The `sample` function uses `coroutineScope { async { top } async { bottom } }` for parallel sampling. The 300ms delay moves to the caller via `delay(PAGE_READY_DELAY_MS)`.

**MainActivity wiring:**

```kotlin
if (isSystemBarGradientEnabled) {
    webViewClient?.onPageLoadCompleteForSampling = { webView ->
        lifecycleScope.launch {
            delay(300L)
            SystemBarColorSampler.sample(this@MainActivity, webView)
                .onSuccess { colors ->
                    sampledColorsState.value = colors
                    applySystemBarAppearance(colors)
                }
        }
    }
}
```

## Implementation Plan

### 1. `SystemBarColorSampler.kt` — Refactor to suspend API

- Add `suspend fun capturePixel(activity: Activity, rect: Rect): Result<Int>` as top-level
- Replace `sample` with `suspend fun sample(activity, webView): Result<SampledBarColors>` using `coroutineScope { async... async... }`
- Remove `sampleRegion`, `simplifyColor`, `SAMPLE_ROWS`, `SAMPLE_COLS`, `PAGE_READY_DELAY_MS` (caller-side now)
- Remove `Handler` dependency
- Add coroutine imports; remove `Handler` import

### 2. `HardenedWebViewClient.kt` — Override `onHistoryChanged`

- Override `onHistoryChanged(view: WebView, items: Array<HistoryItem>)`
- Invoke `onPageLoadCompleteForSampling?.invoke(view)` with no URL deduplication

### 3. `MainActivity.kt` — Update sampler call site

- Replace callback-nested `SystemBarColorSampler.sample` with `lifecycleScope.launch { delay(300L); ... }`

## Alternatives Considered

| Option | Reason Rejected |
|--------|-----------------|
| Horizontal strip (N×1) instead of 1×1 | Center pixel is sufficient; 4×4 simplification was only needed for random pixels from a full view |
| URL deduplication on history changes | 300ms delay + negligible cost makes it unnecessary |
| `onProgressChanged(100)` as trigger | Doesn't fire for history-only navigations; redundant for full loads |
| `SharedFlow` for sampler output | Discrete operation, not a data stream; `mutableStateOf` is sufficient |

## Security Analysis

| Concern | Impact | Mitigation |
|---------|--------|------------|
| Concurrent PixelCopy requests | Low | Non-overlapping rects; PixelCopy is thread-safe |
| Coroutine scope leak | Low | Bound to `lifecycleScope`; auto-cancels on `onDestroy` |
| Bitmap leak on cancellation | Low | `invokeOnCancellation { bitmap.recycle() }` |
| History change spam | Low | 300ms delay + 16 bytes/sample |

## Consequences

### Positive

- **~10MB → 16 bytes** bitmap allocation — drastic GC reduction
- **SPA navigation support** — colors update on `pushState`, `replaceState`, `popState`, hash changes
- **Coroutine integration** — structured concurrency, auto-cancellation, cleaner code
- **Simpler logic** — no simplification or majority vote needed
- **Parallel sampling** — top and bottom concurrent

### Negative

- Single-pixel noise risk (mitigated by horizontal center placement)
- More samples on SPA-heavy pages (mitigated by delay + negligible cost)

### Neutral

- Backward compatible — `SampledBarColors` unchanged, no config changes needed

## References

- ADR-0022: Dynamic System Bar Color — Page-Color Blending for Status and Navigation Bars
- ADR-0001: Secure Lightweight Android WebView Template Apps (no JS-native bridges)
- [Android `PixelCopy`](https://developer.android.com/reference/android/view/PixelCopy)
- [Android `WebViewClient.onHistoryChanged`](https://developer.android.com/reference/android/webkit/WebViewClient#onHistoryChanged(android.webkit.WebView,android.webkit.HistoryItem[]))
- [Kotlin `suspendCancellableCoroutine`](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/-suspend-cancellable-coroutine/)
