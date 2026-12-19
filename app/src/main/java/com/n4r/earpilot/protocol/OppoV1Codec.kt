package com.n4r.earpilot.protocol

/** Parsed OPPOv1 transport frame. Control bits 0..1 describe SPP fragmentation. */
data class OppoV1Frame(
    val declaredLength: Int,
    val control: Int,
    val fragmentType: Int,
    val frameSequence: Int?,
    val payload: ByteArray,
)

object OppoV1Codec {
    const val MARKER = 0xAA
    const val SINGLE = 0
    const val FIRST = 1
    const val MIDDLE = 2
    const val LAST = 3
    private const val FRAGMENT_MASK = 0x03

    fun wrapSingle(payload: ByteArray): ByteArray {
        val declaredLength = payload.size + 2 // control + reserved byte + payload
        val encodedLength = encodeVarInt(declaredLength)
        return ByteArray(1 + encodedLength.size + declaredLength).also { output ->
            output[0] = MARKER.toByte()
            encodedLength.copyInto(output, destinationOffset = 1)
            val controlIndex = 1 + encodedLength.size
            output[controlIndex] = SINGLE.toByte()
            output[controlIndex + 1] = 0
            payload.copyInto(output, destinationOffset = controlIndex + 2)
        }
    }

    fun parse(frame: ByteArray): OppoV1Frame? {
        if (frame.firstOrNull()?.u8() != MARKER) return null
        val length = readVarInt(frame, 1) ?: return null
        val expectedSize = 1 + length.byteCount + length.value
        if (length.value < 2 || frame.size != expectedSize) return null
        val controlIndex = 1 + length.byteCount
        val control = frame.getOrNull(controlIndex)?.u8() ?: return null
        val fragmentType = control and FRAGMENT_MASK
        val sequence = if (fragmentType == SINGLE) null else frame.getOrNull(controlIndex + 2)?.u8()
        val payloadStart = controlIndex + if (fragmentType == SINGLE) 2 else 3
        if (payloadStart > frame.size) return null
        return OppoV1Frame(
            declaredLength = length.value,
            control = control,
            fragmentType = fragmentType,
            frameSequence = sequence,
            payload = frame.copyOfRange(payloadStart, frame.size),
        )
    }

    fun frameSize(bytes: ByteArray): Int? {
        if (bytes.firstOrNull()?.u8() != MARKER) return null
        val length = readVarInt(bytes, 1) ?: return null
        return 1 + length.byteCount + length.value
    }

    private fun encodeVarInt(value: Int): ByteArray {
        require(value >= 0)
        var remaining = value
        val output = ArrayList<Byte>(4)
        do {
            var current = remaining and 0x7F
            remaining = remaining ushr 7
            if (remaining != 0) current = current or 0x80
            output += current.toByte()
        } while (remaining != 0)
        return output.toByteArray()
    }

    private fun Byte.u8() = toInt() and 0xFF
}
