package com.n4r.earpilot.artwork

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkDownloadPolicyTest {
    @Test
    fun `disabled consent blocks network even when forced`() {
        assertFalse(
            shouldUseArtworkNetwork(
                downloadEnabled = false,
                force = true,
                cacheFresh = false,
                retryRecentlyAttempted = false,
            ),
        )
    }

    @Test
    fun `enabled consent downloads only when cache and retry policy allow it`() {
        assertTrue(
            shouldUseArtworkNetwork(
                downloadEnabled = true,
                force = false,
                cacheFresh = false,
                retryRecentlyAttempted = false,
            ),
        )
        assertFalse(
            shouldUseArtworkNetwork(
                downloadEnabled = true,
                force = false,
                cacheFresh = true,
                retryRecentlyAttempted = false,
            ),
        )
        assertFalse(
            shouldUseArtworkNetwork(
                downloadEnabled = true,
                force = false,
                cacheFresh = false,
                retryRecentlyAttempted = true,
            ),
        )
    }

    @Test
    fun `cached artwork is reused unless another colour is wanted`() {
        // No colour known yet: keep whatever is cached.
        assertTrue(artworkMatchesColor(cachedColorId = 2, cachedRequestedColorId = null, wantedColorId = null))
        // Downloaded for exactly this colour, or the server only had a different one for it.
        assertTrue(artworkMatchesColor(cachedColorId = 3, cachedRequestedColorId = 3, wantedColorId = 3))
        assertTrue(artworkMatchesColor(cachedColorId = 2, cachedRequestedColorId = 9, wantedColorId = 9))
        // The default black set was cached before the headset reported its colour.
        assertFalse(artworkMatchesColor(cachedColorId = 2, cachedRequestedColorId = null, wantedColorId = 3))
    }
}
