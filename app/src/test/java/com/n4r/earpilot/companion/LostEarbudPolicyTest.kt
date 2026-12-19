package com.n4r.earpilot.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LostEarbudPolicyTest {
    @Test
    fun `reports the side that was outside the case`() {
        assertEquals(LostEarbudRisk.LEFT, risk(leftOutside = true))
        assertEquals(LostEarbudRisk.RIGHT, risk(rightOutside = true))
        assertEquals(LostEarbudRisk.BOTH, risk(leftOutside = true, rightOutside = true))
    }

    @Test
    fun `does not warn for a manual disconnect or bluetooth off`() {
        assertNull(risk(leftOutside = true, requested = true))
        assertNull(risk(leftOutside = true, bluetoothAvailable = false))
    }

    @Test
    fun `requires a ready to error transition and a known earbud outside the case`() {
        assertNull(risk(leftOutside = true, wasReady = false))
        assertNull(risk(leftOutside = true, failed = false))
        assertNull(risk())
    }

    private fun risk(
        leftOutside: Boolean = false,
        rightOutside: Boolean = false,
        requested: Boolean = false,
        bluetoothAvailable: Boolean = true,
        wasReady: Boolean = true,
        failed: Boolean = true,
    ) = lostEarbudRisk(
        enabled = true,
        wasReady = wasReady,
        connectionFailed = failed,
        disconnectWasRequested = requested,
        bluetoothAvailable = bluetoothAvailable,
        leftOutsideCase = leftOutside,
        rightOutsideCase = rightOutside,
    )
}
