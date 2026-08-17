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
    private val loadStallTimeoutMs: Long = AppConfig.LOAD_STALL_TIMEOUT_MS,
    private val splashDismissProgress: Int = AppConfig.SPLASH_DISMISS_PROGRESS,
    private val hintVisibleMs: Long = AppConfig.HINT_VISIBLE_MS,
    private val navLoaderShowDelayMs: Long = AppConfig.NAV_LOADER_SHOW_DELAY_MS,
    private val navLoaderTimeoutMs: Long = AppConfig.NAV_LOADER_TIMEOUT_MS,
    private val cancelGraceMs: Long = AppConfig.NAV_CANCEL_GRACE_MS,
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

    /** Highest progress this load has reached, so a stall can be told from a repeat. */
    private var highestProgress = -1

    /**
     * Called whenever the error screen goes up.
     *
     * Every route to [KioskUiState.Failed] reports here, because a failure with no
     * trace is what made this screen so hard to explain: it appeared, the network
     * was demonstrably fine, and nothing anywhere said why.
     */
    var onFailure: (String) -> Unit = {}

    private var navShowJob: Job? = null
    private var navTimeoutJob: Job? = null
    private var navigationInFlight = false
    private var navigationCommitted = false

    /** A cancel is owed: the viewer backed out before the navigation committed. */
    private var cancelPending = false
    private var cancelGraceJob: Job? = null

    /** Call whenever a load is kicked off, including retries. Arms the timeout. */
    fun onLoadStarted() {
        _uiState.value = KioskUiState.Loading(0)
        clearNavigation()
        highestProgress = -1
        armStallTimeout()
    }

    /**
     * Fails the load only if it goes quiet, and is rearmed by any forward progress.
     *
     * Timing the whole load instead is what produced "Could not load" on a page
     * that was fine: the target needed 18.6s to cross the dismiss threshold against
     * a 20s total budget, so a slightly slower run failed for no reason.
     */
    private fun armStallTimeout() {
        timeoutJob?.cancel()
        timeoutJob = viewModelScope.launch {
            delay(loadStallTimeoutMs)
            _uiState.value = KioskUiState.Failed(FailureKind.RETRYABLE)
            onFailure("load made no progress for ${loadStallTimeoutMs}ms")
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

            // Progress dismisses the splash and nothing else. It must not dismiss
            // the navigation loader: the target emits progress 100 spontaneously,
            // unrelated to any navigation — measured cutting the loader short 7s
            // after a press whose page had not begun loading, and which then took
            // another 31s to arrive. [onRouteRendered] is the honest signal.
            _uiState.value is KioskUiState.Loading && percent >= splashDismissProgress -> {
                timeoutJob?.cancel()
                clearNavigation()
                _uiState.value = KioskUiState.Ready
                showHintOnce()
            }

            // Only advance the splash. Progress below the threshold says nothing
            // useful about a navigation, and re-showing the splash for an in-page
            // SPA navigation that drops progress to 0 would be a flicker.
            _uiState.value is KioskUiState.Loading -> {
                // Forward movement proves the load is alive, so give it another
                // full stall window. Only a rise counts: the target re-emits the
                // same value repeatedly and that says nothing.
                if (percent > highestProgress) {
                    highestProgress = percent
                    armStallTimeout()
                }
                _uiState.value = KioskUiState.Loading(percent)
            }
        }
    }

    /**
     * A new page has begun loading from one the viewer was already using.
     *
     * Shown only after [navLoaderShowDelayMs], because most navigations finish
     * quickly and an overlay that blinks on every press is worse than none.
     */
    fun onNavigationStarted() {
        // The splash and the error screen are already full-screen and already own
        // the remote. Fullscreen video is its own surface and must not be covered.
        if (_uiState.value !is KioskUiState.Ready) return
        if (_fullscreen.value) return

        // A fresh press means the viewer wants to go somewhere, so any cancel
        // still owed from an earlier press is void.
        cancelPending = false
        cancelGraceJob?.cancel()

        clearNavigation()
        navigationInFlight = true

        navShowJob = viewModelScope.launch {
            delay(navLoaderShowDelayMs)
            if (navigationInFlight) _uiState.value = KioskUiState.Navigating
        }
        // Hard ceiling. The loader blocks input, so a navigation that never
        // reports progress — a click that opened a modal, a stalled request —
        // must not be able to trap the viewer behind it.
        navTimeoutJob = viewModelScope.launch {
            delay(navLoaderTimeoutMs)
            if (navigationInFlight) {
                clearNavigation()
                _uiState.value = KioskUiState.Ready
            }
        }
    }

    /**
     * The navigation committed, so history now points at the new page.
     *
     * Deliberately does not dismiss the loader: the document has committed but
     * client-side render still follows, and that is the window the loader exists
     * to cover.
     *
     * @return true when the caller should step history back, because the viewer
     *   cancelled this navigation before it committed and it landed anyway.
     */
    fun onNavigationCommitted(): Boolean {
        if (navigationInFlight) {
            navigationCommitted = true
            return false
        }
        if (cancelPending) {
            cancelPending = false
            cancelGraceJob?.cancel()
            return true
        }
        return false
    }

    /**
     * Abandons the in-flight navigation.
     *
     * @return true when the caller should step history back immediately, because
     *   the new page already committed and staying would leave the viewer on it.
     *
     * When it had not yet committed the cancel cannot be enforced up front: the
     * target's card clicks are client-side route changes, and `stopLoading()` does
     * not abort those — measured, the page still arrived after a cancel. So the
     * intent is remembered and honoured when the commit lands, which is what makes
     * BACK actually mean "put me back where I was".
     */
    fun cancelNavigation(): Boolean {
        if (!navigationInFlight) return false
        val committed = navigationCommitted
        clearNavigation()
        _uiState.value = KioskUiState.Ready

        if (!committed) {
            cancelPending = true
            // Bounded, or a cancel would silently hijack whatever the viewer
            // chooses to open several minutes later.
            cancelGraceJob = viewModelScope.launch {
                delay(cancelGraceMs)
                cancelPending = false
            }
        }
        return committed
    }

    /**
     * The page finished rendering whatever the viewer asked for.
     *
     * The accurate dismissal signal for the loader. Progress cannot serve here:
     * a client-side route change emits none at all.
     */
    fun onRouteRendered() {
        if (!navigationInFlight) return
        clearNavigation()
        _uiState.value = KioskUiState.Ready
    }

    fun onMainFrameError() {
        timeoutJob?.cancel()
        clearNavigation()
        _uiState.value = KioskUiState.Failed(FailureKind.RETRYABLE)
        onFailure("main-frame load error")
    }

    fun onFatal() {
        timeoutJob?.cancel()
        clearNavigation()
        _uiState.value = KioskUiState.Failed(FailureKind.FATAL)
        onFailure("renderer died past the recovery limit")
    }

    private fun clearNavigation() {
        navShowJob?.cancel()
        navTimeoutJob?.cancel()
        navigationInFlight = false
        navigationCommitted = false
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
        // Video takes the whole screen. A spinner over it, or one that reappears
        // mid-playback because a pending navigation timer fired, would black out
        // what the viewer is watching.
        if (fullscreen && navigationInFlight) {
            clearNavigation()
            _uiState.value = KioskUiState.Ready
        }
    }
}
