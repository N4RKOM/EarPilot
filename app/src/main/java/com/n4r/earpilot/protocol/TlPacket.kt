package com.n4r.earpilot.protocol

/** Canonical TL packet carried inside the OPPOv1 SPP wrapper. */
data class TlPacket(
    val command: Int,
    val transferId: Int,
    val payload: ByteArray,
) {
    init {
        require(command in 0..0xFFFF) { "TL command is out of range" }
        require(transferId in 0..0xFF) { "TL transfer ID is out of range" }
        require(payload.size <= 0xFFFF) { "TL payload is too large" }
    }

    val isResponse: Boolean get() = command and RESPONSE_MASK != 0
    val requestCommand: Int get() = command and REQUEST_MASK

    fun serialize(): ByteArray = ByteArray(HEADER_SIZE + payload.size).also { output ->
        output[0] = command.toByte()
        output[1] = (command ushr 8).toByte()
        output[2] = transferId.toByte()
        output[3] = payload.size.toByte()
        output[4] = (payload.size ushr 8).toByte()
        payload.copyInto(output, destinationOffset = HEADER_SIZE)
    }

    companion object {
        const val HEADER_SIZE = 5
        private const val RESPONSE_MASK = 0x8000
        private const val REQUEST_MASK = 0x7FFF

        fun deserialize(bytes: ByteArray): TlPacket? {
            if (bytes.size < HEADER_SIZE) return null
            val command = bytes[0].u8() or (bytes[1].u8() shl 8)
            val transferId = bytes[2].u8()
            val payloadLength = bytes[3].u8() or (bytes[4].u8() shl 8)
            if (bytes.size != HEADER_SIZE + payloadLength) return null
            return TlPacket(command, transferId, bytes.copyOfRange(HEADER_SIZE, bytes.size))
        }

        private fun Byte.u8() = toInt() and 0xFF
    }
}
