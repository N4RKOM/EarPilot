package com.n4r.earpilot.companion

import com.n4r.earpilot.protocol.AncMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class HeadsetCompanionSnapshotTest {
    @Test
    fun `cache is retained for the same device regardless of address case`() {
        val cached = HeadsetCompanionSnapshot(
            deviceName = "Buds",
            deviceAddress = "AA:BB:CC:DD:EE:FF",
            leftBattery = CompanionBattery(78, false),
            ancMode = AncMode.NOISE_CANCELLATION,
        )

        assertEquals(cached, cached.forDevice("aa:bb:cc:dd:ee:ff"))
    }

    @Test
    fun `cache is cleared when remembered device changes`() {
        val cached = HeadsetCompanionSnapshot(
            deviceName = "Old Buds",
            deviceAddress = "AA:BB:CC:DD:EE:FF",
            connected = true,
            leftBattery = CompanionBattery(78, false),
            ancMode = AncMode.NOISE_CANCELLATION,
        )

        val scoped = cached.forDevice("11:22:33:44:55:66")

        assertEquals("11:22:33:44:55:66", scoped.deviceAddress)
        assertEquals("RLME Connect", scoped.deviceName)
        assertFalse(scoped.connected)
        assertNull(scoped.leftBattery)
        assertNull(scoped.ancMode)
    }

    @Test
    fun `legacy unscoped cache is rejected for a remembered device`() {
        val legacy = HeadsetCompanionSnapshot(
            leftBattery = CompanionBattery(64, false),
            ancMode = AncMode.TRANSPARENCY,
        )

        val scoped = legacy.forDevice("AA:BB:CC:DD:EE:FF")

        assertEquals("AA:BB:CC:DD:EE:FF", scoped.deviceAddress)
        assertNull(scoped.leftBattery)
        assertNull(scoped.ancMode)
    }

    @Test
    fun `zero case battery is omitted from companion surfaces`() {
        val snapshot = HeadsetCompanionSnapshot(
            leftBattery = CompanionBattery(84, false),
            rightBattery = CompanionBattery(91, false),
            caseBattery = CompanionBattery(0, false),
        )

        assertFalse(snapshot.shouldShowCaseBattery)
    }

    @Test
    fun `unavailable zero keeps the last known case battery`() {
        val previous = CompanionBattery(28, false)

        assertEquals(
            previous,
            retainLastKnownCaseBattery(CompanionBattery(0, false), previous),
        )
        assertEquals(
            CompanionBattery(42, false),
            retainLastKnownCaseBattery(CompanionBattery(42, false), previous),
        )
    }

    @Test
    fun `notification is shown only while headset is connected`() {
        assertFalse(HeadsetCompanionSnapshot(connected = false).shouldShowNotification)
        assertEquals(true, HeadsetCompanionSnapshot(connected = true).shouldShowNotification)
    }
}
