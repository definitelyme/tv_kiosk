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

    /**
     * How long a load may make *no* progress before it is called a failure.
     *
     * A stall window, not a total budget, and the difference is the whole point.
     * This was a 20s ceiling on the entire load, and the target measured 18.6s to
     * cross [SPLASH_DISMISS_PROGRESS] on this device — progress 79 at 14s, sitting
     * there for 4s, then 100. A page that healthy has no business showing "Could
     * not load", but it lost that race often enough to look like a connection
     * problem. Any forward movement now rearms the clock, so only a genuinely
     * stuck load fails.
     */
    const val LOAD_STALL_TIMEOUT_MS = 25_000L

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
     * Measured on the target device, not estimated: Chromium moves a fixed
     * 64 CSS px per wheel notch on Android and ignores the axis magnitude
     * entirely. Verified as scrollY 0 -> 256 -> 512 -> 768 -> 1024 across four
     * single presses, which is four notches each.
     *
     * Used only to assert the scroll ceiling in tests. Nothing reads it at
     * runtime, because Chromium owns the real number.
     */
    const val CSS_PX_PER_WHEEL_NOTCH = 64

    /**
     * Overshoot pixels that earn one wheel notch when the pointer is pushed past
     * an edge.
     *
     * Was 16, which made a single press 4 notches — 256 CSS px, or 47% of the
     * 540px viewport. At 32 a press is 2 notches, a comfortable quarter screen.
     */
    const val SCROLL_OVERSHOOT_PX_PER_NOTCH = 32f

    /**
     * Ceiling on notches per press. This one is load-bearing, not a comfort knob.
     *
     * Was 12, which is 768 CSS px — 1.42 viewports. Travelling more than one
     * viewport in a single event leaves *no* rastered tile on screen, so Chromium
     * must raster a whole fresh screenful and paints the page's base colour while
     * it does. On the target that colour is pure black, and frames took up to
     * 1.9 s. At 6 a held key moves 384 CSS px, keeping ~29% of the previous
     * screen and its tiles. Do not raise this past 8 (= 512 CSS px).
     */
    const val MAX_SCROLL_NOTCHES = 6

    /**
     * Cap on the pixel width of images fetched through the site's image proxy.
     *
     * The target requests TMDB `/t/p/original` assets — 3840x2160 — and paints
     * them at 960x540. See [com.definitelyme.tvkiosk.web.ImageRules] for the
     * measurements. 1280 is more detail than a 960 CSS px viewport can show and
     * cuts the page's decode demand by roughly three quarters.
     */
    const val MAX_IMAGE_WIDTH_PX = 1280

    /** Give up on a rewritten image quickly; a slow proxy must not stall the page. */
    const val IMAGE_FETCH_TIMEOUT_MS = 8_000

    /**
     * How often to throw away cached copies of the site's images.
     *
     * The cap in [com.definitelyme.tvkiosk.web.ImageRules] only applies to
     * requests that reach `shouldInterceptRequest`, and a service-worker cache
     * hit never does. The target's worker held 32 full-size images that kept
     * being served at 3840x2160 — 1016 MB of decode demand against a capped
     * 210 MB. Purging on a schedule bounds how long a stale entry can survive.
     *
     * Cost of a purge is one slower page load, so this trades a little bandwidth
     * for a guarantee. Twelve hours is well inside a normal viewing gap.
     */
    const val IMAGE_CACHE_PURGE_INTERVAL_MS = 12 * 60 * 60 * 1_000L

    /** How long the "hold OK" hint stays up after the first successful load. */
    const val HINT_VISIBLE_MS = 7_000L

    /**
     * Grace period before the navigation loader appears.
     *
     * The site's own progress indicator is a hairline bar at the very top of the
     * page — invisible from a sofa — so a multi-second navigation reads as a dead
     * press and gets rage-tapped. But most navigations are quick, and an overlay
     * that blinks on every press is worse than none. This is the line between the
     * two.
     */
    const val NAV_LOADER_SHOW_DELAY_MS = 300L

    /**
     * Hard ceiling on the navigation loader.
     *
     * Deliberately generous, because the thing it is waiting for is genuinely slow:
     * a card click on the target committed in 3.4s on one measurement and 38.8s on
     * another, on a device with memory to spare both times. A tight ceiling would
     * drop the overlay while the page is still coming and hand the viewer back the
     * stale screen that caused the rage-tapping.
     *
     * This is a backstop, not the escape hatch. BACK cancels at any moment and the
     * overlay says so, which is what makes a long ceiling safe: a press that
     * activated nothing at all costs one BACK, not a wait.
     */
    const val NAV_LOADER_TIMEOUT_MS = 25_000L

    /**
     * How long a cancelled navigation stays cancelled.
     *
     * `WebView.stopLoading()` does not abort a client-side route change, and the
     * target's card clicks are exactly that — measured, the page still arrived
     * after BACK was pressed. So the cancel is honoured when the commit lands
     * instead, and this bounds the wait: long enough to cover a slow commit,
     * short enough that it cannot hijack a page the viewer opens later.
     */
    const val NAV_CANCEL_GRACE_MS = 10_000L

    /**
     * How many pages the back/forward cache may hold.
     *
     * Enabling the cache took the repaint after one BACK from ~1.5s to under
     * 0.4s, but the default depth is shallow: go three or four titles deep and the
     * home page — the expensive one, 800 images and 4172px tall — has fallen out,
     * so the last BACK re-renders it from scratch. That is the press that still
     * felt broken.
     *
     * This is the memory knob. Each retained page keeps its DOM and JS heap alive
     * on a device with 1.94 GB total, so if pressure returns this is the first
     * number to lower.
     */
    const val BFCACHE_MAX_PAGES = 4

    /** Long enough that browsing at a human pace does not expire the way home. */
    const val BFCACHE_TIMEOUT_SECONDS = 600L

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
     * Only domains *observed* causing problems belong here. The target serves its
     * poster art through a third-party image proxy, so over-blocking strips the
     * page of every image it has.
     *
     * YouTube: every title page mounts two trailer iframes, each a full player
     * API instance pulling its own script bundle. Measured 6-16 s of iframe
     * churn after a click on a device with 4 slow cores. A kiosk exists to play
     * the title, not its trailer. Blocking the embed document is enough — its
     * subresources are never requested.
     */
    val BLOCKED_HOSTS: Set<String> = setOf(
        "www.youtube.com",
        "youtube.com",
        "www.youtube-nocookie.com",
    )
}
