package com.n4r.earpilot.protocol

import javax.inject.Inject

sealed interface RecognizedPacket {
    val summary: String
    data class SimpleSpp(
        val command: Int?,
        val sequence: Int?,
        val payloadLength: Int?,
        val isComplete: Boolean,
    ) : RecognizedPacket {
        override val summary = buildString {
            append("WM SimpleSpp / RMV")
            command?.let { append(" command=0x%02X".format(it)) }
            sequence?.let { append(" sequence=$it") }
            payloadLength?.let { append(" payload=$it") }
            if (!isComplete) append(" (incomplete chunk)")
        }
    }
    data class Race(
        val type: Int?,
        val length: Int?,
        val raceId: Int?,
        val isComplete: Boolean,
    ) : RecognizedPacket {
        override val summary = buildString {
            append("LD RACE")
            type?.let { append(" type=0x%02X".format(it)) }
            length?.let { append(" length=$it") }
            raceId?.let { append(" id=0x%04X".format(it)) }
            if (!isComplete) append(" (incomplete chunk)")
        }
    }
    data class OppoV1(
        val declaredLength: Int?,
        val control: Int?,
        val fragmentType: Int?,
        val frameSequence: Int?,
        val inner: RecognizedPacket?,
        val isComplete: Boolean,
    ) : RecognizedPacket {
        override val summary = buildString {
            append("TL OPPOv1")
            declaredLength?.let { append(" length=$it") }
            control?.let { append(" control=0x%02X".format(it)) }
            fragmentType?.takeIf { it != OppoV1Codec.SINGLE }?.let { append(" fragment=$it") }
            frameSequence?.let { append(" sequence=$it") }
            if (!isComplete) append(" (incomplete chunk)")
            inner?.let { append(" -> ${it.summary}") }
        }
    }
    data class RealmeTl(
        val command: Int,
        val transferId: Int,
        val payloadLength: Int,
        val payload: ByteArray,
        val detail: String? = null,
    ) : RecognizedPacket {
        override val summary = buildString {
            append("TL packet command=0x%04X transfer=%d length=%d".format(command, transferId, payloadLength))
            detail?.let { append("; $it") }
        }
    }
    data class Unknown(val reason: String) : RecognizedPacket { override val summary = "Unrecognized: $reason" }
}

/** Best-effort, read-only classifier. It never authenticates, mutates, replies to, or executes a packet. */
class RawPacketParser @Inject constructor() {
    fun recognize(bytes: ByteArray): RecognizedPacket {
        if (bytes.size >= 3 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'M'.code.toByte() && bytes[2] == 'V'.code.toByte()) {
            val command = bytes.getOrNull(3)?.u8()
            val sequence = bytes.getOrNull(4)?.u8()
            // SimpleSpp stores payload length in bytes 5..6, big-endian. The complete
            // frame also contains the three-byte RMV marker, command, sequence and CRC16.
            val payloadLength = bytes.takeIf { it.size >= SIMPLE_SPP_HEADER_SIZE }
                ?.let { (it[5].u8() shl 8) or it[6].u8() }
            val expectedSize = payloadLength?.plus(SIMPLE_SPP_OVERHEAD)
            return RecognizedPacket.SimpleSpp(
                command = command,
                sequence = sequence,
                payloadLength = payloadLength,
                isComplete = expectedSize != null && bytes.size >= expectedSize,
            )
        }
        if (bytes.isNotEmpty() && bytes[0].u8() == OPPO_V1_MARKER) {
            return recognizeOppoV1(bytes)
        }
        recognizeTl(bytes)?.let { return it }
        if (bytes.isNotEmpty() && bytes[0].u8() == RACE_MARKER) {
            val type = bytes.getOrNull(1)?.u8()
            val length = bytes.takeIf { it.size >= 4 }?.let { it[2].u8() or (it[3].u8() shl 8) }
            val raceId = bytes.takeIf { it.size >= RACE_HEADER_SIZE }?.let { it[4].u8() or (it[5].u8() shl 8) }
            // RACE length includes the two-byte Race ID; four bytes precede it.
            val expectedSize = length?.plus(4)
            return RecognizedPacket.Race(
                type = type,
                length = length,
                raceId = raceId,
                isComplete = expectedSize != null && bytes.size >= expectedSize,
            )
        }
        return RecognizedPacket.Unknown(if (bytes.isEmpty()) "empty input" else "no known header")
    }

    private fun recognizeTl(bytes: ByteArray): RecognizedPacket.RealmeTl? {
        if (bytes.size < TL_HEADER_SIZE || !isTlCommandGroup(bytes[1].u8())) return null
        val length = bytes[3].u8() or (bytes[4].u8() shl 8)
        if (length > bytes.size - TL_HEADER_SIZE) return null
        val command = bytes[0].u8() or (bytes[1].u8() shl 8)
        val extraPayloadBytes = bytes.size - TL_HEADER_SIZE - length
        // The original TL SDK's Packet(byte[]) constructor records the declared length,
        // but deliberately exposes every byte after the five-byte header as data. Air 5
        // Pro relies on that behaviour for 0x8100: it declares five payload bytes while
        // sending two more capability-map bytes containing bits 32..47.
        val payload = bytes.copyOfRange(TL_HEADER_SIZE, bytes.size)
        val detail = listOfNotNull(
            TlPacketDescription.describe(command, payload),
            extraPayloadBytes.takeIf { it > 0 }?.let { "accepted extra payload bytes=$it" },
        ).joinToString("; ").ifEmpty { null }
        return RecognizedPacket.RealmeTl(command, bytes[2].u8(), length, payload, detail)
    }

    private fun isTlCommandGroup(group: Int): Boolean =
        group in 0x01..0x05 || group in 0x81..0x85 || group == 0x0F || group == 0x8F

    private fun recognizeOppoV1(bytes: ByteArray): RecognizedPacket.OppoV1 {
        val length = readVarInt(bytes, 1)
        val controlIndex = length?.let { 1 + it.byteCount }
        val control = controlIndex?.let { bytes.getOrNull(it)?.u8() }
        val expectedSize = length?.let { 1 + it.byteCount + it.value }
        val complete = expectedSize != null && bytes.size >= expectedSize
        val fragmentType = control?.and(OPPO_FRAGMENT_MASK)
        val payloadStart = controlIndex?.let { it + if (fragmentType == OPPO_SINGLE_PACKET) 2 else 3 }
        val payloadEnd = expectedSize?.coerceAtMost(bytes.size)
        val frameSequence = if (fragmentType == OPPO_SINGLE_PACKET) null else controlIndex?.let { bytes.getOrNull(it + 2)?.u8() }
        val inner = if (fragmentType == OPPO_SINGLE_PACKET && payloadStart != null && payloadEnd != null && payloadStart < payloadEnd) {
            recognize(bytes.copyOfRange(payloadStart, payloadEnd))
        } else {
            null
        }
        return RecognizedPacket.OppoV1(length?.value, control, fragmentType, frameSequence, inner, complete)
    }

    private fun Byte.u8() = toInt() and 0xFF


    private companion object {
        const val SIMPLE_SPP_HEADER_SIZE = 7
        const val SIMPLE_SPP_OVERHEAD = 9
        const val RACE_MARKER = 0x05
        const val RACE_HEADER_SIZE = 6
        const val OPPO_V1_MARKER = 0xAA
        const val OPPO_FRAGMENT_MASK = 0x03
        const val OPPO_SINGLE_PACKET = 0
        const val TL_HEADER_SIZE = 5
    }
}
