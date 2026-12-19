package com.n4r.earpilot.companion

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FastDiscoveryPolicyTest {
    private val connected = HeadsetCompanionSnapshot(
        deviceName = "realme Buds Air 5 Pro",
        connected = true,
        leftBattery = CompanionBattery(80, false),
        rightBattery = CompanionBattery(70, false),
    )

    @Test
    fun `shows after a fresh connection with battery data`() {
        assertTrue(shouldShowFastDiscovery(true, true, true, connected, 120_000L, 0L))
    }

    @Test
    fun `does not show while disabled or without a pending connection`() {
        assertFalse(shouldShowFastDiscovery(true, false, true, connected, 120_000L, 0L))
        assertFalse(shouldShowFastDiscovery(false, true, true, connected, 120_000L, 0L))
    }

    @Test
    fun `does not use cached battery data before the connection refresh`() {
        assertFalse(shouldShowFastDiscovery(true, true, false, connected, 120_000L, 0L))
    }

    @Test
    fun `waits for battery data and respects the cooldown`() {
        assertFalse(
            shouldShowFastDiscovery(
                pending = true,
                enabled = true,
                freshBatteryData = true,
                snapshot = connected.copy(leftBattery = null, rightBattery = null),
                elapsedRealtimeMs = 120_000L,
                lastShownAtMs = 0L,
            ),
        )
        assertFalse(shouldShowFastDiscovery(true, true, true, connected, 90_000L, 60_000L))
    }
}
