package app.webview.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.util.Log
import android.view.PixelCopy
import android.view.PixelCopy.OnPixelCopyFinishedListener
import android.webkit.WebView
import androidx.annotation.ColorInt

data class SampledBarColors(
    @ColorInt val topColor: Int,
    @ColorInt val bottomColor: Int
) {
    val topIsLight: Boolean = relativeLuminance(topColor) > 0.5f
    val bottomIsLight: Boolean = relativeLuminance(bottomColor) > 0.5f
}

/**
 * Relative luminance per WCAG 2.0 (sRGB). Uses the linearized (non-gamma-corrected)
 * component values to produce a perceptual brightness in the range [0, 1].
 */
private fun relativeLuminance(@ColorInt color: Int): Float {
    val red = Color.red(color) / 255f
    val green = Color.green(color) / 255f
    val blue = Color.blue(color) / 255f

    val toLinear = { c: Float ->
        if (c <= 0.04045f) c / 12.92f
        else Math.pow((c + 0.055) / 1.055, 2.4).toFloat()
    }

    return (0.2126f * toLinear(red) + 0.7152f * toLinear(green) + 0.0722f * toLinear(blue))
}

object SystemBarColorSampler {

    private const val TAG = "SystemBarColorSampler"

    private const val SAMPLE_ROWS = 4
    private const val SAMPLE_COLS = 4

    /**
     * Samples top/bottom pixel colors from the WebView using PixelCopy.
     *
     * WebView renders via a hardware compositor, so the deprecated
     * `capturePicture()` approach misses composited content. PixelCopy
     * captures the window's composited framebuffer, including WebView
     * content, making it the accurate modern replacement.
     *
     * The Activity parameter is required because PixelCopy operates at the
     * window surface level. The WebView parameter identifies the region within
     * the window to sample.
     *
     * @param activity the Activity that owns the WebView
     * @param webView the WebView whose visible pixels to sample
     * @param callback fires on the caller's thread (no Handler passed) with the sampled colors
     */
    fun sample(
        activity: Activity,
        webView: WebView,
        callback: (Result<SampledBarColors>) -> Unit
    ) {
        // Post to main looper to ensure WebView layout has completed.
        // onPageFinished fires from a WebView-internal thread which may call
        // getLocationInWindow() before the main thread finalizes layout,
        // producing zero or stale coordinates.
        val handler = Handler(activity.mainLooper)

        handler.post {
            val location = IntArray(2)
            webView.getLocationInWindow(location)
            val srcWidth = webView.width
            val srcHeight = webView.height

            if (srcWidth <= 0 || srcHeight <= 0) {
                Log.w(TAG, "WebView has zero dimensions")
                callback(Result.failure(IllegalArgumentException("WebView has zero dimensions")))
                return@post
            }

            val srcRect = Rect(
                location[0],
                location[1],
                location[0] + srcWidth,
                location[1] + srcHeight
            )

            val bitmap = Bitmap.createBitmap(
                srcWidth,
                srcHeight,
                Bitmap.Config.ARGB_8888
            )

            val listener = OnPixelCopyFinishedListener { result ->
                try {
                    if (result != PixelCopy.SUCCESS) {
                        Log.w(TAG, "PixelCopy failed: $result")
                        callback(Result.failure(IllegalArgumentException("PixelCopy failed: $result")))
                    } else {
                        val topColor = sampleRegion(bitmap, srcWidth, srcHeight, isTop = true)
                        val bottomColor = sampleRegion(bitmap, srcWidth, srcHeight, isTop = false)
                        callback(Result.success(SampledBarColors(topColor, bottomColor)))
                    }
                } finally {
                    bitmap.recycle()
                }
            }

            PixelCopy.request(activity.window, srcRect, bitmap, listener, handler)
        }
    }

    @ColorInt
    private fun sampleRegion(
        bitmap: Bitmap,
        width: Int,
        height: Int,
        isTop: Boolean
    ): Int {
        val counts: MutableMap<Int, Int> = HashMap()

        val rowStart = if (isTop) 0 else height - SAMPLE_ROWS
        val colEnd = minOf(SAMPLE_COLS, width)

        for (y in rowStart until (rowStart + SAMPLE_ROWS).coerceAtMost(height)) {
            for (x in 0 until colEnd) {
                val pixel = bitmap.getPixel(x, y)
                val simplified = simplifyColor(pixel)
                counts[simplified] = (counts[simplified] ?: 0) + 1
            }
        }

        var maxCount = 0
        var bestColor: Int = 0xFF000000.toInt()
        for ((color, count) in counts) {
            if (count > maxCount) {
                maxCount = count
                bestColor = color
            }
        }
        return bestColor
    }

    @ColorInt
    private fun simplifyColor(@ColorInt color: Int): Int {
        val alpha = Color.alpha(color)
        val red = (Color.red(color) / 16) * 16
        val green = (Color.green(color) / 16) * 16
        val blue = (Color.blue(color) / 16) * 16
        return Color.argb(alpha, red, green, blue)
    }
}
