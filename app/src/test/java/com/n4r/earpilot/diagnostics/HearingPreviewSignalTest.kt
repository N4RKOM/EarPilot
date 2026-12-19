package com.n4r.earpilot.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HearingPreviewSignalTest {
    @Test
    fun `generated loop is stereo moderate and contains broadband audio`() {
        val samples = HearingPreviewSignal.createLoop()

        assertEquals(HearingPreviewSignal.SAMPLE_RATE * 6 * HearingPreviewSignal.CHANNEL_COUNT, samples.size)
        assertTrue(samples.any { it.toInt() != 0 })
        assertTrue(samples.maxOf { kotlin.math.abs(it.toInt()) } <= (Short.MAX_VALUE * 0.32).toInt() + 1)
        val distinctStereoFrame = (samples.indices step HearingPreviewSignal.CHANNEL_COUNT).first { index ->
            samples[index] != samples[index + 1]
        }
        assertNotEquals(samples[distinctStereoFrame], samples[distinctStereoFrame + 1])
    }
}
