package com.definitelyme.tvkiosk.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostRulesTest {

    private val target = "vidbox.vc"

    @Test
    fun exactHostIsOwn() {
        assertTrue(HostRules.isOwnHost("vidbox.vc", target))
    }

    @Test
    fun subdomainIsOwn() {
        assertTrue(HostRules.isOwnHost("cdn.vidbox.vc", target))
        assertTrue(HostRules.isOwnHost("a.b.vidbox.vc", target))
    }

    // The bug this class exists to prevent: a bare endsWith() accepts this.
    @Test
    fun lookalikeHostIsNotOwn() {
        assertFalse(HostRules.isOwnHost("evilvidbox.vc", target))
        assertFalse(HostRules.isOwnHost("notvidbox.vc", target))
    }

    @Test
    fun unrelatedHostIsNotOwn() {
        assertFalse(HostRules.isOwnHost("player.other.invalid", target))
    }

    @Test
    fun emptyHostIsNotOwn() {
        assertFalse(HostRules.isOwnHost("", target))
    }

    @Test
    fun offHostMainFrameNavIsBlocked() {
        assertTrue(HostRules.shouldBlockMainFrameNav("ads.other.invalid", target))
    }

    @Test
    fun ownHostMainFrameNavIsAllowed() {
        assertFalse(HostRules.shouldBlockMainFrameNav("vidbox.vc", target))
    }
}
