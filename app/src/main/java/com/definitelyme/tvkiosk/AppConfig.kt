package com.definitelyme.tvkiosk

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

    const val CURSOR_STEP_BASE_DP = 24f
    const val CURSOR_STEP_ACCEL_DP = 6f
    const val CURSOR_STEP_MAX_DP = 90f

    const val MAX_RECOVERIES = 3
    const val RECOVERY_WINDOW_MS = 60_000L

    /**
     * Ships empty and should stay that way unless a domain is *observed* causing
     * problems. The target serves its poster art through a third-party image
     * proxy, so over-blocking strips the page of every image it has.
     */
    val BLOCKED_HOSTS: Set<String> = emptySet()
}
