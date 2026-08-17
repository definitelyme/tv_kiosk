package com.definitelyme.tvkiosk.web

/**
 * Decides when the site's cached images are stale enough to throw away.
 *
 * Exists because the image width cap in [ImageRules] can be silently bypassed.
 * The target registers a service worker whose `cross-origin` cache held 32
 * full-size images, and a service-worker cache hit never reaches
 * `shouldInterceptRequest` — so those entries kept being served at 3840x2160
 * long after the cap shipped, measured as 1016 MB of decode demand against a
 * capped 210 MB. The set is bounded and does rotate out eventually, but not on
 * any schedule worth relying on.
 *
 * Framework-free so the schedule is unit-testable.
 */
object CachePurgeRules {

    /**
     * @param lastPurgeMs when the caches were last cleared, or null if never
     * @return true when a purge is due
     */
    fun shouldPurge(nowMs: Long, lastPurgeMs: Long?, intervalMs: Long): Boolean {
        if (lastPurgeMs == null) return true
        val elapsed = nowMs - lastPurgeMs
        // A negative elapsed means the stored stamp is in the future, which
        // happens whenever the system clock is corrected — common on a TV that
        // boots before it has network time. Treating it as due is the safe
        // reading; the alternative is never purging again.
        if (elapsed < 0) return true
        return elapsed >= intervalMs
    }
}
