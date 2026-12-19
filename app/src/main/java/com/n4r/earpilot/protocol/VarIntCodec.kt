package com.n4r.earpilot.protocol

internal data class DecodedVarInt(
    val value: Int,
    val byteCount: Int,
)

internal fun readVarInt(
    bytes: ByteArray,
    offset: Int,
    maxBytes: Int = 4,
): DecodedVarInt? {
    var value = 0
    var shift = 0
    for (index in offset until minOf(bytes.size, offset + maxBytes)) {
        val current = bytes[index].toInt() and 0xFF
        value = value or ((current and 0x7F) shl shift)
        if (current and 0x80 == 0) {
            return DecodedVarInt(value, index - offset + 1)
        }
        shift += 7
    }
    return null
}
