package com.definitelyme.tvkiosk.cursor

import com.definitelyme.tvkiosk.input.Direction
import com.definitelyme.tvkiosk.input.PageActions

/** Pointer position in WebView-local pixels, as consumed by the Compose overlay. */
data class CursorPoint(val x: Float, val y: Float)

/**
 * Virtual pointer for CURSOR mode.
 *
 * Exists because the target is a web app built for a mouse: most of its
 * elements are reachable only in DOM order, its play overlay is a div with a
 * click handler and no tabindex, and that overlay lives inside a cross-origin
 * iframe where script injection is impossible. A pointer needs none of those
 * things to work.
 *
 * All values are pixels in WebView-local space.
 */
class CursorController(
    private val page: PageActions,
    private val baseStep: Float,
    private val accelStep: Float,
    private val maxStep: Float,
) {
    var x: Float = 0f
        private set

    var y: Float = 0f
        private set

    private var width = 0f
    private var height = 0f
    private var centred = false

    fun setBounds(w: Float, h: Float) {
        width = w
        height = h
        if (!centred) {
            x = w / 2f
            y = h / 2f
            centred = true
        }
        clamp()
    }

    /**
     * Moves the pointer, and scrolls the page by whatever the move overshoots.
     *
     * Without the overshoot handling the pointer just sticks to the edge of the
     * screen, which on a catalog page several viewports tall means most of the
     * content is unreachable.
     */
    fun move(dir: Direction, repeatCount: Int) {
        val step = minOf(baseStep + repeatCount * accelStep, maxStep)

        val targetX = x + when (dir) {
            Direction.LEFT -> -step
            Direction.RIGHT -> step
            else -> 0f
        }
        val targetY = y + when (dir) {
            Direction.UP -> -step
            Direction.DOWN -> step
            else -> 0f
        }

        x = targetX.coerceIn(0f, width)
        y = targetY.coerceIn(0f, height)

        val overshootX = targetX - x
        val overshootY = targetY - y
        if (overshootX != 0f || overshootY != 0f) {
            page.scrollBy(overshootX, overshootY)
        }

        page.hover(x, y)
    }

    fun clickAtPointer() = page.click(x, y)

    /** Puts the real pointer where this controller thinks it is. */
    fun syncHover() = page.hover(x, y)

    fun point() = CursorPoint(x, y)

    private fun clamp() {
        x = x.coerceIn(0f, width)
        y = y.coerceIn(0f, height)
    }
}
