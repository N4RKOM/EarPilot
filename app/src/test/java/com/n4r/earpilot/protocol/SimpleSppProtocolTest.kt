package com.n4r.earpilot.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SimpleSppProtocolTest {
    @Test
    fun `encode and decode preserve command sequence payload and crc`() {
        val payload = byteArrayOf(2, SimpleSppCodec.ATTR_NOISE_MODE.toByte(), 3)

        val decoded = requireNotNull(SimpleSppCodec.decode(SimpleSppCodec.encode(4, 17, payload)))

        assertEquals(4, decoded.command)
        assertEquals(17, decoded.sequence)
        assertArrayEquals(payload, decoded.payload)
        assertTrue(decoded.crcValid)
    }

    @Test
    fun `crc rejects a modified payload`() {
        val frame = SimpleSppCodec.encode(3, 0, byteArrayOf(-1, -1, -1, -1))
        frame[7] = 0

        assertFalse(requireNotNull(SimpleSppCodec.decode(frame)).crcValid)
    }

    @Test
    fun `settings response reduces batteries and typed settings`() {
        val payload = byteArrayOf(
            0,
            4, 3, 0xE4.toByte(), 90, 50,
            2, 5, 1,
            2, 6, 1,
            2, 21, 7,
        )

        val state = SimpleSppCodec.parseSettings(payload, WmHeadsetState(authenticated = true))

        assertEquals(100, state.leftBattery)
        assertTrue(state.leftCharging)
        assertEquals(90, state.rightBattery)
        assertEquals(50, state.caseBattery)
        assertEquals(WmNoiseMode.NOISE_CANCELLATION, state.noiseMode)
        assertEquals(true, state.gameMode)
        assertEquals(7, state.ancCycleMask)
    }

    @Test
    fun `missing or unknown battery components are not reported as charging`() {
        val payload = byteArrayOf(0, 3, 3, 0xE4.toByte(), 0xFF.toByte())

        val state = SimpleSppCodec.parseSettings(payload, WmHeadsetState(authenticated = true))

        assertTrue(state.leftCharging)
        assertEquals(null, state.rightBattery)
        assertFalse(state.rightCharging)
        assertEquals(null, state.caseBattery)
        assertFalse(state.caseCharging)
    }
}
