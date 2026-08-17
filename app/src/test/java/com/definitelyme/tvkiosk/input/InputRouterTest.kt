package com.definitelyme.tvkiosk.input

import com.definitelyme.tvkiosk.cursor.CursorController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputRouterTest {

    private class FakePage(var back: Boolean = false) : PageActions {
        var goBackCalls = 0
        var enterCalls = 0
        val taps = mutableListOf<Pair<Float, Float>>()

        override fun canGoBack() = back

        override fun goBack() {
            goBackCalls++
        }

        override fun sendEnter() {
            enterCalls++
        }

        override fun tap(x: Float, y: Float) {
            taps.add(x to y)
        }
    }

    private class FakeShell : ShellActions {
        var exits = 0
        var warns = 0

        override fun exit() {
            exits++
        }

        override fun warnBeforeExit() {
            warns++
        }
    }

    private val page = FakePage()
    private val shell = FakeShell()
    private var clock = 0L
    private val modes = mutableListOf<Mode>()

    private fun router(): InputRouter {
        val cursor = CursorController(page, 24f, 6f, 90f).apply { setBounds(1000f, 500f) }
        val back = BackPolicy(page, shell, 2_000L) { clock }
        return InputRouter(cursor, page, back, longPressMs = 500L) { modes.add(it) }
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
        assertEquals(listOf(524f to 250f), page.taps)
    }

    @Test
    fun shortCenterInCursorModeTapsInsteadOfSendingEnter() {
        val r = router()
        r.handleKey(down(keyCenter, 0))
        r.handleKey(up(keyCenter, 600))
        r.handleKey(down(keyCenter, 700))
        r.handleKey(up(keyCenter, 800))
        assertEquals(0, page.enterCalls)
        assertEquals(1, page.taps.size)
    }

    @Test
    fun exactlyAtThresholdCountsAsLongPress() {
        val r = router()
        r.handleKey(down(keyCenter, 0))
        r.handleKey(up(keyCenter, 500))
        assertEquals(Mode.CURSOR, r.mode)
    }

    @Test
    fun shortBackInCursorModeReturnsToFocusWithoutExiting() {
        val r = router()
        r.handleKey(down(keyCenter, 0))
        r.handleKey(up(keyCenter, 600))
        r.handleKey(down(keyBack, 700))
        r.handleKey(up(keyBack, 800))
        assertEquals(Mode.FOCUS, r.mode)
        assertEquals(0, shell.exits)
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

    @Test
    fun unknownKeysArePassedThrough() {
        val r = router()
        assertFalse(r.handleKey(down(85, 0))) // MEDIA_PLAY_PAUSE
    }
}
