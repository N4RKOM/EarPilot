package com.n4r.earpilot.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RawPacketParserTest {
    private val parser = RawPacketParser()

    @Test
    fun recognizesCompleteRacePacket() {
        val packet = parser.recognize(byteArrayOf(5, 0x5D, 3, 0, 0x34, 0x12, 0x7F)) as RecognizedPacket.Race
        assertEquals(0x5D, packet.type)
        assertEquals(3, packet.length)
        assertEquals(0x1234, packet.raceId)
        assertTrue(packet.isComplete)
    }

    @Test fun recognizesTl() { assertTrue(parser.recognize(byteArrayOf(4, 4, 7, 1, 0, 1)) is RecognizedPacket.RealmeTl) }

    @Test
    fun unwrapsCapturedOppoV1NoiseReductionNotification() {
        val bytes = byteArrayOf(
            0xAA.toByte(), 0x0B, 0x00, 0x00,
            0x04, 0x02, 0x53, 0x04, 0x00,
            0x03, 0x01, 0x01, 0x01,
        )
        val wrapper = parser.recognize(bytes) as RecognizedPacket.OppoV1
        val packet = wrapper.inner as RecognizedPacket.RealmeTl
        assertTrue(wrapper.isComplete)
        assertEquals(0x0204, packet.command)
        assertEquals(0x53, packet.transferId)
        assertEquals(4, packet.payloadLength)
        assertTrue(packet.detail.orEmpty().contains("noise reduction"))
    }

    @Test
    fun recognizesRmvAndUsesBigEndianPayloadLength() {
        val bytes = byteArrayOf(
            'R'.code.toByte(), 'M'.code.toByte(), 'V'.code.toByte(),
            0x04, 0x2A, 0x00, 0x02,
            0x11, 0x22,
            0x00, 0x00,
        )
        val packet = parser.recognize(bytes) as RecognizedPacket.SimpleSpp
        assertEquals(0x04, packet.command)
        assertEquals(0x2A, packet.sequence)
        assertEquals(2, packet.payloadLength)
        assertTrue(packet.isComplete)
    }

    @Test
    fun reportsFragmentedRmvAsIncompleteWithoutThrowing() {
        val packet = parser.recognize(byteArrayOf('R'.code.toByte(), 'M'.code.toByte(), 'V'.code.toByte(), 1)) as RecognizedPacket.SimpleSpp
        assertFalse(packet.isComplete)
    }

    @Test
    fun describesKnownTlResponsesFromCommandTable() {
        data class Case(val command: Int, val payload: ByteArray, val expected: String)

        val cases = listOf(
            Case(0x0504, byteArrayOf(3), "equalizer sync preset=3"),
            Case(0x8100, byteArrayOf(0), "capabilities response status=0"),
            Case(0x8105, byteArrayOf(1), "firmware response status=1"),
            Case(0x810F, byteArrayOf(0, 2), "equalizer response status=0 preset=2"),
            Case(0x8108, byteArrayOf(0, 4), "touch controls response status=0 entries=4"),
            Case(0x810D, byteArrayOf(0, 5), "feature switches response status=0 entries=5"),
            Case(0x810C, byteArrayOf(0, 1, 1, 8), "noise control response status=0 action=1 type=1 value=8"),
            Case(0x0503, byteArrayOf(2), "feature switches sync entries=2"),
            Case(0x8403, byteArrayOf(0), "feature switch write response status=0"),
            Case(0x8404, byteArrayOf(1), "noise control write response status=1"),
            Case(0x8122, byteArrayOf(0, 3), "custom equalizer response status=0 profiles=3"),
            Case(0x811A, byteArrayOf(0, 1), "personalized noise profile status=0 exists=1"),
            Case(0x8400, byteArrayOf(0), "find earbuds response status=0"),
            Case(0x8200, byteArrayOf(0, 7), "notification capabilities status=0 count=7"),
            Case(0x8201, byteArrayOf(0), "register notification response status=0"),
            Case(0x8418, byteArrayOf(0), "custom equalizer write response status=0"),
            Case(0x8412, byteArrayOf(2), "personalized noise action response status=2"),
        )

        cases.forEach { case ->
            val packet = parser.recognize(tlFrame(case.command, case.payload)) as RecognizedPacket.RealmeTl
            assertEquals("command 0x${case.command.toString(16)}", case.expected, packet.detail)
        }
    }

    @Test
    fun describesTlNotificationVariantsAndShortFallbacks() {
        data class Case(val payload: ByteArray, val expected: String)

        val cases = listOf(
            Case(byteArrayOf(1), "battery notification"),
            Case(byteArrayOf(2), "earbud status notification"),
            Case(byteArrayOf(3, 1, 2, 8), "noise reduction notification action=1 type=2 value=8"),
            Case(byteArrayOf(3), "noise reduction notification"),
            Case(byteArrayOf(4, 1, 1, 2, 0), "ear fit result left=1 right=0"),
            Case(byteArrayOf(4), "ear fit notification"),
            Case(byteArrayOf(11, 0), "personalized noise result=0"),
            Case(byteArrayOf(99), "notification event=99"),
        )

        cases.forEach { case ->
            val packet = parser.recognize(tlFrame(0x0204, case.payload)) as RecognizedPacket.RealmeTl
            assertEquals(case.expected, packet.detail)
        }

        val shortEq = parser.recognize(tlFrame(0x810F, byteArrayOf(0))) as RecognizedPacket.RealmeTl
        assertEquals("equalizer response", shortEq.detail)
    }

    @Test fun unknownIsSafe() { assertTrue(parser.recognize(byteArrayOf(1, 2)) is RecognizedPacket.Unknown) }

    private fun tlFrame(command: Int, payload: ByteArray): ByteArray = byteArrayOf(
        command.toByte(),
        (command shr 8).toByte(),
        1,
        payload.size.toByte(),
        (payload.size shr 8).toByte(),
    ) + payload
}
