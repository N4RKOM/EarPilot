package com.n4r.earpilot.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PersonalizationPresentationTest {
    @Test
    fun `playback time uses minute and zero padded second`() {
        assertEquals("0:00", formatPlaybackTime(0L))
        assertEquals("1:01", formatPlaybackTime(61_000L))
        assertEquals("60:00", formatPlaybackTime(3_600_000L))
    }
}
