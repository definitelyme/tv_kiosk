package com.definitelyme.tvkiosk.input

import com.definitelyme.tvkiosk.cursor.CursorController

/**
 * Routes remote key presses to either Chromium or the cursor overlay.
 *
 * FOCUS mode is mostly restraint: arrow keys return false so they fall through
 * to Chromium's built-in spatial navigation, which was measured handling the
 * site chrome and cross-origin player controls correctly. Fighting it with an
 * injected focus manager was tried and is strictly worse.
 *
 * Key codes are raw Android integers so this class needs no Android import and
 * stays JVM-testable.
 */
class InputRouter(
    private val cursor: CursorController,
    private val page: PageActions,
    private val backPolicy: BackPolicy,
    private val longPressMs: Long,
    initialMode: Mode = Mode.FOCUS,
    /**
     * Fired when a short OK press activates something on the page.
     *
     * The only immediate, reliable signal that the viewer asked for something.
     * Measured on the target, a card click commits its navigation anywhere from
     * 3.4s to 38.8s later and emits no progress until after that commit, so
     * nothing the WebView reports can be used to acknowledge the press in time.
     */
    private val onActivated: () -> Unit = {},
    private val onModeChanged: (Mode) -> Unit,
) {
    var mode: Mode = initialMode
        private set

    private var centerDownAt = 0L
    private var backDownAt = 0L

    fun handleKey(press: KeyPress): Boolean = when (press.code) {
        KEY_CENTER -> handleCenter(press)
        KEY_BACK -> handleBack(press)
        KEY_UP -> handleArrow(press, Direction.UP)
        KEY_DOWN -> handleArrow(press, Direction.DOWN)
        KEY_LEFT -> handleArrow(press, Direction.LEFT)
        KEY_RIGHT -> handleArrow(press, Direction.RIGHT)
        else -> false
    }

    /**
     * A press cannot be classified as short or long until release, and passing
     * the DOWN through immediately would make a long press both activate the
     * focused element and toggle the mode. So both edges are consumed and a
     * short press is replayed into the WebView on release.
     */
    private fun handleCenter(press: KeyPress): Boolean {
        if (press.isDown) {
            if (press.repeatCount == 0) centerDownAt = press.eventTime
            return true
        }
        if (press.eventTime - centerDownAt >= longPressMs) {
            setMode(if (mode == Mode.FOCUS) Mode.CURSOR else Mode.FOCUS)
        } else if (mode == Mode.CURSOR) {
            cursor.clickAtPointer()
            onActivated()
        } else {
            page.sendEnter()
            onActivated()
        }
        return true
    }

    private fun handleBack(press: KeyPress): Boolean {
        if (press.isDown) {
            if (press.repeatCount == 0) backDownAt = press.eventTime
            return true
        }
        if (press.eventTime - backDownAt >= longPressMs) {
            backPolicy.onLongBack()
        } else if (backPolicy.onShortBack()) {
            // A history move is a navigation the viewer is waiting on, exactly like
            // a click, and on this site it is just as slow to repaint.
            onActivated()
        }
        return true
    }

    private fun handleArrow(press: KeyPress, dir: Direction): Boolean {
        if (mode == Mode.FOCUS) return false // let Chromium do the work
        if (press.isDown) cursor.move(dir, press.repeatCount)
        return true
    }

    private fun setMode(next: Mode) {
        if (next == mode) return
        mode = next
        onModeChanged(next)
    }

    private companion object {
        const val KEY_BACK = 4
        const val KEY_UP = 19
        const val KEY_DOWN = 20
        const val KEY_LEFT = 21
        const val KEY_RIGHT = 22
        const val KEY_CENTER = 23
    }
}
