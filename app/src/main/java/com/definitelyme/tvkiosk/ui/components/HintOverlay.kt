package com.definitelyme.tvkiosk.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.definitelyme.tvkiosk.R
import com.definitelyme.tvkiosk.input.Mode
import com.definitelyme.tvkiosk.ui.theme.KioskAccent
import com.definitelyme.tvkiosk.ui.theme.KioskOnSurface

/**
 * The one thing the viewer cannot discover on their own.
 *
 * Holding OK to change input mode has no affordance anywhere on a remote or on
 * the page, so without this prompt the second mode may as well not exist.
 */
@Composable
fun HintOverlay(
    visible: Boolean,
    mode: Mode,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(bottom = 40.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Text(
                text = stringResource(
                    when (mode) {
                        Mode.CURSOR -> R.string.hint_cursor_mode
                        Mode.FOCUS -> R.string.hint_focus_mode
                    },
                ),
                color = KioskOnSurface,
                fontSize = 17.sp,
                modifier = Modifier
                    .background(
                        color = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.82f),
                        shape = RoundedCornerShape(percent = 50),
                    )
                    .border(
                        width = 1.dp,
                        color = KioskAccent.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(percent = 50),
                    )
                    .padding(horizontal = 26.dp, vertical = 13.dp),
            )
        }
    }
}
