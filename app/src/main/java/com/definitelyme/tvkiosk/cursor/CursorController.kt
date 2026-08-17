package com.definitelyme.tvkiosk.cursor

import com.definitelyme.tvkiosk.input.Direction
import com.definitelyme.tvkiosk.input.PageActions

/** Pointer position in WebView-local pixels, as consumed by the Compose overlay. */
data class CursorPoint(val x: Float, val y: Float)

/**
 * Virtual pointer for CURSOR mode.
 *
 * Exists because some elements refuse focus — notably a centre play overlay
 * implemented as a div with a click handler and no tabindex. A synthetic tap at
 * a coordinate needs neither focusability nor DOM access, so it also works
 * across the cross-origin iframe boundary where injection is impossible.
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

    fun move(dir: Direction, repeatCount: Int) {
        val step = minOf(baseStep + repeatCount * accelStep, maxStep)
        when (dir) {
            Direction.UP -> y -= step
            Direction.DOWN -> y += step
            Direction.LEFT -> x -= step
            Direction.RIGHT -> x += step
        }
        clamp()
    }

    fun tapAtPointer() = page.tap(x, y)

    fun point() = CursorPoint(x, y)

    private fun clamp() {
        x = x.coerceIn(0f, width)
        y = y.coerceIn(0f, height)
    }
}
