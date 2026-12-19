package com.n4r.earpilot.protocol

import java.io.ByteArrayOutputStream

data class StreamFrame(
    val raw: ByteArray,
    val recognized: RecognizedPacket,
    /** Inner packet after OPPOv1 fragment reassembly, or the recognized non-OPPO packet. */
    val logicalPacket: RecognizedPacket?,
)

data class StreamDecodeResult(val frames: List<StreamFrame>, val droppedBytes: Int)

/**
 * Stateful RFCOMM decoder. It separates coalesced frames, buffers split reads, and
 * reassembles OPPOv1 FIRST/MIDDLE/LAST payloads before parsing the inner TL packet.
 */
class RawPacketStreamDecoder(private val parser: RawPacketParser) {
    private var buffered = ByteArray(0)
    private var fragmentedPayload: ByteArrayOutputStream? = null
    private var expectedSequence: Int? = null

    fun reset() {
        buffered = ByteArray(0)
        fragmentedPayload = null
        expectedSequence = null
    }

    fun feed(chunk: ByteArray): StreamDecodeResult {
        if (chunk.isEmpty()) return StreamDecodeResult(emptyList(), 0)
        buffered = appendBounded(buffered, chunk)
        val output = mutableListOf<StreamFrame>()
        var dropped = 0

        while (buffered.isNotEmpty()) {
            val expectedSize = expectedFrameSize(buffered)
            if (expectedSize == INVALID_FRAME) {
                buffered = buffered.copyOfRange(1, buffered.size)
                dropped++
                continue
            }
            if (expectedSize == null || buffered.size < expectedSize) break

            val frameBytes = buffered.copyOfRange(0, expectedSize)
            buffered = buffered.copyOfRange(expectedSize, buffered.size)
            val recognized = parser.recognize(frameBytes)
            val logical = if (recognized is RecognizedPacket.OppoV1) {
                consumeOppoFrame(frameBytes)
            } else {
                recognized
            }
            output += StreamFrame(frameBytes, recognized, logical)
        }
        return StreamDecodeResult(output, dropped)
    }

    private fun expectedFrameSize(bytes: ByteArray): Int? {
        if (bytes.first().u8() == OppoV1Codec.MARKER) {
            // A length that is still unterminated after the maximum varint width can
            // never become valid; waiting for more bytes would stall the whole stream.
            val size = OppoV1Codec.frameSize(bytes)
                ?: return if (bytes.size > MAX_OPPO_LENGTH_BYTES) INVALID_FRAME else null
            return if (size in MIN_OPPO_FRAME_SIZE..MAX_BUFFER_SIZE) size else INVALID_FRAME
        }
        if (bytes.first() == 'R'.code.toByte() && bytes.size < 3) {
            val marker = byteArrayOf('R'.code.toByte(), 'M'.code.toByte(), 'V'.code.toByte())
            return if (bytes.indices.all { bytes[it] == marker[it] }) null else INVALID_FRAME
        }
        if (bytes.size >= 3 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'M'.code.toByte() && bytes[2] == 'V'.code.toByte()) {
            if (bytes.size < SIMPLE_SPP_HEADER_SIZE) return null
            val payloadLength = (bytes[5].u8() shl 8) or bytes[6].u8()
            return payloadLength + SIMPLE_SPP_OVERHEAD
        }
        if (bytes.first().u8() == RACE_MARKER) {
            if (bytes.size < 4) return null
            val raceLength = bytes[2].u8() or (bytes[3].u8() shl 8)
            val size = raceLength + 4
            return if (size in RACE_MIN_SIZE..MAX_BUFFER_SIZE) size else INVALID_FRAME
        }
        return INVALID_FRAME
    }

    private fun consumeOppoFrame(bytes: ByteArray): RecognizedPacket? {
        val frame = OppoV1Codec.parse(bytes) ?: return null
        return when (frame.fragmentType) {
            OppoV1Codec.SINGLE -> {
                clearFragments()
                parser.recognize(frame.payload)
            }
            OppoV1Codec.FIRST -> {
                fragmentedPayload = ByteArrayOutputStream().apply { write(frame.payload) }
                expectedSequence = frame.frameSequence?.let { (it + 1) and 0xFF }
                null
            }
            OppoV1Codec.MIDDLE -> {
                if (!appendFragment(frame)) clearFragments()
                null
            }
            OppoV1Codec.LAST -> {
                if (!appendFragment(frame)) {
                    clearFragments()
                    null
                } else {
                    val payload = fragmentedPayload?.toByteArray()
                    clearFragments()
                    payload?.let(parser::recognize)
                }
            }
            else -> null
        }
    }

    private fun appendFragment(frame: OppoV1Frame): Boolean {
        val accumulator = fragmentedPayload ?: return false
        if (expectedSequence != null && frame.frameSequence != expectedSequence) return false
        if (accumulator.size() + frame.payload.size > MAX_BUFFER_SIZE) return false
        accumulator.write(frame.payload)
        expectedSequence = frame.frameSequence?.let { (it + 1) and 0xFF }
        return true
    }

    private fun clearFragments() {
        fragmentedPayload = null
        expectedSequence = null
    }

    private fun appendBounded(first: ByteArray, second: ByteArray): ByteArray {
        if (first.size + second.size > MAX_BUFFER_SIZE) {
            reset()
            return second.takeLast(MAX_BUFFER_SIZE).toByteArray()
        }
        return first + second
    }

    private fun Byte.u8() = toInt() and 0xFF

    private companion object {
        const val INVALID_FRAME = -1
        const val MAX_BUFFER_SIZE = 65_536
        const val MIN_OPPO_FRAME_SIZE = 4
        const val MAX_OPPO_LENGTH_BYTES = 4
        const val SIMPLE_SPP_HEADER_SIZE = 7
        const val SIMPLE_SPP_OVERHEAD = 9
        const val RACE_MARKER = 0x05
        const val RACE_MIN_SIZE = 6
    }
}
