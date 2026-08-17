package com.definitelyme.tvkiosk.input

import com.definitelyme.tvkiosk.cursor.CursorController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputRouterTest {

    private val page = FakePage()
    private val shell = FakeShell()
    private var clock = 0L
    private val modes = mutableListOf<Mode>()
    private var activations = 0

    private fun router(initialMode: Mode = Mode.FOCUS): InputRouter {
        val cursor = CursorController(page, 24f, 6f, 90f).apply { setBounds(1000f, 500f) }
        val back = BackPolicy(page, shell, 2_000L) { clock }
        return InputRouter(
            cursor = cursor,
            page = page,
            backPolicy = back,
            longPressMs = 500L,
            initialMode = initialMode,
            onActivated = { activations++ },
        ) { modes.add(it) }
    }

    private fun down(code: Int, at: Long, repeat: Int = 0) =
        KeyPress(code, isDown = true, eventTime = at, repeatCount = repeat)

    private fun up(code: Int, at: Long) =
        KeyPress(code, isDown = false, eventTime = at)

    // Raw Android key codes, all five confirmed on the target device.
    private val keyUp = 19
    private val keyDown = 20
    private val keyLeft = 21
    private val keyRight = 22
    private val keyCenter = 23
    private val keyBack = 4

    @Test
    fun focusModePassesArrowsThroughUnconsumed() {
        val r = router()
        assertFalse(r.handleKey(down(keyRight, 0)))
        assertFalse(r.handleKey(down(keyUp, 10)))
        assertFalse(r.handleKey(down(keyDown, 20)))
        assertFalse(r.handleKey(down(keyLeft, 30)))
    }

    @Test
    fun shortCenterInFocusModeSendsEnter() {
        val r = router()
        r.handleKey(down(keyCenter, 0))
        assertTrue(r.handleKey(up(keyCenter, 100)))
        assertEquals(1, page.enterCalls)
        assertEquals(Mode.FOCUS, r.mode)
    }

    @Test
    fun longCenterTogglesToCursorMode() {
        val r = router()
        r.handleKey(down(keyCenter, 0))
        r.handleKey(up(keyCenter, 600))
        assertEquals(Mode.CURSOR, r.mode)
        assertEquals(0, page.enterCalls)
        assertEquals(listOf(Mode.CURSOR), modes)
    }

    @Test
    fun longCenterAgainTogglesBackToFocus() {
        val r = router()
        r.handleKey(down(keyCenter, 0))
        r.handleKey(up(keyCenter, 600))
        r.handleKey(down(keyCenter, 1000))
        r.handleKey(up(keyCenter, 1600))
        assertEquals(Mode.FOCUS, r.mode)
        assertEquals(listOf(Mode.CURSOR, Mode.FOCUS), modes)
    }

    @Test
    fun cursorModeConsumesArrowsAndMovesPointer() {
        val r = router()
        r.handleKey(down(keyCenter, 0))
        r.handleKey(up(keyCenter, 600))
        assertTrue(r.handleKey(down(keyRight, 700)))
        r.handleKey(down(keyCenter, 800))
        r.handleKey(up(keyCenter, 900))
        assertEquals(listOf(524f to 250f), page.clicks)
    }

    @Test
    fun shortCenterInCursorModeTapsInsteadOfSendingEnter() {
        val r = router()
        r.handleKey(down(keyCenter, 0))
        r.handleKey(up(keyCenter, 600))
        r.handleKey(down(keyCenter, 700))
        r.handleKey(up(keyCenter, 800))
        assertEquals(0, page.enterCalls)
        assertEquals(1, page.clicks.size)
    }

    @Test
    fun exactlyAtThresholdCountsAsLongPress() {
        val r = router()
        r.handleKey(down(keyCenter, 0))
        r.handleKey(up(keyCenter, 500))
        assertEquals(Mode.CURSOR, r.mode)
    }

    /**
     * The bug this replaces: BACK used to be spent leaving CURSOR mode.
     *
     * That was right when the app started in FOCUS and CURSOR was a temporary
     * state BACK escaped. The app now starts in CURSOR, so the rule spent every
     * first BACK press switching to a mode nobody asked for and history
     * navigation was unreachable. Long-press OK is the mode toggle.
     */
    @Test
    fun shortBackInCursorModeUsesHistoryAndKeepsMode() {
        page.back = true
        val r = router(initialMode = Mode.CURSOR)
        r.handleKey(down(keyBack, 0))
        r.handleKey(up(keyBack, 100))
        assertEquals(Mode.CURSOR, r.mode)
        assertEquals(1, page.goBackCalls)
        assertEquals(0, shell.exits)
        assertEquals(emptyList<Mode>(), modes)
    }

    @Test
    fun shortBackAtRootInCursorModeWarnsAndKeepsMode() {
        page.back = false
        val r = router(initialMode = Mode.CURSOR)
        r.handleKey(down(keyBack, 0))
        r.handleKey(up(keyBack, 100))
        assertEquals(Mode.CURSOR, r.mode)
        assertEquals(1, shell.warns)
        assertEquals(0, shell.exits)
        assertEquals(emptyList<Mode>(), modes)
    }

    @Test
    fun shortBackInFocusModeUsesHistory() {
        page.back = true
        val r = router()
        r.handleKey(down(keyBack, 0))
        assertTrue(r.handleKey(up(keyBack, 100)))
        assertEquals(1, page.goBackCalls)
    }

    @Test
    fun longBackForcesExit() {
        page.back = true
        val r = router()
        r.handleKey(down(keyBack, 0))
        r.handleKey(up(keyBack, 600))
        assertEquals(1, shell.exits)
    }

    // The app ships cursor-first, so the router has to be usable as a pointer
    // from the very first press without a mode toggle.
    @Test
    fun startingInCursorModeConsumesArrowsImmediately() {
        val r = router(initialMode = Mode.CURSOR)
        assertEquals(Mode.CURSOR, r.mode)
        assertTrue(r.handleKey(down(keyRight, 0)))
        assertEquals(listOf(524f to 250f), page.hovers)
    }

    @Test
    fun startingInCursorModeClicksOnShortCenter() {
        val r = router(initialMode = Mode.CURSOR)
        r.handleKey(down(keyCenter, 0))
        r.handleKey(up(keyCenter, 100))
        assertEquals(listOf(500f to 250f), page.clicks)
        assertEquals(0, page.enterCalls)
    }

    @Test
    fun longCenterFromCursorStartFallsBackToFocus() {
        val r = router(initialMode = Mode.CURSOR)
        r.handleKey(down(keyCenter, 0))
        r.handleKey(up(keyCenter, 600))
        assertEquals(Mode.FOCUS, r.mode)
        assertEquals(listOf(Mode.FOCUS), modes)
    }

    // The navigation loader hangs off this: it is the only signal that arrives at
    // the moment the viewer pressed something.
    @Test
    fun aShortCenterPressReportsAnActivation() {
        val r = router(initialMode = Mode.CURSOR)
        r.handleKey(down(keyCenter, 0))
        r.handleKey(up(keyCenter, 100))
        assertEquals(1, activations)
    }

    @Test
    fun focusModeEnterAlsoReportsAnActivation() {
        val r = router()
        r.handleKey(down(keyCenter, 0))
        r.handleKey(up(keyCenter, 100))
        assertEquals(1, page.enterCalls)
        assertEquals(1, activations)
    }

    // A long press swaps the mode instead of activating anything, so nothing was
    // asked of the page and no loader should appear.
    @Test
    fun aLongCenterPressIsNotAnActivation() {
        val r = router()
        r.handleKey(down(keyCenter, 0))
        r.handleKey(up(keyCenter, 600))
        assertEquals(0, activations)
    }

    // BACK at the root warns instead of navigating, so there is nothing to wait on.
    @Test
    fun arrowsAndAnUnnavigableBackAreNotActivations() {
        page.back = false
        val r = router(initialMode = Mode.CURSOR)
        r.handleKey(down(keyRight, 0))
        r.handleKey(down(keyBack, 10))
        r.handleKey(up(keyBack, 60))
        assertEquals(0, activations)
    }

    // A history move repaints as slowly as a click on this site — measured ~4.9s —
    // so it needs the loader just as much.
    @Test
    fun aBackThatMovesHistoryIsAnActivation() {
        page.back = true
        val r = router(initialMode = Mode.CURSOR)
        r.handleKey(down(keyBack, 0))
        r.handleKey(up(keyBack, 100))
        assertEquals(1, page.goBackCalls)
        assertEquals(1, activations)
    }

    @Test
    fun aLongBackIsNotAnActivation() {
        page.back = true
        val r = router()
        r.handleKey(down(keyBack, 0))
        r.handleKey(up(keyBack, 600))
        assertEquals(1, shell.exits)
        assertEquals(0, activations)
    }

    @Test
    fun unknownKeysArePassedThrough() {
        val r = router()
        assertFalse(r.handleKey(down(85, 0))) // MEDIA_PLAY_PAUSE
    }
}
