package com.definitelyme.tvkiosk.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.definitelyme.tvkiosk.cursor.CursorPoint
import com.definitelyme.tvkiosk.ui.theme.KioskAccent

/**
 * The CURSOR-mode pointer.
 *
 * A Canvas rather than anything focusable or clickable: this sits on top of the
 * WebView, and if it could take focus it would silently steal it from the page
 * and break FOCUS mode entirely. Canvas draws and nothing else.
 */
@Composable
fun CursorOverlay(
    point: CursorPoint,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val centre = Offset(point.x, point.y)
        val radius = 14.dp.toPx()

        // Soft halo so the pointer stays findable over bright poster art.
        drawCircle(
            color = Color.Black.copy(alpha = 0.45f),
            radius = radius + 3.dp.toPx(),
            center = centre,
        )
        drawCircle(
            color = KioskAccent.copy(alpha = 0.35f),
            radius = radius,
            center = centre,
        )
        drawCircle(
            color = Color.White,
            radius = radius,
            center = centre,
            style = Stroke(width = 3.dp.toPx()),
        )
        drawCircle(
            color = Color.White,
            radius = 2.dp.toPx(),
            center = centre,
        )
    }
}
