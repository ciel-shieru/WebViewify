package app.webview.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Picture
import android.util.Log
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
    private val FALLBACK_BLACK = 0xFF000000.toInt()

    private const val SAMPLE_ROWS = 4
    private const val SAMPLE_COLS = 4

    @Suppress("DEPRECATION")
    fun sample(
        webView: WebView,
        callback: (Result<SampledBarColors>) -> Unit
    ) {
        Thread {
            val result: Result<SampledBarColors> = try {
                val picture = webView.capturePicture()
                if (picture == null || picture.width <= 0 || picture.height <= 0) {
                    Log.w(TAG, "capturePicture returned null or empty")
                    Result.failure(IllegalArgumentException("Empty picture"))
                } else {
                    val width = picture.width
                    val height = picture.height
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    try {
                        picture.draw(android.graphics.Canvas(bitmap))
                        val topColor = sampleRegion(bitmap, width, height, isTop = true)
                        val bottomColor = sampleRegion(bitmap, width, height, isTop = false)
                        Result.success(SampledBarColors(topColor, bottomColor))
                    } finally {
                        bitmap.recycle()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Color sampling failed", e)
                Result.failure(e)
            }

            // Post callback to main thread since it modifies Compose state.
            webView.post { callback(result) }
        }.start()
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
        val colEnd = minOf(SAMPLE_COLS.coerceAtMost(width), width)

        for (y in rowStart until (rowStart + SAMPLE_ROWS).coerceAtMost(height)) {
            for (x in 0 until colEnd) {
                val pixel = bitmap.getPixel(x, y)
                val simplified = simplifyColor(pixel)
                counts[simplified] = (counts[simplified] ?: 0) + 1
            }
        }

        var maxCount = 0
        var bestColor: Int = FALLBACK_BLACK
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
