package com.definitelyme.tvkiosk.input

/** Narrow view onto the WebView, so input logic can be tested with a fake. */
interface PageActions {
    fun canGoBack(): Boolean

    fun goBack()

    /** Replays a fresh DOWN+UP Enter into the WebView. */
    fun sendEnter()

    /**
     * Moves a real mouse pointer to WebView-local (x, y).
     *
     * A mouse move rather than a touch event because the target is a desktop
     * web app: hover states, carousel arrows and tooltips only appear for a
     * pointer, and a touch event puts Chromium into touch mode where none of
     * them fire.
     */
    fun hover(x: Float, y: Float)

    /** Primary mouse click at WebView-local (x, y). */
    fun click(x: Float, y: Float)

    /**
     * Scrolls by the given pixel deltas, as a wheel would, at the pointer.
     *
     * Positive [dy] scrolls the content up (the page moves toward its end).
     */
    fun scrollBy(dx: Float, dy: Float)
}

/** Shell-level effects that are not the page's business. */
interface ShellActions {
    fun exit()

    fun warnBeforeExit()
}
