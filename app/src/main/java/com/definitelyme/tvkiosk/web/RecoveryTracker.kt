package com.definitelyme.tvkiosk.web

/**
 * Bounds how often a dead renderer is rebuilt.
 *
 * On a 1.98 GB device a heavy SPA will occasionally get its renderer OOM-killed,
 * and rebuilding is the right response. But if a page reliably kills the
 * renderer, naive rebuilding loops forever and the app never settles.
 */
class RecoveryTracker(
    private val maxRecoveries: Int,
    private val windowMs: Long,
    private val now: () -> Long,
) {
    private val timestamps = ArrayDeque<Long>()

    /** Records a recovery. Returns true to rebuild, false to give up and show a fatal error. */
    fun recordAndShouldRetry(): Boolean {
        val t = now()
        timestamps.addLast(t)
        while (timestamps.isNotEmpty() && t - timestamps.first() > windowMs) {
            timestamps.removeFirst()
        }
        return timestamps.size <= maxRecoveries
    }
}
