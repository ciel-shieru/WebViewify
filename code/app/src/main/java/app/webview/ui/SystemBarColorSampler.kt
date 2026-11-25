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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine

data class SampledBarColors(
    @ColorInt val topColor: Int,
    @ColorInt val bottomColor: Int
) {
    val topIsLight: Boolean = relativeLuminance(topColor) > 0.5f
    val bottomIsLight: Boolean = relativeLuminance(bottomColor) > 0.5f
}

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

    /**
     * Capture a single pixel from the WebView region via PixelCopy.
     *
     * @param activity the Activity that owns the WebView
     * @param rect a 1×1 Rect in window coordinates specifying the pixel to sample
     * @return [Result.success] with the ARGB pixel integer, or [Result.failure] if PixelCopy fails
     */
    @Suppress("DEPRECATION")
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
            try { PixelCopy.request(
                activity.window,
                rect,
                bitmap,
                listener,
                Handler(activity.mainLooper)
            ) } catch (e: Exception) {
                bitmap.recycle()
                cont.resume(Result.failure(e)) { }
            }
        }

    /**
     * Sample the top-center and bottom-center pixels of the WebView in parallel.
     *
     * Returns two simultaneous 1×1 PixelCopy requests: one for the topmost middle pixel
     * and one for the bottommost middle pixel. This replaces the full-viewport bitmap
     * approach, reducing allocation from ~10 MB to ~16 bytes total.
     *
     * @param activity the Activity that owns the WebView
     * @param webView the WebView whose visible pixels to sample
     * @return [Result.success] with [SampledBarColors], or [Result.failure] if sampling fails
     */
    suspend fun sample(activity: Activity, webView: WebView): Result<SampledBarColors> {
        val location = IntArray(2)
        webView.getLocationInWindow(location)
        val srcWidth = webView.width
        val srcHeight = webView.height

        if (srcWidth <= 0 || srcHeight <= 0) {
            Log.w(TAG, "WebView has zero dimensions")
            return Result.failure(IllegalArgumentException("WebView has zero dimensions"))
        }

        val cx = location[0] + srcWidth / 2
        val topY = location[1]
        val bottomY = location[1] + srcHeight - 1

        val topRect = Rect(cx, topY, cx + 1, topY + 1)
        val bottomRect = Rect(cx, bottomY, cx + 1, bottomY + 1)

        return try {
            coroutineScope {
                val topResult = async { capturePixel(activity, topRect) }
                val bottomResult = async { capturePixel(activity, bottomRect) }

                val topPixel = topResult.await()
                val bottomPixel = bottomResult.await()

                when {
                    topPixel.isSuccess && bottomPixel.isSuccess -> {
                        Result.success(SampledBarColors(
                            topColor = topPixel.getOrNull()!!,
                            bottomColor = bottomPixel.getOrNull()!!
                        ))
                    }
                    else -> {
                        val failedBy = buildString {
                            if (topPixel.isFailure) append("top-capture; ")
                            if (bottomPixel.isFailure) append("bottom-capture; ")
                        }
                        Log.w(TAG, "PixelCopy failed: $failedBy")
                        Result.failure(IllegalArgumentException("PixelCopy failed: $failedBy"))
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Sampling error", e)
            Result.failure(e)
        }
    }
}
