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
    fun cursorModeReturnsToFocusWithoutExiting() {
        page.back = true
        val switchToFocus = policy().onShortBack(Mode.CURSOR)
        assertTrue(switchToFocus)
        assertEquals(0, page.goBackCalls)
        assertEquals(0, shell.exits)
    }

    @Test
    fun historyIsPreferredOverExiting() {
        page.back = true
        val switchToFocus = policy().onShortBack(Mode.FOCUS)
        assertFalse(switchToFocus)
        assertEquals(1, page.goBackCalls)
        assertEquals(0, shell.exits)
    }

    @Test
    fun firstBackAtRootWarnsOnly() {
        page.back = false
        policy().onShortBack(Mode.FOCUS)
        assertEquals(1, shell.warns)
        assertEquals(0, shell.exits)
    }

    @Test
    fun secondBackWithinWindowExits() {
        page.back = false
        val p = policy()
        p.onShortBack(Mode.FOCUS)
        clock += 1_500
        p.onShortBack(Mode.FOCUS)
        assertEquals(1, shell.exits)
    }

    @Test
    fun secondBackAfterWindowDoesNotExit() {
        page.back = false
        val p = policy()
        p.onShortBack(Mode.FOCUS)
        clock += 3_000
        p.onShortBack(Mode.FOCUS)
        assertEquals(0, shell.exits)
        assertEquals(2, shell.warns)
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
