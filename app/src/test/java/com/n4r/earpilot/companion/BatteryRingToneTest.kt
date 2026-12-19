package com.n4r.earpilot.companion

import org.junit.Assert.assertEquals
import org.junit.Test

class BatteryRingToneTest {
    @Test
    fun `level thresholds separate normal, low and critical rings`() {
        assertEquals(BatteryRingTone.NORMAL, batteryRingTone(level = 21, charging = false))
        assertEquals(BatteryRingTone.LOW, batteryRingTone(level = 20, charging = false))
        assertEquals(BatteryRingTone.LOW, batteryRingTone(level = 11, charging = false))
        assertEquals(BatteryRingTone.CRITICAL, batteryRingTone(level = 10, charging = false))
        assertEquals(BatteryRingTone.CRITICAL, batteryRingTone(level = 0, charging = false))
    }

    @Test
    fun `only low and critical rings carry the warning badge`() {
        assertEquals(
            listOf(false, true, true, false),
            listOf(BatteryRingTone.NORMAL, BatteryRingTone.LOW, BatteryRingTone.CRITICAL, BatteryRingTone.CHARGING)
                .map(BatteryRingTone::showsWarning),
        )
    }

    @Test
    fun `charging overrides a low level`() {
        assertEquals(BatteryRingTone.CHARGING, batteryRingTone(level = 5, charging = true))
        assertEquals(BatteryRingTone.CHARGING, batteryRingTone(level = 100, charging = true))
    }

    @Test
    fun `percent text never carries the charging emoji`() {
        assertEquals("70%", CompanionBattery(level = 70, charging = true).percentText)
        assertEquals("100%", CompanionBattery(level = 140, charging = false).percentText)
    }
}
