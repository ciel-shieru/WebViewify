package app.webview.ui

import androidx.annotation.ColorInt
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

@Composable
fun SystemBarSolidOverlay(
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

            if (statusPx > 0) {
                drawRect(color = statusColor, size = Size(size.width, statusPx))
            }

            if (navPx > 0) {
                drawRect(
                    color = navColor,
                    topLeft = Offset(0f, size.height - navPx),
                    size = Size(size.width, navPx)
                )
            }
        }
    )
}
