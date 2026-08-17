package com.definitelyme.tvkiosk.cursor

import com.definitelyme.tvkiosk.input.Direction
import com.definitelyme.tvkiosk.input.FakePage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CursorControllerTest {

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
    fun clickUsesCurrentPointerPosition() {
        val c = controller()
        c.move(Direction.RIGHT, 0)
        c.move(Direction.DOWN, 0)
        c.clickAtPointer()
        assertEquals(listOf(524f to 274f), page.clicks)
    }

    @Test
    fun boundsChangeKeepsPointerInside() {
        val c = controller()
        repeat(60) { c.move(Direction.RIGHT, 0) }
        c.setBounds(300f, 200f)
        assertEquals(300f, c.x, 0.01f)
    }

    @Test
    fun everyMoveRepositionsTheRealPointer() {
        val c = controller()
        c.move(Direction.RIGHT, 0)
        c.move(Direction.DOWN, 0)
        assertEquals(listOf(524f to 250f, 524f to 274f), page.hovers)
    }

    // Without this the pointer just parks against the edge of the screen and
    // everything below the fold on a catalog page is unreachable.
    @Test
    fun movingPastTheBottomEdgeScrollsInstead() {
        val c = controller()
        repeat(11) { c.move(Direction.DOWN, 0) } // 250 + 11*24 = 514, 14 past
        assertEquals(500f, c.y, 0.01f)
        assertEquals(listOf(0f to 14f), page.scrolls)
    }

    @Test
    fun movingPastTheTopEdgeScrollsBackUp() {
        val c = controller()
        repeat(11) { c.move(Direction.UP, 0) }
        assertEquals(0f, c.y, 0.01f)
        assertEquals(listOf(0f to -14f), page.scrolls)
    }

    @Test
    fun movingPastASideEdgeScrollsHorizontally() {
        val c = controller()
        repeat(21) { c.move(Direction.RIGHT, 0) } // 500 + 21*24 = 1004, 4 past
        assertEquals(1000f, c.x, 0.01f)
        assertEquals(listOf(4f to 0f), page.scrolls)
    }

    @Test
    fun movesInsideTheViewportNeverScroll() {
        val c = controller()
        c.move(Direction.RIGHT, 0)
        c.move(Direction.DOWN, 0)
        assertTrue(page.scrolls.isEmpty())
    }

    @Test
    fun holdingAtTheEdgeKeepsScrolling() {
        val c = controller()
        repeat(11) { c.move(Direction.DOWN, 0) }
        page.scrolls.clear()
        repeat(3) { c.move(Direction.DOWN, 0) }
        assertEquals(listOf(0f to 24f, 0f to 24f, 0f to 24f), page.scrolls)
    }

    @Test
    fun pointMirrorsCurrentPosition() {
        val c = controller()
        c.move(Direction.RIGHT, 0)
        assertEquals(CursorPoint(524f, 250f), c.point())
    }

    @Test
    fun syncHoverPlacesThePointerWithoutMovingIt() {
        val c = controller()
        c.syncHover()
        assertEquals(listOf(500f to 250f), page.hovers)
        assertEquals(500f, c.x, 0.01f)
    }
}
