package com.n4r.earpilot.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AirohaRaceProtocolTest {
    @Test
    fun `battery command matches original Airoha MMI packet`() {
        assertArrayEquals(
            byteArrayOf(0x05, 0x5A, 0x03, 0x00, 0xD6.toByte(), 0x0C, 0x00),
            AirohaRaceCodec.getBattery(),
        )
    }

    @Test
    fun `game mode commands use fixed safe MMI ids`() {
        assertArrayEquals(
            byteArrayOf(0x05, 0x5A, 0x04, 0x00, 0x01, 0x09, 0x06, 0x00),
            AirohaRaceCodec.getGameMode(),
        )
        assertArrayEquals(
            byteArrayOf(0x05, 0x5A, 0x04, 0x00, 0x01, 0x11, 0xA4.toByte(), 0x00),
            AirohaRaceCodec.setGameMode(true),
        )
    }

    @Test
    fun `response parser and reducer read agent battery`() {
        val raw = byteArrayOf(0x05, 0x5D, 0x05, 0x00, 0xD6.toByte(), 0x0C, 0, 0, 87)
        val packet = requireNotNull(AirohaRaceCodec.decode(raw))
        val state = AirohaRaceCodec.reduce(AirohaHeadsetState(), packet)

        assertEquals(87, state.agentBattery)
        assertTrue(state.protocolDetected)
    }

    @Test
    fun `reducer decodes destinations channel game mode and relayed battery`() {
        var state = AirohaRaceCodec.reduce(
            AirohaHeadsetState(),
            RacePacket(
                AirohaRaceCodec.TYPE_RESPONSE,
                AirohaRaceCodec.ID_AVAILABLE_DESTINATIONS,
                byteArrayOf(1, 7, 5, 9, 3),
            ),
        )
        state = AirohaRaceCodec.reduce(
            state,
            RacePacket(
                AirohaRaceCodec.TYPE_RESPONSE,
                AirohaRaceCodec.ID_NVKEY_READ_FULL,
                byteArrayOf(0, 0, 0, 2),
            ),
        )
        state = AirohaRaceCodec.reduce(
            state,
            RacePacket(
                AirohaRaceCodec.TYPE_RESPONSE,
                AirohaRaceCodec.ID_HOST_AUDIO_MMI_ENUM,
                byteArrayOf(0, 0, 0, 1),
            ),
        )
        val nestedBattery = AirohaRaceCodec.encode(
            AirohaRaceCodec.TYPE_INDICATION,
            AirohaRaceCodec.ID_BLUETOOTH_BATTERY,
            byteArrayOf(0, 0, 108),
        )
        state = AirohaRaceCodec.reduce(
            state,
            RacePacket(
                AirohaRaceCodec.TYPE_RESPONSE,
                AirohaRaceCodec.ID_RELAY_PASS,
                byteArrayOf(5, 9, *nestedBattery),
            ),
        )

        assertEquals(AirohaDestination(5, 9), state.partnerDestination)
        assertTrue(state.agentIsRight == true)
        assertTrue(state.gameMode == true)
        assertEquals(100, state.partnerBattery)
    }

    @Test
    fun `reducer ignores rejected and truncated responses`() {
        val initial = AirohaHeadsetState(
            protocolDetected = false,
            agentBattery = 42,
            agentIsRight = true,
            gameMode = true,
        )
        val ids = listOf(
            AirohaRaceCodec.ID_AVAILABLE_DESTINATIONS,
            AirohaRaceCodec.ID_NVKEY_READ_FULL,
            AirohaRaceCodec.ID_BLUETOOTH_BATTERY,
            AirohaRaceCodec.ID_HOST_AUDIO_MMI_ENUM,
            AirohaRaceCodec.ID_RELAY_PASS,
            AirohaRaceCodec.ID_MMI_KEY_COMMAND,
            0x7FFF,
        )

        ids.forEach { id ->
            repeat(3) { size ->
                val state = AirohaRaceCodec.reduce(
                    initial,
                    RacePacket(AirohaRaceCodec.TYPE_RESPONSE, id, ByteArray(size)),
                )
                assertTrue("id=0x${id.toString(16)}, size=$size", state.protocolDetected)
                assertEquals(initial.agentBattery, state.agentBattery)
                assertEquals(initial.agentIsRight, state.agentIsRight)
                assertEquals(initial.gameMode, state.gameMode)
            }
        }

        val rejectedChannel = AirohaRaceCodec.reduce(
            initial,
            RacePacket(
                AirohaRaceCodec.TYPE_RESPONSE,
                AirohaRaceCodec.ID_NVKEY_READ_FULL,
                byteArrayOf(0, 0, 1, 1),
            ),
        )
        val rejectedGameMode = AirohaRaceCodec.reduce(
            initial,
            RacePacket(
                AirohaRaceCodec.TYPE_RESPONSE,
                AirohaRaceCodec.ID_HOST_AUDIO_MMI_ENUM,
                byteArrayOf(0, 0, 1, 0),
            ),
        )

        assertTrue(rejectedChannel.agentIsRight == true)
        assertTrue(rejectedGameMode.gameMode == true)
        assertEquals(null, AirohaRaceCodec.decodeRelayPayload(byteArrayOf(1, 2, 3)))
    }
}
