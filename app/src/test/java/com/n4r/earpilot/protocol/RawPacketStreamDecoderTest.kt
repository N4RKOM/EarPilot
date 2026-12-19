package com.n4r.earpilot.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RawPacketStreamDecoderTest {
    private val parser = RawPacketParser()

    @Test
    fun separatesTwoOppoFramesDeliveredInOneRead() {
        val first = hex("AA 2A 00 00 03 05 6A 23 00 11 00 00 01 00 02 00 04 01 05 00 06 01 08 00 09 00 0B 01 0C 01 0D 00 10 00 11 01 18 00 1A 01 1B 01 1D 01")
        val second = hex("AA 09 00 00 04 02 6B 02 00 05 01")
        val result = RawPacketStreamDecoder(parser).feed(first + second)

        assertEquals(2, result.frames.size)
        assertEquals(0x0503, (result.frames[0].logicalPacket as RecognizedPacket.RealmeTl).command)
        assertEquals(0x0204, (result.frames[1].logicalPacket as RecognizedPacket.RealmeTl).command)
    }

    @Test
    fun buffersOneFrameSplitAcrossReads() {
        val frame = hex("AA 0B 00 00 04 02 6D 04 00 03 01 01 08")
        val decoder = RawPacketStreamDecoder(parser)

        assertTrue(decoder.feed(frame.copyOfRange(0, 2)).frames.isEmpty())
        assertTrue(decoder.feed(frame.copyOfRange(2, 7)).frames.isEmpty())
        val result = decoder.feed(frame.copyOfRange(7, frame.size))

        assertEquals(1, result.frames.size)
        val packet = result.frames.single().logicalPacket as RecognizedPacket.RealmeTl
        assertEquals(8, packet.payload.last().toInt())
    }

    @Test
    fun keepsSplitRmvMarkerUntilTheFrameIsComplete() {
        val frame = byteArrayOf(
            'R'.code.toByte(), 'M'.code.toByte(), 'V'.code.toByte(),
            4, 1, 0, 0,
            0, 0,
        )
        val decoder = RawPacketStreamDecoder(parser)
        assertTrue(decoder.feed(frame.copyOfRange(0, 2)).frames.isEmpty())
        val result = decoder.feed(frame.copyOfRange(2, frame.size))
        assertTrue(result.frames.single().logicalPacket is RecognizedPacket.SimpleSpp)
    }

    @Test
    fun skipsMarkerWithUnterminatedLengthInsteadOfStalling() {
        val valid = hex("AA 09 00 00 04 02 6B 02 00 05 01")
        val result = RawPacketStreamDecoder(parser).feed(hex("AA 80 80 80 80") + valid)

        assertEquals(1, result.frames.size)
        assertEquals(0x0204, (result.frames.single().logicalPacket as RecognizedPacket.RealmeTl).command)
    }

    @Test
    fun reassemblesOppoFirstAndLastFragments() {
        val inner = TlPacket(0x0503, 9, ByteArray(20) { it.toByte() }).serialize()
        val first = wrapFragment(OppoV1Codec.FIRST, 0, inner.copyOfRange(0, 10))
        val last = wrapFragment(OppoV1Codec.LAST, 1, inner.copyOfRange(10, inner.size))
        val result = RawPacketStreamDecoder(parser).feed(first + last)

        assertEquals(2, result.frames.size)
        assertTrue(result.frames.first().logicalPacket == null)
        val reassembled = result.frames.last().logicalPacket as RecognizedPacket.RealmeTl
        assertEquals(0x0503, reassembled.command)
        assertEquals(20, reassembled.payloadLength)
    }

    private fun wrapFragment(type: Int, sequence: Int, payload: ByteArray): ByteArray {
        val declaredLength = payload.size + 3
        require(declaredLength < 128)
        return byteArrayOf(0xAA.toByte(), declaredLength.toByte(), type.toByte(), 0, sequence.toByte()) + payload
    }

    private fun hex(value: String): ByteArray = value.split(' ').map { it.toInt(16).toByte() }.toByteArray()
}
