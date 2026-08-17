package com.definitelyme.tvkiosk.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KioskViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    private fun viewModel() = KioskViewModel(
        loadStallTimeoutMs = 25_000L,
        splashDismissProgress = 80,
        navLoaderShowDelayMs = 300L,
        navLoaderTimeoutMs = 25_000L,
        cancelGraceMs = 10_000L,
    )

    /** Drives a viewmodel to the state it is in while the viewer is browsing. */
    private fun readyViewModel() = viewModel().apply {
        onLoadStarted()
        onProgress(90)
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun startsOnTheSplash() {
        assertEquals(KioskUiState.Loading(0), viewModel().uiState.value)
    }

    @Test
    fun progressBelowThresholdOnlyAdvancesTheSplash() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        vm.onProgress(40)
        assertEquals(KioskUiState.Loading(40), vm.uiState.value)
    }

    @Test
    fun progressAtThresholdDismissesTheSplash() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        vm.onProgress(80)
        assertEquals(KioskUiState.Ready, vm.uiState.value)
    }

    @Test
    fun dismissingTheSplashDisarmsTheTimeout() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        vm.onProgress(90)
        advanceTimeBy(30_000)
        assertEquals(KioskUiState.Ready, vm.uiState.value)
    }

    @Test
    fun aLoadThatNeverProgressesTimesOut() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        advanceTimeBy(25_001)
        assertEquals(KioskUiState.Failed(FailureKind.RETRYABLE), vm.uiState.value)
    }

    // An SPA navigation drops progress back to 0. Re-showing the splash over a
    // page the viewer is already using would read as a flicker.
    @Test
    fun progressAfterReadyDoesNotReopenTheSplash() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        vm.onProgress(90)
        vm.onProgress(10)
        assertEquals(KioskUiState.Ready, vm.uiState.value)
    }

    // The error page itself loads and reports progress. Acting on that would
    // clear the error the viewer is being asked to retry.
    @Test
    fun progressAfterAnErrorDoesNotClearIt() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        vm.onMainFrameError()
        vm.onProgress(100)
        assertEquals(KioskUiState.Failed(FailureKind.RETRYABLE), vm.uiState.value)
    }

    @Test
    fun retryingRearmsTheTimeout() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        vm.onMainFrameError()
        vm.onLoadStarted()
        assertEquals(KioskUiState.Loading(0), vm.uiState.value)
        advanceTimeBy(25_001)
        assertEquals(KioskUiState.Failed(FailureKind.RETRYABLE), vm.uiState.value)
    }

    /**
     * The bug this replaces. A total-load budget failed a page that was loading
     * perfectly: the target measured 18.6s to cross the dismiss threshold against
     * a 20s ceiling, so a marginally slower run showed "Could not load. Check your
     * connection." while the connection was fine. Only silence is a failure now.
     */
    @Test
    fun aSlowButSteadilyAdvancingLoadNeverFails() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        // 60s of loading, well past any total budget, but never quiet for long
        for (percent in 1..12) {
            advanceTimeBy(5_000)
            vm.onProgress(percent * 5)
        }
        assertEquals(KioskUiState.Loading(60), vm.uiState.value)
        vm.onProgress(80)
        assertEquals(KioskUiState.Ready, vm.uiState.value)
    }

    // A repeated value is not progress; the target re-emits the same number while
    // genuinely stuck, and treating that as life would disarm the guard forever.
    @Test
    fun repeatingTheSameProgressStillTimesOut() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        advanceTimeBy(5_000)
        vm.onProgress(79)
        repeat(6) {
            advanceTimeBy(4_500)
            vm.onProgress(79)
        }
        assertEquals(KioskUiState.Failed(FailureKind.RETRYABLE), vm.uiState.value)
    }

    @Test
    fun aDeadRendererIsFatalNotRetryable() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        vm.onFatal()
        assertEquals(KioskUiState.Failed(FailureKind.FATAL), vm.uiState.value)
    }

    @Test
    fun theFatalTimeoutIsDisarmedToo() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        vm.onFatal()
        advanceTimeBy(30_000)
        assertEquals(KioskUiState.Failed(FailureKind.FATAL), vm.uiState.value)
    }

    // ---------- navigation loader ----------
    //
    // The site's own progress indicator is a hairline bar at the top of the page,
    // invisible from a sofa, so a multi-second navigation reads as a dead press
    // and gets rage-tapped.

    @Test
    fun aSlowNavigationShowsTheLoaderAfterTheDelay() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        assertEquals("must not flash instantly", KioskUiState.Ready, vm.uiState.value)
        advanceTimeBy(301)
        assertEquals(KioskUiState.Navigating, vm.uiState.value)
    }

    // The delay exists for this case: most navigations are quick and an overlay
    // that blinks on every one is worse than none.
    @Test
    fun aFastNavigationNeverShowsTheLoader() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        advanceTimeBy(200)
        vm.onRouteRendered()
        advanceTimeBy(5_000)
        assertEquals(KioskUiState.Ready, vm.uiState.value)
    }

    /**
     * Progress must NOT dismiss the loader.
     *
     * Measured on device: the target emits progress 100 on its own, unrelated to
     * any navigation. It cut the loader 7s after a press whose page had not even
     * begun loading, and which took another 31s to arrive — handing back a stale
     * screen, which is the whole problem the loader exists to solve.
     */
    @Test
    fun progressDoesNotDismissTheLoader() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        advanceTimeBy(301)
        assertEquals(KioskUiState.Navigating, vm.uiState.value)
        vm.onProgress(100)
        assertEquals(KioskUiState.Navigating, vm.uiState.value)
    }

    /**
     * The anti-stranding guarantee. The loader blocks input, so a navigation that
     * never reports progress — a click that opened a modal, a stalled request —
     * must not be able to trap the viewer behind it.
     */
    @Test
    fun aNavigationThatNeverProgressesReleasesTheLoader() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        advanceTimeBy(301)
        assertEquals(KioskUiState.Navigating, vm.uiState.value)
        advanceTimeBy(25_001)
        assertEquals(KioskUiState.Ready, vm.uiState.value)
    }

    // BACK during the loader cancels. Nothing was committed, so the viewer is
    // still on the page they started from and should simply stay there.
    @Test
    fun cancellingAnUncommittedNavigationDoesNotAskForBack() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        advanceTimeBy(301)
        assertFalse(vm.cancelNavigation())
        assertEquals(KioskUiState.Ready, vm.uiState.value)
    }

    // The new page already committed, so cancelling has to walk history back or
    // the viewer is left on a half-loaded page they did not ask to stay on.
    @Test
    fun cancellingACommittedNavigationAsksForBack() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        vm.onNavigationCommitted()
        advanceTimeBy(301)
        assertTrue(vm.cancelNavigation())
        assertEquals(KioskUiState.Ready, vm.uiState.value)
    }

    @Test
    fun cancellingWithNothingInFlightIsANoOp() = runTest(dispatcher) {
        val vm = readyViewModel()
        assertFalse(vm.cancelNavigation())
        assertEquals(KioskUiState.Ready, vm.uiState.value)
    }

    // A cancelled navigation must not leave its timers armed to reopen the
    // overlay over a page the viewer is now using.
    @Test
    fun cancellingDisarmsTheLoaderTimers() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        vm.cancelNavigation()
        advanceTimeBy(30_000)
        assertEquals(KioskUiState.Ready, vm.uiState.value)
    }

    // The initial splash is already a full-screen overlay; a second one layered
    // over it would just fight it.
    @Test
    fun navigationDuringTheInitialSplashLeavesTheSplashAlone() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        vm.onNavigationStarted()
        advanceTimeBy(301)
        assertEquals(KioskUiState.Loading(0), vm.uiState.value)
    }

    @Test
    fun navigationWhileFailedDoesNotHideTheError() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        vm.onMainFrameError()
        vm.onNavigationStarted()
        advanceTimeBy(301)
        assertEquals(KioskUiState.Failed(FailureKind.RETRYABLE), vm.uiState.value)
    }

    @Test
    fun anErrorDuringNavigationReplacesTheLoader() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        advanceTimeBy(301)
        vm.onMainFrameError()
        assertEquals(KioskUiState.Failed(FailureKind.RETRYABLE), vm.uiState.value)
        // and the loader's own timers must not resurrect it
        advanceTimeBy(30_000)
        assertEquals(KioskUiState.Failed(FailureKind.RETRYABLE), vm.uiState.value)
    }

    // Fullscreen video is its own full-screen surface. Covering it with a
    // spinner because the page underneath navigated would black out playback.
    @Test
    fun navigationWhileFullscreenDoesNotShowTheLoader() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onFullscreenChanged(true)
        vm.onNavigationStarted()
        advanceTimeBy(301)
        assertEquals(KioskUiState.Ready, vm.uiState.value)
    }

    // A second start replaces the first rather than stacking timers.
    @Test
    fun aSecondNavigationRestartsTheDelayRatherThanStacking() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        advanceTimeBy(200)
        vm.onNavigationStarted()
        advanceTimeBy(200)
        assertEquals(KioskUiState.Ready, vm.uiState.value)
        advanceTimeBy(200)
        assertEquals(KioskUiState.Navigating, vm.uiState.value)
    }

    /**
     * The measured reason this exists: stopLoading() does not abort a client-side
     * route change. BACK was pressed 0.45s after a card click, well before the
     * commit, and the page still arrived. So the cancel is honoured when the
     * commit lands, or BACK silently does nothing.
     */
    @Test
    fun aCancelBeforeCommitIsHonouredWhenTheNavigationLandsAnyway() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        advanceTimeBy(301)
        assertFalse("nothing committed yet", vm.cancelNavigation())
        assertTrue("the late commit must be walked back", vm.onNavigationCommitted())
    }

    @Test
    fun theOwedCancelIsSpentOnlyOnce() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        vm.cancelNavigation()
        assertTrue(vm.onNavigationCommitted())
        assertFalse("a later commit is unrelated", vm.onNavigationCommitted())
    }

    // Otherwise a cancel would reach forward and yank a page the viewer opens
    // minutes later.
    @Test
    fun anOwedCancelExpires() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        vm.cancelNavigation()
        advanceTimeBy(10_001)
        assertFalse(vm.onNavigationCommitted())
    }

    @Test
    fun aFreshPressVoidsAnOwedCancel() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        vm.cancelNavigation()
        vm.onNavigationStarted()
        assertFalse("this commit belongs to the new press", vm.onNavigationCommitted())
    }

    @Test
    fun aCommitWithNothingOwedNeverAsksForBack() = runTest(dispatcher) {
        val vm = readyViewModel()
        assertFalse(vm.onNavigationCommitted())
    }

    /**
     * The accurate dismissal signal. A client-side route change emits no progress
     * at all, so without this the loader would sit until the 25s backstop.
     */
    @Test
    fun theRenderedRouteDismissesTheLoader() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        advanceTimeBy(301)
        assertEquals(KioskUiState.Navigating, vm.uiState.value)
        vm.onRouteRendered()
        assertEquals(KioskUiState.Ready, vm.uiState.value)
    }

    // The page renders routes constantly on its own; only a press we are tracking
    // should be able to change state.
    @Test
    fun aRenderedRouteWithNothingInFlightChangesNothing() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onLoadStarted()
        vm.onRouteRendered()
        assertEquals(KioskUiState.Loading(0), vm.uiState.value)
    }

    @Test
    fun aRenderedRouteDoesNotClearAnError() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onMainFrameError()
        vm.onRouteRendered()
        assertEquals(KioskUiState.Failed(FailureKind.RETRYABLE), vm.uiState.value)
    }

    @Test
    fun theRenderedRouteDisarmsTheBackstop() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        vm.onRouteRendered()
        advanceTimeBy(30_000)
        assertEquals(KioskUiState.Ready, vm.uiState.value)
    }

    // Committing does not by itself dismiss the loader: the document has
    // committed but measured ~1.5s of client render still follows, which is
    // exactly the window the loader exists to cover.
    @Test
    fun commitAloneDoesNotDismissTheLoader() = runTest(dispatcher) {
        val vm = readyViewModel()
        vm.onNavigationStarted()
        advanceTimeBy(301)
        vm.onNavigationCommitted()
        assertEquals(KioskUiState.Navigating, vm.uiState.value)
    }
}
