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
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KioskViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    private fun viewModel() = KioskViewModel(
        loadTimeoutMs = 20_000L,
        splashDismissProgress = 80,
    )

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
        advanceTimeBy(20_001)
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
        advanceTimeBy(20_001)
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
}
