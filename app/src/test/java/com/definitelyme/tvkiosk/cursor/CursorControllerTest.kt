package com.definitelyme.tvkiosk.cursor

import com.definitelyme.tvkiosk.input.Direction
import com.definitelyme.tvkiosk.input.PageActions
import org.junit.Assert.assertEquals
import org.junit.Test

class CursorControllerTest {

    private class FakePage : PageActions {
        val taps = mutableListOf<Pair<Float, Float>>()

        override fun canGoBack() = false

        override fun goBack() = Unit

        override fun sendEnter() = Unit

        override fun tap(x: Float, y: Float) {
            taps.add(x to y)
        }
    }

    private val page = FakePage()

    private fun controller() = CursorController(
        page = page,
        baseStep = 24f,
        accelStep = 6f,
        maxStep = 90f,
    ).apply { setBounds(1000f, 500f) }

    @Test
    fun startsCentredWithinBounds() {
        val c = controller()
        assertEquals(500f, c.x, 0.01f)
        assertEquals(250f, c.y, 0.01f)
    }

    @Test
    fun singlePressMovesByBaseStep() {
        val c = controller()
        c.move(Direction.RIGHT, repeatCount = 0)
        assertEquals(524f, c.x, 0.01f)
    }

    @Test
    fun repeatsAccelerate() {
        val c = controller()
        c.move(Direction.RIGHT, repeatCount = 5) // 24 + 5*6 = 54
        assertEquals(554f, c.x, 0.01f)
    }

    @Test
    fun accelerationIsCapped() {
        val c = controller()
        c.move(Direction.RIGHT, repeatCount = 50) // would be 324, capped at 90
        assertEquals(590f, c.x, 0.01f)
    }

    @Test
    fun clampsAtLeftAndTopEdges() {
        val c = controller()
        repeat(60) { c.move(Direction.LEFT, 0) }
        repeat(60) { c.move(Direction.UP, 0) }
        assertEquals(0f, c.x, 0.01f)
        assertEquals(0f, c.y, 0.01f)
    }

    @Test
    fun clampsAtRightAndBottomEdges() {
        val c = controller()
        repeat(60) { c.move(Direction.RIGHT, 0) }
        repeat(60) { c.move(Direction.DOWN, 0) }
        assertEquals(1000f, c.x, 0.01f)
        assertEquals(500f, c.y, 0.01f)
    }

    @Test
    fun tapUsesCurrentPointerPosition() {
        val c = controller()
        c.move(Direction.RIGHT, 0)
        c.move(Direction.DOWN, 0)
        c.tapAtPointer()
        assertEquals(listOf(524f to 274f), page.taps)
    }

    @Test
    fun boundsChangeKeepsPointerInside() {
        val c = controller()
        repeat(60) { c.move(Direction.RIGHT, 0) }
        c.setBounds(300f, 200f)
        assertEquals(300f, c.x, 0.01f)
    }

    @Test
    fun pointMirrorsCurrentPosition() {
        val c = controller()
        c.move(Direction.RIGHT, 0)
        assertEquals(CursorPoint(524f, 250f), c.point())
    }
}
