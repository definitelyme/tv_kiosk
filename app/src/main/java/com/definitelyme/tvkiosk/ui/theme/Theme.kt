package com.definitelyme.tvkiosk.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

val KioskBackground = Color(0xFF0D0D14)
val KioskAccent = Color(0xFF22D3EE)
val KioskOnSurface = Color(0xFFF5F7FA)
val KioskMuted = Color(0xFF9AA4B2)

/**
 * Dark-only by design. This is a kiosk on a television in a living room; there
 * is no light mode to honour and no system toggle to follow.
 */
@Composable
fun TvKioskTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = KioskAccent,
            onPrimary = KioskBackground,
            background = KioskBackground,
            onBackground = KioskOnSurface,
            surface = KioskBackground,
            onSurface = KioskOnSurface,
        ),
        content = content,
    )
}
