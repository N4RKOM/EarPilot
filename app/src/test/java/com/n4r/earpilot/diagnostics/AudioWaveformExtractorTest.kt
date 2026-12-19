package com.n4r.earpilot.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioWaveformExtractorTest {
    @Test
    fun `waveform peaks stay normalized and preserve quiet detail`() {
        val waveform = normalizeWaveformPeaks(floatArrayOf(0f, 0.25f, 1f, 0f))

        assertEquals(4, waveform.size)
        assertEquals(1f, waveform.maxOrNull() ?: 0f, 0.0001f)
        assertTrue(waveform.all { it in 0.08f..1f })
        assertTrue(waveform[1] > 0.08f)
    }

    @Test
    fun `silent waveform still has a visible minimum`() {
        val waveform = normalizeWaveformPeaks(FloatArray(3))

        assertEquals(listOf(0.08f, 0.08f, 0.08f), waveform)
    }
}
