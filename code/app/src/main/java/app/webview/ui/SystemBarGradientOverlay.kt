package app.webview.ui

import androidx.annotation.ColorInt
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

@Composable
fun SystemBarGradientOverlay(
    @ColorInt topColor: Int,
    @ColorInt bottomColor: Int,
    statusBarHeight: Dp,
    navigationBarHeight: Dp,
    modifier: Modifier = Modifier
) {
    val statusColor = Color(topColor)
    val navColor = Color(bottomColor)

    Box(
        modifier = modifier.drawWithContent {
            drawContent()

            val statusPx = statusBarHeight.toPx()
            val navPx = navigationBarHeight.toPx()

            // Status bar gradient: opaque at top edge, transparent at content boundary.
            if (statusPx > 0) {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            statusColor.copy(alpha = 0.8f),
                            statusColor.copy(alpha = 0f)
                        ),
                        startY = 0f,
                        endY = statusPx
                    ),
                    size = Size(size.width, statusPx)
                )
            }

            // Navigation bar gradient: opaque at bottom edge, transparent at content boundary.
            if (navPx > 0) {
                val navY = size.height - navPx
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            navColor.copy(alpha = 0f),
                            navColor.copy(alpha = 0.8f)
                        ),
                        startY = navY,
                        endY = size.height
                    ),
                    topLeft = Offset(0f, navY),
                    size = Size(size.width, navPx)
                )
            }
        }
    )
}
