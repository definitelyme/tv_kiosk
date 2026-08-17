package com.definitelyme.tvkiosk.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import com.definitelyme.tvkiosk.R
import com.definitelyme.tvkiosk.ui.FailureKind
import com.definitelyme.tvkiosk.ui.KioskUiState
import com.definitelyme.tvkiosk.ui.theme.KioskAccent
import com.definitelyme.tvkiosk.ui.theme.KioskBackground
import com.definitelyme.tvkiosk.ui.theme.KioskMuted
import com.definitelyme.tvkiosk.ui.theme.KioskOnSurface

/**
 * Splash and error states, drawn over the WebView.
 *
 * Text is sized for a 10-foot viewing distance rather than a phone in the hand;
 * the platform default would be unreadable across a room.
 */
@Composable
fun StatusOverlay(
    state: KioskUiState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        is KioskUiState.Ready -> Unit
        // The splash is opaque because there is nothing behind it yet.
        is KioskUiState.Loading -> LoadingOverlay(modifier)
        // A navigation scrim is translucent: the page the viewer came from stays
        // visible underneath, so the wait reads as "still here, working" rather
        // than "gone". Plus the way out, since it owns the remote while up.
        is KioskUiState.Navigating -> LoadingOverlay(
            modifier = modifier,
            cancellable = true,
            scrimAlpha = 0.78f,
            spinnerSize = 44.dp,
            // No "Loading…" here. The spinner already says that, and the only line
            // worth reading is the one telling you how to get out.
            showLabel = false,
        )
        is KioskUiState.Failed -> ErrorOverlay(state.kind, onRetry, modifier)
    }
}

@Composable
private fun LoadingOverlay(
    modifier: Modifier = Modifier,
    cancellable: Boolean = false,
    scrimAlpha: Float = 1f,
    spinnerSize: Dp = 64.dp,
    showLabel: Boolean = true,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(KioskBackground.copy(alpha = scrimAlpha)),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spinner(size = spinnerSize)
        if (showLabel) {
            Text(
                text = stringResource(R.string.loading),
                color = KioskMuted,
                fontSize = 22.sp,
                modifier = Modifier.padding(top = 24.dp),
            )
        }
        if (cancellable) {
            Text(
                text = stringResource(R.string.nav_cancel_hint),
                color = KioskMuted,
                fontSize = 16.sp,
                modifier = Modifier.padding(top = if (showLabel) 12.dp else 24.dp),
            )
        }
    }
}

@Composable
private fun ErrorOverlay(
    kind: FailureKind,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }

    // An error screen a remote cannot reach is a dead end that forces the
    // viewer to force-quit from the launcher.
    LaunchedEffect(kind) { focusRequester.requestFocus() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(KioskBackground)
            .focusGroup()
            .padding(48.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(
                when (kind) {
                    FailureKind.RETRYABLE -> R.string.error_retryable
                    FailureKind.FATAL -> R.string.error_fatal
                },
            ),
            color = KioskOnSurface,
            fontSize = 26.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = onRetry,
            modifier = Modifier
                .padding(top = 32.dp)
                .focusRequester(focusRequester),
        ) {
            Text(text = stringResource(R.string.retry), fontSize = 20.sp)
        }
    }
}

/**
 * Hand-drawn rather than a stock progress indicator: tv-material ships no
 * progress component, and pulling in compose.material3 for one spinner would
 * mean two design systems in the same tree.
 */
@Composable
private fun Spinner(modifier: Modifier = Modifier, size: Dp = 64.dp) {
    val transition = rememberInfiniteTransition(label = "splash-spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "splash-spinner-angle",
    )

    Canvas(modifier = modifier.size(size)) {
        drawArc(
            color = KioskAccent,
            startAngle = angle,
            sweepAngle = 90f,
            useCenter = false,
            // Scaled with the arc so the smaller navigation spinner keeps the same
            // weight rather than looking like a thick ring.
            style = Stroke(width = size.toPx() * 0.078f, cap = StrokeCap.Round),
        )
    }
}
