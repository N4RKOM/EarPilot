package com.n4r.earpilot.companion

import com.n4r.earpilot.protocol.AncMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionMessageTest {
    @Test
    fun `codes keep the mode and attempt they carry`() {
        assertEquals(AncMode.TRANSPARENCY, CompanionMessage.switchingMode(CompanionMessage.switching(AncMode.TRANSPARENCY)))
        assertEquals(AncMode.OFF, CompanionMessage.currentMode(CompanionMessage.mode(AncMode.OFF)))
        assertEquals(
            AncMode.NOISE_CANCELLATION,
            CompanionMessage.connectingAndSwitchingMode(CompanionMessage.connectingAndSwitching(AncMode.NOISE_CANCELLATION)),
        )
        assertEquals(3, CompanionMessage.reconnectAttempt(CompanionMessage.reconnecting(3)))
        // Prefixes do not leak into each other.
        assertNull(CompanionMessage.switchingMode(CompanionMessage.mode(AncMode.OFF)))
    }

    @Test
    fun `only running commands count as progress`() {
        assertTrue(CompanionMessage.isProgress(CompanionMessage.CONNECTING))
        assertTrue(CompanionMessage.isProgress(CompanionMessage.switching(AncMode.OFF)))
        assertTrue(CompanionMessage.isProgress(CompanionMessage.connectingAndSwitching(AncMode.OFF)))
        assertFalse(CompanionMessage.isProgress(CompanionMessage.CONNECTED))
        assertFalse(CompanionMessage.isProgress(CompanionMessage.mode(AncMode.OFF)))
    }

    @Test
    fun `texts stored by older versions are not recognised`() {
        assertTrue(CompanionMessage.isKnown(CompanionMessage.DISCONNECTED))
        assertTrue(CompanionMessage.isKnown(CompanionMessage.reconnecting(1)))
        assertFalse(CompanionMessage.isKnown("Отключено"))
        assertFalse(CompanionMessage.isKnown("Переключение: Прозрачность"))
        assertFalse(CompanionMessage.isKnown("switching:UNKNOWN"))
    }
}
