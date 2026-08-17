package com.definitelyme.tvkiosk.ui

/**
 * What the overlay layer shows. The WebView underneath is always present and
 * always loading — these states describe only what is drawn on top of it.
 */
sealed interface KioskUiState {

    /** Splash is up. [progress] is 0..100 straight from the WebView. */
    data class Loading(val progress: Int) : KioskUiState

    /** The page is usable. No overlay. */
    data object Ready : KioskUiState

    data class Failed(val kind: FailureKind) : KioskUiState
}

enum class FailureKind {
    /** Network or main-frame load error. Retry is worth offering. */
    RETRYABLE,

    /** The renderer died more times than [com.definitelyme.tvkiosk.AppConfig.MAX_RECOVERIES]. */
    FATAL,
}
