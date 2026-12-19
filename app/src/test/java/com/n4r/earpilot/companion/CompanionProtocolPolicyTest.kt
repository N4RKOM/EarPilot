package com.n4r.earpilot.companion

import com.n4r.earpilot.protocol.AirohaHeadsetState
import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.AncCycle
import com.n4r.earpilot.protocol.BatteryState
import com.n4r.earpilot.protocol.EarbudPlacement
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.WearState
import com.n4r.earpilot.protocol.WmHeadsetState
import com.n4r.earpilot.protocol.WmNoiseMode
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.transport.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CompanionProtocolPolicyTest {
    @Test
    fun `TL snapshot preserves charging ANC and wear state`() {
        val snapshot = companionProtocolSnapshot(
            family = ProtocolFamily.TL_OPPO_V1,
            tl = TlHeadsetState(
                leftBattery = BatteryState(80, true),
                rightBattery = BatteryState(70, false),
                ancRawValue = AncMode.TRANSPARENCY.rawValue,
                ancCycleRawValue = AncCycle.ALL.rawValue,
                leftWear = WearState(inBox = false, inEar = true, needsSafeVolumeReminder = false),
                rightWear = WearState(inBox = true, inEar = false, needsSafeVolumeReminder = false),
            ),
            wm = WmHeadsetState(),
            airoha = AirohaHeadsetState(),
        )

        assertEquals(CompanionBattery(80, true), snapshot.left)
        assertEquals(AncMode.TRANSPARENCY, snapshot.ancMode)
        assertEquals(AncCycle.ALL, snapshot.ancCycle)
        assertEquals(EarbudPlacement.IN_EAR, snapshot.leftPlacement)
        assertEquals(EarbudPlacement.IN_CASE, snapshot.rightPlacement)
        // Air 5 Pro reports no charging flag for earbuds: one in the case below 100% charges.
        assertEquals(CompanionBattery(70, true), snapshot.right)
    }

    @Test
    fun `WM snapshot maps batteries and noise mode`() {
        val snapshot = companionProtocolSnapshot(
            family = ProtocolFamily.WM_SIMPLE_SPP,
            tl = TlHeadsetState(),
            wm = WmHeadsetState(
                leftBattery = 55,
                leftCharging = true,
                noiseMode = WmNoiseMode.NOISE_CANCELLATION,
                ancCycleMask = 0x06,
            ),
            airoha = AirohaHeadsetState(),
        )

        assertEquals(CompanionBattery(55, true), snapshot.left)
        assertEquals(AncMode.NOISE_CANCELLATION, snapshot.ancMode)
        assertEquals(AncCycle.NOISE_CANCELLATION_TRANSPARENCY, snapshot.ancCycle)
        assertNull(snapshot.right)
    }

    @Test
    fun `WM ANC masks map to the same cycles used by TL`() {
        assertEquals(AncCycle.ALL, wmAncCycle(0x07))
        assertEquals(AncCycle.TRANSPARENCY_OFF, wmAncCycle(0x03))
        assertEquals(AncCycle.NOISE_CANCELLATION_TRANSPARENCY, wmAncCycle(0x06))
        assertEquals(AncCycle.NOISE_CANCELLATION_OFF, wmAncCycle(0x05))
        assertNull(wmAncCycle(null))
    }

    @Test
    fun `Airoha snapshot respects agent channel orientation`() {
        val snapshot = companionProtocolSnapshot(
            family = ProtocolFamily.LD_AIROHA_RACE,
            tl = TlHeadsetState(),
            wm = WmHeadsetState(),
            airoha = AirohaHeadsetState(
                agentBattery = 91,
                partnerBattery = 73,
                agentIsRight = true,
            ),
        )

        assertEquals(CompanionBattery(73, false), snapshot.left)
        assertEquals(CompanionBattery(91, false), snapshot.right)
    }

    @Test
    fun `battery refresh requires a ready protocol session`() {
        assertEquals(
            BatteryRefreshAction.NONE,
            batteryRefreshAction(
                ProtocolFamily.TL_OPPO_V1,
                tlDetected = false,
                wmAuthenticated = false,
                mode = TransportMode.STANDARD_SPP,
            ),
        )
        assertEquals(
            BatteryRefreshAction.REQUEST_TL_BATTERY,
            batteryRefreshAction(
                ProtocolFamily.TL_OPPO_V1,
                tlDetected = true,
                wmAuthenticated = false,
                mode = TransportMode.STANDARD_SPP,
            ),
        )
        assertEquals(
            BatteryRefreshAction.REQUEST_WM_SETTINGS,
            batteryRefreshAction(
                ProtocolFamily.WM_SIMPLE_SPP,
                tlDetected = false,
                wmAuthenticated = true,
                mode = TransportMode.STANDARD_SPP,
            ),
        )
        assertEquals(
            BatteryRefreshAction.REQUEST_AIROHA_OVERVIEW,
            batteryRefreshAction(
                ProtocolFamily.LD_AIROHA_RACE,
                tlDetected = false,
                wmAuthenticated = false,
                mode = TransportMode.AIROHA_SPP,
            ),
        )
    }

    @Test
    fun `ANC routing is explicit and WM mapping is total`() {
        assertEquals(AncCommandTarget.TL, ancCommandTarget(ProtocolFamily.TL_OPPO_V1))
        assertEquals(AncCommandTarget.WM, ancCommandTarget(ProtocolFamily.WM_SIMPLE_SPP))
        assertEquals(AncCommandTarget.UNSUPPORTED, ancCommandTarget(ProtocolFamily.LD_AIROHA_RACE))
        assertEquals(WmNoiseMode.NOISE_CANCELLATION, AncMode.NOISE_CANCELLATION.toWmNoiseMode())
        assertEquals(WmNoiseMode.OFF, AncMode.OFF.toWmNoiseMode())
        assertEquals(WmNoiseMode.TRANSPARENCY, AncMode.TRANSPARENCY.toWmNoiseMode())
    }
}
