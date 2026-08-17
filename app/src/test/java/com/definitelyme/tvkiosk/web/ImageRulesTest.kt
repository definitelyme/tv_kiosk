package com.definitelyme.tvkiosk.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageRulesTest {

    private val cap = 1280

    private fun capped(url: String) = ImageRules.cappedImageUrl(url, cap)

    /**
     * The measured problem: /home carries 34 images at 3840x2160 that the page
     * paints at 960x540, costing 31.6 MB each once decoded.
     */
    @Test
    fun proxiedOriginalIsCapped() {
        val url = "https://wsrv.nl/?url=https%3A%2F%2Fimage.tmdb.org%2Ft%2Fp%2Foriginal%2Fabc.jpg"
        val result = capped(url)
        assertEquals("$url&w=$cap&we", result)
    }

    // The site asked for a size already; second-guessing it risks upscaling a
    // thumbnail or breaking an intentionally small asset.
    @Test
    fun requestThatAlreadyCarriesAWidthIsLeftAlone() {
        assertNull(capped("https://wsrv.nl/?url=https%3A%2F%2Fx.invalid%2Fa.jpg&w=300"))
        assertNull(capped("https://wsrv.nl/?w=300&url=https%3A%2F%2Fx.invalid%2Fa.jpg"))
        assertNull(capped("https://wsrv.nl/?url=https%3A%2F%2Fx.invalid%2Fa.jpg&width=300"))
    }

    /**
     * The regression this class already caused once.
     *
     * `w=` alone *enlarges* anything smaller than the cap. Measured against the
     * live proxy: a 299x117 poster went to 1280x501, 18 KB to 111 KB, 0.5 MB to
     * 9.8 MB decoded — and the page's total decode demand rose to 1.9 GB, worse
     * than the 1.24 GB the cap was added to fix. Only `we` prevents it.
     */
    @Test
    fun rewriteAlwaysCarriesTheWithoutEnlargementFlag() {
        val result = capped("https://wsrv.nl/?url=https%3A%2F%2Fx.invalid%2Fsmall.jpg")
        assertNotNull(result)
        assertTrue(
            "a width cap without &we enlarges small images: $result",
            result!!.split('&').contains("we"),
        )
    }

    @Test
    fun nonProxyHostsAreLeftAlone() {
        assertNull(capped("https://image.tmdb.org/t/p/original/abc.jpg"))
        assertNull(capped("https://vidbox.vc/logo.png"))
    }

    // The same trap HostRules exists for: a bare contains/endsWith would hand a
    // lookalike domain our rewritten request.
    @Test
    fun lookalikeProxyHostsAreLeftAlone() {
        assertNull(capped("https://wsrv.nl.evil.invalid/?url=https%3A%2F%2Fx.invalid%2Fa.jpg"))
        assertNull(capped("https://notwsrv.nl/?url=https%3A%2F%2Fx.invalid%2Fa.jpg"))
        assertNull(capped("https://evilwsrv.nl/?url=https%3A%2F%2Fx.invalid%2Fa.jpg"))
    }

    @Test
    fun hostMatchIsCaseInsensitive() {
        val url = "https://WSRV.NL/?url=https%3A%2F%2Fx.invalid%2Fa.jpg"
        assertEquals("$url&w=$cap&we", capped(url))
    }

    // Without a query there is no url= to resize, so there is nothing to do.
    @Test
    fun proxyRequestWithoutAQueryIsLeftAlone() {
        assertNull(capped("https://wsrv.nl/"))
        assertNull(capped("https://wsrv.nl"))
    }

    @Test
    fun malformedUrlIsLeftAloneRatherThanThrowing() {
        assertNull(capped("not a url at all"))
        assertNull(capped(""))
        assertNull(capped("http://"))
    }

    @Test
    fun nonPositiveCapDisablesRewriting() {
        val url = "https://wsrv.nl/?url=https%3A%2F%2Fx.invalid%2Fa.jpg"
        assertNull(ImageRules.cappedImageUrl(url, 0))
        assertNull(ImageRules.cappedImageUrl(url, -1))
    }
}
