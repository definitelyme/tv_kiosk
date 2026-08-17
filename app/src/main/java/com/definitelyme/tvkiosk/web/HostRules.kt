package com.definitelyme.tvkiosk.web

object HostRules {

    /**
     * Exact match or a true subdomain.
     *
     * A bare `host.endsWith(target)` would wrongly accept "evilvidbox.vc" for
     * target "vidbox.vc", letting a lookalike domain take over the main frame.
     * The leading dot is what makes this safe.
     */
    fun isOwnHost(host: String, target: String): Boolean =
        host == target || host.endsWith(".$target")

    /**
     * Only top-level navigations are confined. Subframes must load freely — the
     * video player lives in a cross-origin iframe on a different host, and
     * blocking it would disable playback.
     */
    fun shouldBlockMainFrameNav(host: String, target: String): Boolean =
        !isOwnHost(host, target)
}
