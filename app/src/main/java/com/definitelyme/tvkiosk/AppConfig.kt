package com.definitelyme.tvkiosk

import com.definitelyme.tvkiosk.input.Mode

/**
 * Every tunable value in the app, and the only place the target site is named.
 *
 * Keeping the host here rather than sprinkling it through the WebView layer is
 * what makes repointing the kiosk a one-line change instead of a grep.
 */
object AppConfig {

    const val HOST = "vidbox.vc"
    const val TARGET_URL = "https://$HOST/home"

    /**
     * Desktop UA so the site serves its horizontal-carousel layout rather than
     * the mobile single-column one. Horizontal rows map onto a D-pad; a vertical
     * list wastes the layout that suits a 10-foot screen. Pinned deliberately:
     * it does not track the device's real WebView and does not need to.
     */
    const val DESKTOP_UA: String =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    const val BACK_DOUBLE_TAP_WINDOW_MS = 2_000L
    const val LOAD_TIMEOUT_MS = 20_000L

    /**
     * Splash dismisses on progress, not onPageFinished: the target is a Next.js
     * app that fires "finished" late, which would leave a spinner sitting over a
     * page that is already usable.
     */
    const val SPLASH_DISMISS_PROGRESS = 80

    /**
     * CURSOR, not FOCUS.
     *
     * Chromium's spatial navigation is the better model on a page built for a
     * remote, but this one is not: every poster in every carousel is focusable,
     * including the off-screen ones, so walking a row costs a dozen presses.
     * A pointer sidesteps the site's DOM order entirely, and it is the only
     * thing that can reach the play overlay inside the player's cross-origin
     * iframe. Hold OK to switch to FOCUS when spatial nav is the faster route.
     */
    val START_MODE = Mode.CURSOR

    /**
     * Tuned for 1920x1080 at density 2.0, where 1dp is 2px. The base step is
     * what a single deliberate press moves; the ramp is what a held D-pad
     * reaches, and it has to cross 1920px in about a second or aiming feels
     * broken.
     */
    const val CURSOR_STEP_BASE_DP = 32f
    const val CURSOR_STEP_ACCEL_DP = 12f
    const val CURSOR_STEP_MAX_DP = 160f

    /**
     * Overshoot pixels that earn one wheel notch when the pointer is pushed past
     * an edge. A notch is a fixed ~40 CSS px in Chromium, so at 16 a single
     * press travels roughly a third of the viewport.
     */
    const val SCROLL_OVERSHOOT_PX_PER_NOTCH = 16f

    /** Ceiling on notches per press, so a held D-pad accelerates but stays readable. */
    const val MAX_SCROLL_NOTCHES = 12

    /** How long the "hold OK" hint stays up after the first successful load. */
    const val HINT_VISIBLE_MS = 7_000L

    /**
     * Deliberately longer than ViewConfiguration's 500ms.
     *
     * Getting this wrong is not a small error: a press misread as a long one
     * silently swaps the entire input mode, so the next OK does something the
     * viewer did not ask for. A firm hold should be required.
     */
    const val LONG_PRESS_MS = 700L

    const val MAX_RECOVERIES = 3
    const val RECOVERY_WINDOW_MS = 60_000L

    /**
     * Ships empty and should stay that way unless a domain is *observed* causing
     * problems. The target serves its poster art through a third-party image
     * proxy, so over-blocking strips the page of every image it has.
     */
    val BLOCKED_HOSTS: Set<String> = emptySet()
}
