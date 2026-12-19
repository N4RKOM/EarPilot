package com.n4r.earpilot.companion

import com.n4r.earpilot.protocol.AncCycle
import com.n4r.earpilot.protocol.AncMode
import org.junit.Assert.assertEquals
import org.junit.Test

class AncQuickTileServiceTest {
    @Test
    fun `hold switch separates off from the all modes cycle`() {
        val cycle = AncCycle.ALL

        assertEquals(AncMode.TRANSPARENCY, nextAncMode(AncMode.NOISE_CANCELLATION, cycle, true))
        assertEquals(AncMode.NOISE_CANCELLATION, nextAncMode(AncMode.TRANSPARENCY, cycle, true))
        assertEquals(AncMode.NOISE_CANCELLATION, nextAncMode(AncMode.OFF, cycle, true))
        assertEquals(AncMode.OFF, longPressAncTarget(AncMode.TRANSPARENCY, cycle, true))
        assertEquals(null, longPressAncTarget(AncMode.OFF, cycle, true))
    }

    @Test
    fun `tap follows every headset touch and hold cycle`() {
        assertEquals(
            AncMode.OFF,
            nextAncMode(AncMode.TRANSPARENCY, AncCycle.ALL, false),
        )
        assertEquals(
            AncMode.OFF,
            nextAncMode(AncMode.TRANSPARENCY, AncCycle.TRANSPARENCY_OFF, false),
        )
        assertEquals(
            AncMode.NOISE_CANCELLATION,
            nextAncMode(AncMode.TRANSPARENCY, AncCycle.NOISE_CANCELLATION_TRANSPARENCY, false),
        )
        assertEquals(
            AncMode.OFF,
            nextAncMode(AncMode.NOISE_CANCELLATION, AncCycle.NOISE_CANCELLATION_OFF, false),
        )
    }

    @Test
    fun `hold switch is inactive unless headset cycle contains all modes`() {
        assertEquals(false, quickTileHoldAvailable(AncCycle.NOISE_CANCELLATION_TRANSPARENCY))
        assertEquals(null, longPressAncTarget(AncMode.NOISE_CANCELLATION, AncCycle.NOISE_CANCELLATION_OFF, true))
        assertEquals(
            AncMode.TRANSPARENCY,
            nextAncMode(AncMode.NOISE_CANCELLATION, AncCycle.NOISE_CANCELLATION_TRANSPARENCY, true),
        )
        assertEquals(true, quickTileHoldAvailable(AncCycle.ALL))
    }

    @Test
    fun `quick tile has a distinct icon and active state for each mode`() {
        val anc = ancTilePresentation(true, AncMode.NOISE_CANCELLATION)
        val transparency = ancTilePresentation(true, AncMode.TRANSPARENCY)
        val off = ancTilePresentation(true, AncMode.OFF)

        assertEquals(AncTileActivity.ACTIVE, anc.activity)
        assertEquals(AncTileIcon.NOISE_CANCELLATION, anc.icon)
        assertEquals(AncTileActivity.ACTIVE, transparency.activity)
        assertEquals(AncTileIcon.TRANSPARENCY, transparency.icon)
        assertEquals(AncTileActivity.INACTIVE, off.activity)
        assertEquals(AncTileIcon.OFF, off.icon)
    }

    @Test
    fun `disconnected quick tile remains actionable for recovery`() {
        assertEquals(
            AncTileActivity.INACTIVE,
            ancTilePresentation(false, AncMode.NOISE_CANCELLATION).activity,
        )
    }

    @Test
    fun `pending tile command keeps confirmed mode and icon until headset reply`() {
        val current = HeadsetCompanionSnapshot(
            connected = true,
            ancMode = AncMode.NOISE_CANCELLATION,
        )

        val pending = pendingAncModeSnapshot(current, AncMode.TRANSPARENCY)

        assertEquals(AncMode.NOISE_CANCELLATION, pending.ancMode)
        assertEquals(CompanionMessage.switching(AncMode.TRANSPARENCY), pending.operationMessage)
        assertEquals(
            AncTileIcon.NOISE_CANCELLATION,
            ancTilePresentation(pending.connected, pending.ancMode).icon,
        )
    }
}
