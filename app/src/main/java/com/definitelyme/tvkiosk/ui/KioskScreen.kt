package com.definitelyme.tvkiosk.ui

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.viewinterop.AndroidView
import com.definitelyme.tvkiosk.cursor.CursorPoint
import com.definitelyme.tvkiosk.input.Mode
import com.definitelyme.tvkiosk.ui.components.CursorOverlay
import com.definitelyme.tvkiosk.ui.components.HintOverlay
import com.definitelyme.tvkiosk.ui.components.StatusOverlay
import com.definitelyme.tvkiosk.ui.theme.KioskBackground

/**
 * The whole UI: a WebView, a fullscreen-video slot, a pointer, and a status
 * overlay, stacked in that order.
 *
 * The two containers arrive as already-constructed FrameLayouts rather than
 * being built in a factory lambda. [com.definitelyme.tvkiosk.web.WebViewHost]
 * has to be able to tear down and rebuild its WebView after a renderer death,
 * so it needs a parent whose lifetime it controls and which outlives any single
 * WebView instance.
 */
@Composable
fun KioskScreen(
    uiState: KioskUiState,
    mode: Mode,
    cursor: CursorPoint,
    hintVisible: Boolean,
    webContainer: FrameLayout,
    fullscreenContainer: FrameLayout,
    onViewportChanged: (width: Int, height: Int) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(KioskBackground)
            .onSizeChanged { onViewportChanged(it.width, it.height) },
    ) {
        AndroidView(
            factory = { webContainer.detachFromParent() },
            modifier = Modifier.fillMaxSize(),
        )
        AndroidView(
            factory = { fullscreenContainer.detachFromParent() },
            modifier = Modifier.fillMaxSize(),
        )

        if (mode == Mode.CURSOR) {
            CursorOverlay(point = cursor)
        }

        HintOverlay(visible = hintVisible, mode = mode)

        StatusOverlay(state = uiState, onRetry = onRetry)
    }
}

/**
 * AndroidView refuses a view that already has a parent. These containers
 * outlive the composition, so a recomposition that re-runs the factory would
 * otherwise crash on re-attach.
 */
private fun <T : android.view.View> T.detachFromParent(): T = apply {
    (parent as? ViewGroup)?.removeView(this)
}
