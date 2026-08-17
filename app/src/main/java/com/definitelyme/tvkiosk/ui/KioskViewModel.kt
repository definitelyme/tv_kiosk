package com.definitelyme.tvkiosk.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.definitelyme.tvkiosk.AppConfig
import com.definitelyme.tvkiosk.cursor.CursorPoint
import com.definitelyme.tvkiosk.input.Mode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Holds every piece of state the Compose tree reads.
 *
 * It deliberately owns no Android objects — the WebView and the cursor maths
 * live in the Activity, which pushes their results in here. That keeps this
 * class survivable across configuration change and testable on the JVM.
 *
 * Every parameter has a default so the class also has a no-arg constructor for
 * the default ViewModel factory; the parameters exist for tests.
 */
class KioskViewModel(
    private val loadTimeoutMs: Long = AppConfig.LOAD_TIMEOUT_MS,
    private val splashDismissProgress: Int = AppConfig.SPLASH_DISMISS_PROGRESS,
    private val hintVisibleMs: Long = AppConfig.HINT_VISIBLE_MS,
) : ViewModel() {

    private val _uiState = MutableStateFlow<KioskUiState>(KioskUiState.Loading(0))
    val uiState: StateFlow<KioskUiState> = _uiState.asStateFlow()

    private val _mode = MutableStateFlow(AppConfig.START_MODE)
    val mode: StateFlow<Mode> = _mode.asStateFlow()

    /** The one-off "hold OK to switch modes" prompt. */
    private val _hint = MutableStateFlow(false)
    val hint: StateFlow<Boolean> = _hint.asStateFlow()

    private val _cursor = MutableStateFlow(CursorPoint(0f, 0f))
    val cursor: StateFlow<CursorPoint> = _cursor.asStateFlow()

    private val _fullscreen = MutableStateFlow(false)
    val fullscreen: StateFlow<Boolean> = _fullscreen.asStateFlow()

    private var timeoutJob: Job? = null
    private var hintJob: Job? = null
    private var hintAlreadyShown = false

    /** Call whenever a load is kicked off, including retries. Arms the timeout. */
    fun onLoadStarted() {
        _uiState.value = KioskUiState.Loading(0)
        timeoutJob?.cancel()
        timeoutJob = viewModelScope.launch {
            delay(loadTimeoutMs)
            _uiState.value = KioskUiState.Failed(FailureKind.RETRYABLE)
        }
    }

    /**
     * Progress, not onPageFinished: the target is a Next.js app that fires
     * "finished" long after the page is usable.
     */
    fun onProgress(percent: Int) {
        when {
            // A failed load keeps emitting progress as the error page settles.
            // Letting that clear the error would flash the site back into view.
            _uiState.value is KioskUiState.Failed -> Unit

            percent >= splashDismissProgress -> {
                timeoutJob?.cancel()
                _uiState.value = KioskUiState.Ready
                showHintOnce()
            }

            // Only advance the splash. An in-page SPA navigation drops progress
            // back to 0, and re-showing the splash for that would be a flicker.
            _uiState.value is KioskUiState.Loading ->
                _uiState.value = KioskUiState.Loading(percent)
        }
    }

    fun onMainFrameError() {
        timeoutJob?.cancel()
        _uiState.value = KioskUiState.Failed(FailureKind.RETRYABLE)
    }

    fun onFatal() {
        timeoutJob?.cancel()
        _uiState.value = KioskUiState.Failed(FailureKind.FATAL)
    }

    fun onModeChanged(mode: Mode) {
        _mode.value = mode
        // Switching modes proves the hint was read. Keeping it up after that is
        // just clutter over the page.
        dismissHint()
    }

    /**
     * The pointer is only discoverable if something says so. Shown once per
     * process, not per load, so a retry does not put it back on screen.
     */
    private fun showHintOnce() {
        if (hintAlreadyShown) return
        hintAlreadyShown = true
        _hint.value = true
        hintJob = viewModelScope.launch {
            delay(hintVisibleMs)
            _hint.value = false
        }
    }

    private fun dismissHint() {
        hintJob?.cancel()
        _hint.value = false
    }

    fun onCursorMoved(point: CursorPoint) {
        _cursor.value = point
    }

    fun onFullscreenChanged(fullscreen: Boolean) {
        _fullscreen.value = fullscreen
    }
}
