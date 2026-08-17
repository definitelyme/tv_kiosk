package com.definitelyme.tvkiosk.web

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Turns pointer overshoot into a count of wheel notches.
 *
 * This is a policy, not a detail, which is why it lives here rather than inline
 * in [WebViewHost]: Chromium moves a fixed distance per wheel notch on Android
 * and ignores the axis magnitude, so the only lever on scroll distance is how
 * many events get dispatched. Getting the ceiling wrong blanks the screen — see
 * `ScrollRulesTest.aFullRampScrollNeverTravelsAWholeViewport`.
 */
object ScrollRules {

    /**
     * @param overshootPx how far the pointer was pushed past the edge, in device px
     * @param pxPerNotch overshoot that earns one notch
     * @param maxNotches ceiling, so a held D-pad accelerates but keeps tile overlap
     */
    fun notches(overshootPx: Float, pxPerNotch: Float, maxNotches: Int): Int {
        if (pxPerNotch <= 0f) return 1
        val raw = (abs(overshootPx) / pxPerNotch).roundToInt()
        return raw.coerceIn(1, maxNotches)
    }
}
