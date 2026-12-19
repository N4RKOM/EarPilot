package com.n4r.earpilot.ui

import com.n4r.earpilot.protocol.CustomEqProfile
import com.n4r.earpilot.protocol.TlHeadsetState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SoundSettingsLogicTest {
    @Test
    fun `vertical slider maps top to max, middle to zero and bottom to min`() {
        assertEquals(6, eqGainAt(y = 0f, height = 120f, min = -6, max = 6))
        assertEquals(0, eqGainAt(y = 60f, height = 120f, min = -6, max = 6))
        assertEquals(-6, eqGainAt(y = 120f, height = 120f, min = -6, max = 6))
        // Touches outside the track clamp to the range.
        assertEquals(6, eqGainAt(y = -40f, height = 120f, min = -6, max = 6))
        assertEquals(-6, eqGainAt(y = 400f, height = 120f, min = -6, max = 6))
    }

    @Test
    fun `gain labels use a real minus sign and no sign for zero`() {
        assertEquals("+3", formatEqGain(3))
        assertEquals("0", formatEqGain(0))
        assertEquals("−2", formatEqGain(-2))
    }

    @Test
    fun `hearing chart picks the nearest of evenly spread bands`() {
        assertEquals(0, hearingBandAt(x = 0f, width = 500f, count = 6))
        assertEquals(2, hearingBandAt(x = 210f, width = 500f, count = 6))
        assertEquals(5, hearingBandAt(x = 600f, width = 500f, count = 6))
    }

    @Test
    fun `a reported preset wins over a stale selected custom profile`() {
        val custom = CustomEqProfile(
            selected = true,
            minValue = -6,
            maxValue = 6,
            eqId = 3,
            name = "Custom 1",
            frequencies = CustomEqProfile.DEFAULT_FREQUENCIES,
            gains = List(6) { 0 },
        )
        // Raw 0..3 are the presets; the headset reports anything else while a custom profile is active.
        assertNull(TlHeadsetState(eqPresetRawValue = 1, customEqProfiles = listOf(custom)).activeCustomEq())
        assertEquals(custom, TlHeadsetState(eqPresetRawValue = 9, customEqProfiles = listOf(custom)).activeCustomEq())
    }
}
