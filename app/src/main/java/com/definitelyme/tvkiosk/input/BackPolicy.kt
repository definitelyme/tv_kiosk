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
     *
     * @return true when it actually moved through history, so the caller can put
     *   up the navigation loader. Measured on device: the history move commits in
     *   ~33ms but the site spends ~4.9s re-rendering the page it lands on, and with
     *   nothing on screen to say so the press reads as ignored.
     */
    fun onShortBack(): Boolean {
        if (page.canGoBack()) {
            page.goBack()
            return true
        }

        val t = now()
        val previous = lastBackAt
        if (previous != null && t - previous <= doubleTapWindowMs) {
            shell.exit()
            return false
        }
        lastBackAt = t
        shell.warnBeforeExit()
        return false
    }

    /** Force exit, regardless of remaining history. */
    fun onLongBack() = shell.exit()
}
