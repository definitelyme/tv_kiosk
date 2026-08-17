package com.definitelyme.tvkiosk.input

class BackPolicy(
    private val page: PageActions,
    private val shell: ShellActions,
    private val doubleTapWindowMs: Long,
    private val now: () -> Long,
) {
    /**
     * Null, not a sentinel Long. A `Long.MIN_VALUE` sentinel makes
     * `now() - lastBackAt` overflow to a negative number, which satisfies the
     * double-tap window and exits the app on the very first BACK press.
     */
    private var lastBackAt: Long? = null

    /**
     * Handles a short BACK press: page history first, then a double-tap to exit.
     *
     * BACK deliberately does not touch the input mode. It used to return the
     * caller to [Mode.FOCUS], which was right when the app started in FOCUS and
     * CURSOR was a temporary state BACK escaped. The app now starts in CURSOR, so
     * that rule spent every first BACK press switching to a mode the viewer never
     * asked for, and page history was unreachable. Long-press OK is the mode
     * toggle; BACK means back.
     */
    fun onShortBack() {
        if (page.canGoBack()) {
            page.goBack()
            return
        }

        val t = now()
        val previous = lastBackAt
        if (previous != null && t - previous <= doubleTapWindowMs) {
            shell.exit()
            return
        }
        lastBackAt = t
        shell.warnBeforeExit()
    }

    /** Force exit, regardless of remaining history. */
    fun onLongBack() = shell.exit()
}
