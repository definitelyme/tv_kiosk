package com.definitelyme.tvkiosk.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryTrackerTest {

    private var clock = 0L

    private fun tracker() = RecoveryTracker(
        maxRecoveries = 3,
        windowMs = 60_000L,
        now = { clock },
    )

    @Test
    fun firstThreeRecoveriesWithinWindowRetry() {
        val t = tracker()
        assertTrue(t.recordAndShouldRetry())
        clock += 1_000
        assertTrue(t.recordAndShouldRetry())
        clock += 1_000
        assertTrue(t.recordAndShouldRetry())
    }

    @Test
    fun fourthRecoveryWithinWindowGivesUp() {
        val t = tracker()
        repeat(3) {
            t.recordAndShouldRetry()
            clock += 1_000
        }
        assertFalse(t.recordAndShouldRetry())
    }

    @Test
    fun recoveriesSpreadBeyondWindowKeepRetrying() {
        val t = tracker()
        repeat(6) {
            assertTrue("recovery $it should retry", t.recordAndShouldRetry())
            clock += 61_000
        }
    }

    @Test
    fun oldEntriesAreEvictedAtTheBoundary() {
        val t = tracker()
        repeat(3) {
            t.recordAndShouldRetry()
            clock += 1_000
        }
        // Jump past the window so all three fall out, then a burst is fresh again.
        clock += 60_001
        assertTrue(t.recordAndShouldRetry())
    }
}
