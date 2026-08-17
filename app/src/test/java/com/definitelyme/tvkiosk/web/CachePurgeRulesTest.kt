package com.definitelyme.tvkiosk.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CachePurgeRulesTest {

    private val interval = 12 * 60 * 60 * 1000L // 12 hours

    @Test
    fun neverPurgedIsDue() {
        assertTrue(CachePurgeRules.shouldPurge(nowMs = 0, lastPurgeMs = null, intervalMs = interval))
        assertTrue(
            CachePurgeRules.shouldPurge(nowMs = 1_700_000_000_000, lastPurgeMs = null, intervalMs = interval),
        )
    }

    @Test
    fun withinTheIntervalIsNotDue() {
        val now = 1_700_000_000_000
        assertFalse(CachePurgeRules.shouldPurge(now, now - 1, interval))
        assertFalse(CachePurgeRules.shouldPurge(now, now - interval + 1, interval))
    }

    @Test
    fun exactlyAtTheIntervalIsDue() {
        val now = 1_700_000_000_000
        assertTrue(CachePurgeRules.shouldPurge(now, now - interval, interval))
    }

    @Test
    fun pastTheIntervalIsDue() {
        val now = 1_700_000_000_000
        assertTrue(CachePurgeRules.shouldPurge(now, now - interval * 3, interval))
    }

    /**
     * A TV boots before it has network time, so the clock jumps once NTP lands
     * and a stored stamp can sit in the future. Reading that as "not due" would
     * disable purging permanently.
     */
    @Test
    fun aStampInTheFutureIsDueRatherThanNeverDue() {
        val now = 1_700_000_000_000
        assertTrue(CachePurgeRules.shouldPurge(now, now + interval, interval))
        assertTrue(CachePurgeRules.shouldPurge(now, Long.MAX_VALUE, interval))
    }

    @Test
    fun aZeroIntervalAlwaysPurges() {
        val now = 1_700_000_000_000
        assertTrue(CachePurgeRules.shouldPurge(now, now, intervalMs = 0))
    }
}
