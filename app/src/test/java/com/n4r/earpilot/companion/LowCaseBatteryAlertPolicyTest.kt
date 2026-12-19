package com.n4r.earpilot.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LowCaseBatteryAlertPolicyTest {
    private fun snapshot(level: Int, charging: Boolean = false) = HeadsetCompanionSnapshot(
        deviceName = "realme Buds Air 5 Pro",
        deviceAddress = "AA:BB:CC:DD:EE:FF",
        connected = true,
        caseBattery = CompanionBattery(level, charging),
    )

    @Test
    fun `alerts once when case is at or below thirty percent`() {
        val first = updateLowCaseBatteryAlert(LowCaseBatteryAlertState(), snapshot(30))
        val repeated = updateLowCaseBatteryAlert(first.state, snapshot(20))

        assertEquals(LowCaseBatteryAlertDecision.SHOW, first.decision)
        assertFalse(first.state.armed)
        assertEquals(LowCaseBatteryAlertDecision.NONE, repeated.decision)
    }

    @Test
    fun `charging or recovery rearms the warning`() {
        val alerted = updateLowCaseBatteryAlert(LowCaseBatteryAlertState(), snapshot(20))
        val charging = updateLowCaseBatteryAlert(alerted.state, snapshot(20, charging = true))
        val lowAgain = updateLowCaseBatteryAlert(charging.state, snapshot(15))

        assertEquals(LowCaseBatteryAlertDecision.DISMISS, charging.decision)
        assertTrue(charging.state.armed)
        assertEquals(LowCaseBatteryAlertDecision.SHOW, lowAgain.decision)
    }

    @Test
    fun `unavailable zero does not create a false warning`() {
        val update = updateLowCaseBatteryAlert(LowCaseBatteryAlertState(), snapshot(0))

        assertEquals(LowCaseBatteryAlertDecision.NONE, update.decision)
        assertTrue(update.state.armed)
    }
}
