package com.definitelyme.tvkiosk.input

/** Narrow view onto the WebView, so input logic can be tested with a fake. */
interface PageActions {
    fun canGoBack(): Boolean

    fun goBack()

    /** Replays a fresh DOWN+UP Enter into the WebView. */
    fun sendEnter()

    /** Dispatches a synthetic tap at WebView-local coordinates. */
    fun tap(x: Float, y: Float)
}

/** Shell-level effects that are not the page's business. */
interface ShellActions {
    fun exit()

    fun warnBeforeExit()
}
