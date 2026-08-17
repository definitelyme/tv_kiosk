package com.definitelyme.tvkiosk.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackPolicyTest {

    private var clock = 0L
    private val page = FakePage()
    private val shell = FakeShell()

    private fun policy() = BackPolicy(page, shell, 2_000L) { clock }

    @Test
    fun historyIsPreferredOverExiting() {
        page.back = true
        assertTrue("a history move must be reported so the loader can appear", policy().onShortBack())
        assertEquals(1, page.goBackCalls)
        assertEquals(0, shell.exits)
        assertEquals(0, shell.warns)
    }

    @Test
    fun firstBackAtRootWarnsOnly() {
        page.back = false
        assertFalse("a warning is not a navigation", policy().onShortBack())
        assertEquals(1, shell.warns)
        assertEquals(0, shell.exits)
    }

    @Test
    fun secondBackWithinWindowExits() {
        page.back = false
        val p = policy()
        p.onShortBack()
        clock += 1_500
        p.onShortBack()
        assertEquals(1, shell.exits)
    }

    @Test
    fun secondBackAfterWindowDoesNotExit() {
        page.back = false
        val p = policy()
        p.onShortBack()
        clock += 3_000
        p.onShortBack()
        assertEquals(0, shell.exits)
        assertEquals(2, shell.warns)
    }

    // Regression guard for the sentinel bug: a Long.MIN_VALUE "never pressed"
    // marker makes now() - lastBackAt overflow negative, which satisfies the
    // double-tap window and exits the app on the very first BACK press.
    @Test
    fun firstBackNeverExitsEvenAtClockZero() {
        page.back = false
        clock = 0L
        policy().onShortBack()
        assertEquals(0, shell.exits)
    }

    // Load-bearing: the target is a Next.js SPA that pushes history constantly,
    // so canGoBack() is almost always true and the double-tap rule can be
    // unreachable in practice.
    @Test
    fun longBackExitsEvenWithHistoryRemaining() {
        page.back = true
        policy().onLongBack()
        assertEquals(1, shell.exits)
        assertEquals(0, page.goBackCalls)
    }
}
