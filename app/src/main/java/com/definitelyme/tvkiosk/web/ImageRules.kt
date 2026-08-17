package com.definitelyme.tvkiosk.web

import java.net.URI

/**
 * Width-caps images the target pulls through its image proxy.
 *
 * Measured on the device: `/home` mounts 800 `<img>` elements, 34 of them
 * 3840x2160 originals fetched through `wsrv.nl` and painted at 960x540. Each
 * costs 31.6 MB once decoded to RGBA, and the page's total decode demand came to
 * roughly 1.24 GB against 1.94 GB of device RAM. Chromium's image cache cannot
 * hold that, so it evicts and re-decodes constantly; scrolling into a region
 * whose tiles were dropped shows the page's base colour — pure black here —
 * until a 4K JPEG finishes decoding again. Capping the width cuts the demand by
 * about three quarters.
 *
 * Kept free of Android imports so the rule is unit-testable on the JVM, in the
 * same spirit as [HostRules].
 */
object ImageRules {

    private const val PROXY_HOST = "wsrv.nl"

    /**
     * Returns a width-capped variant of [url], or null to leave the request alone.
     *
     * Null covers everything that must not be touched: other hosts, lookalike
     * hosts, malformed URLs, and requests where the site already specified a
     * width — second-guessing an explicit size risks breaking an asset that is
     * deliberately small.
     */
    fun cappedImageUrl(url: String, maxWidth: Int): String? {
        if (maxWidth <= 0) return null

        // Exact host match, never endsWith: "wsrv.nl.evil.invalid" must not be
        // handed a request we rewrote.
        val host = runCatching { URI(url).host }.getOrNull()?.lowercase() ?: return null
        if (host != PROXY_HOST) return null

        val query = url.substringAfter('?', "")
        if (query.isEmpty()) return null
        if (hasExplicitWidth(query)) return null

        // `we` is without-enlargement and is NOT optional. Measured: `w=1280`
        // alone *enlarges* a 299px poster to 1280px, taking it from 18 KB to
        // 111 KB and from 0.5 MB to 9.8 MB decoded. Capping without it made the
        // page's total decode demand worse than leaving it alone — 1.9 GB against
        // the original 1.24 GB. Removing this flag re-breaks the thing this
        // whole class exists to fix.
        return "$url&w=$maxWidth&we"
    }

    private fun hasExplicitWidth(query: String): Boolean =
        query.split('&').any { it.startsWith("w=") || it.startsWith("width=") }
}
