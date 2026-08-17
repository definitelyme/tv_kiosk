package com.definitelyme.tvkiosk.web

import com.definitelyme.tvkiosk.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollRulesTest {

    private fun notches(overshootPx: Float) = ScrollRules.notches(
        overshootPx = overshootPx,
        pxPerNotch = AppConfig.SCROLL_OVERSHOOT_PX_PER_NOTCH,
        maxNotches = AppConfig.MAX_SCROLL_NOTCHES,
    )

    @Test
    fun anyOvershootEarnsAtLeastOneNotch() {
        assertEquals(1, notches(1f))
        assertEquals(1, notches(0.1f))
    }

    @Test
    fun overshootIsRoundedToTheNearestNotch() {
        assertEquals(2, ScrollRules.notches(64f, pxPerNotch = 32f, maxNotches = 12))
        assertEquals(3, ScrollRules.notches(88f, pxPerNotch = 32f, maxNotches = 12))
    }

    @Test
    fun notchesAreCapped() {
        assertEquals(6, ScrollRules.notches(10_000f, pxPerNotch = 32f, maxNotches = 6))
    }

    @Test
    fun negativeOvershootIsTreatedByMagnitude() {
        assertEquals(2, ScrollRules.notches(-64f, pxPerNotch = 32f, maxNotches = 12))
    }

    /**
     * The blackout guard, and the reason this class exists.
     *
     * A scroll that travels a whole viewport in one event leaves no rastered
     * tile on screen, so Chromium has to raster a fresh screenful and paints the
     * page's base colour — pure black on the target — until it can. Measured at
     * up to 1.9 s per frame. Every scroll must leave some of the previous screen
     * behind, so the hard ceiling is one viewport.
     */
    @Test
    fun aFullRampScrollNeverTravelsAWholeViewport() {
        val cssPx = notches(Float.MAX_VALUE) * AppConfig.CSS_PX_PER_WHEEL_NOTCH
        assertTrue(
            "a held key scrolls $cssPx CSS px, which must stay under the " +
                "${VIEWPORT_CSS_PX}px viewport or the screen blanks",
            cssPx < VIEWPORT_CSS_PX,
        )
    }

    // A single deliberate press should move a readable fraction of the screen,
    // not half of it. The base cursor step is what overshoots at an edge.
    @Test
    fun aSinglePressScrollsWellUnderHalfAViewport() {
        val singlePressOvershoot = AppConfig.CURSOR_STEP_BASE_DP * DENSITY
        val cssPx = notches(singlePressOvershoot) * AppConfig.CSS_PX_PER_WHEEL_NOTCH
        assertTrue(
            "a single press scrolls $cssPx CSS px, expected under half of " +
                "${VIEWPORT_CSS_PX}px",
            cssPx < VIEWPORT_CSS_PX / 2,
        )
    }

    private companion object {
        /** 1920x1080 at density 2.0 gives a 960x540 CSS viewport. Confirmed on device. */
        const val VIEWPORT_CSS_PX = 540
        const val DENSITY = 2.0f
    }
}
