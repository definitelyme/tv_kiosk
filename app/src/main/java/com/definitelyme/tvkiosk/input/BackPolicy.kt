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
     * Handles a short BACK press.
     *
     * @return true if the caller should switch to [Mode.FOCUS].
     */
    fun onShortBack(mode: Mode): Boolean {
        // Cursor mode never exits the app; BACK is its way out.
        if (mode == Mode.CURSOR) return true

        if (page.canGoBack()) {
            page.goBack()
            return false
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
