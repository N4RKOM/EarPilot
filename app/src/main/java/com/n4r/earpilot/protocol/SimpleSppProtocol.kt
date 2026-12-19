package com.n4r.earpilot.protocol

import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class SimpleSppPacket(
    val command: Int,
    val sequence: Int,
    val payload: ByteArray,
    val crcValid: Boolean,
)

enum class WmNoiseMode(val rawValue: Int, val title: String) {
    NONE(0, "Неизвестно"),
    NOISE_CANCELLATION(1, "Шумоподавление"),
    OFF(2, "Выкл."),
    TRANSPARENCY(3, "Прозрачность");

    companion object {
        fun fromRaw(value: Int) = entries.firstOrNull { it.rawValue == value } ?: NONE
    }
}

data class WmHeadsetState(
    val protocolDetected: Boolean = false,
    val authenticated: Boolean = false,
    val firmware: String? = null,
    val leftBattery: Int? = null,
    val rightBattery: Int? = null,
    val caseBattery: Int? = null,
    val leftCharging: Boolean = false,
    val rightCharging: Boolean = false,
    val caseCharging: Boolean = false,
    val noiseMode: WmNoiseMode? = null,
    val gameMode: Boolean? = null,
    val ancCycleMask: Int? = null,
    val touchValues: Map<Int, Int> = emptyMap(),
)

/** Codec for the WM SimpleSpp protocol recovered from the original app. */
object SimpleSppCodec {
    private val marker = byteArrayOf('R'.code.toByte(), 'M'.code.toByte(), 'V'.code.toByte())
    // Fixed wire-protocol compatibility constant recovered from the original client.
    // It authenticates protocol participation; it is not an application secret or user-security boundary.
    private val protocolCompatibilityKey = "hmac_key".toByteArray(Charsets.US_ASCII)

    fun encode(command: Int, sequence: Int, payload: ByteArray = byteArrayOf()): ByteArray {
        require(command in 0..0xFF)
        require(sequence in 0..0xFF)
        require(payload.size <= 0xFFFF)
        val frame = ByteArray(payload.size + FRAME_OVERHEAD)
        marker.copyInto(frame)
        frame[3] = command.toByte()
        frame[4] = sequence.toByte()
        frame[5] = (payload.size ushr 8).toByte()
        frame[6] = payload.size.toByte()
        payload.copyInto(frame, HEADER_SIZE)
        val crc = crc16(frame, frame.size - CRC_SIZE)
        frame[frame.lastIndex - 1] = (crc ushr 8).toByte()
        frame[frame.lastIndex] = crc.toByte()
        return frame
    }

    fun decode(frame: ByteArray): SimpleSppPacket? {
        if (frame.size < FRAME_OVERHEAD || !frame.copyOfRange(0, 3).contentEquals(marker)) return null
        val payloadLength = (frame[5].u8() shl 8) or frame[6].u8()
        if (frame.size != payloadLength + FRAME_OVERHEAD) return null
        val expected = (frame[frame.lastIndex - 1].u8() shl 8) or frame.last().u8()
        return SimpleSppPacket(
            command = frame[3].u8(),
            sequence = frame[4].u8(),
            payload = frame.copyOfRange(HEADER_SIZE, HEADER_SIZE + payloadLength),
            crcValid = crc16(frame, frame.size - CRC_SIZE) == expected,
        )
    }

    fun hmacSha256(challenge: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(protocolCompatibilityKey, "HmacSHA256"))
        return mac.doFinal(challenge)
    }

    fun randomChallenge(): ByteArray = ByteArray(CHALLENGE_SIZE).also(SecureRandom()::nextBytes)

    /** CRC variant used by WM's SimpleSpp implementation. */
    fun crc16(bytes: ByteArray, length: Int = bytes.size): Int {
        var crc = 0
        repeat(length.coerceAtMost(bytes.size)) { index ->
            val swapped = (((crc shl 8) or (crc ushr 8)) and 0xFFFF) xor bytes[index].u8()
            val lowMixed = swapped xor ((swapped and 0xFF) ushr 4)
            val highMixed = lowMixed xor ((lowMixed shl 12) and 0xFFFF)
            crc = (highMixed xor (((highMixed and 0xFF) shl 5) and 0xFFFF)) and 0xFFFF
        }
        return crc
    }

    fun parseSettings(payload: ByteArray, previous: WmHeadsetState): WmHeadsetState {
        if (payload.isEmpty() || payload[0].u8() != STATUS_OK) return previous
        var state = previous.copy(protocolDetected = true, authenticated = true)
        var index = 1
        while (index < payload.size) {
            val length = payload[index].u8()
            if (length <= 0 || index + 1 + length > payload.size) break
            val attribute = payload[index + 1].u8()
            val value = payload.copyOfRange(index + 2, index + 1 + length)
            state = reduceAttribute(state, attribute, value)
            index += length + 1
        }
        return state
    }

    fun reduceAttribute(previous: WmHeadsetState, attribute: Int, value: ByteArray): WmHeadsetState {
        if (value.isEmpty()) return previous
        return when (attribute) {
            ATTR_FIRMWARE_MAIN -> previous.copy(firmware = value.joinToString(".") { it.u8().toString() })
            ATTR_BATTERY -> {
                fun level(index: Int): Int? = value.getOrNull(index)?.u8()?.let { raw ->
                    (raw and 0x7F).takeUnless { raw == 0xFF }
                }
                // A missing byte or 0xFF means "unknown component", not "charging".
                fun charging(index: Int): Boolean =
                    value.getOrNull(index)?.u8()?.let { raw -> raw != 0xFF && raw and 0x80 != 0 } == true
                previous.copy(
                    leftBattery = level(0),
                    rightBattery = level(1),
                    caseBattery = level(2),
                    leftCharging = charging(0),
                    rightCharging = charging(1),
                    caseCharging = charging(2),
                )
            }
            ATTR_NOISE_MODE -> previous.copy(noiseMode = WmNoiseMode.fromRaw(value[0].u8()))
            ATTR_GAME_MODE -> previous.copy(gameMode = value[0].u8() != 0)
            ATTR_ANC_CYCLE -> previous.copy(ancCycleMask = value[0].u8())
            in ATTR_TOUCH_FIRST..ATTR_TOUCH_LAST, ATTR_TOUCH_BOTH_HOLD ->
                previous.copy(touchValues = previous.touchValues + (attribute to value[0].u8()))
            else -> previous
        }
    }

    private fun Byte.u8() = toInt() and 0xFF

    const val COMMAND_AUTH_CHALLENGE = 1
    const val COMMAND_AUTH_RESPONSE = 2
    const val COMMAND_READ_SETTINGS = 3
    const val COMMAND_WRITE_SETTING = 4
    const val COMMAND_NOTIFICATION = 5
    const val AUTH_RESPONSE_MARKER = 10
    const val STATUS_OK = 0
    const val ATTR_FIRMWARE_MAIN = 0
    const val ATTR_BATTERY = 3
    const val ATTR_NOISE_MODE = 5
    const val ATTR_GAME_MODE = 6
    const val ATTR_TOUCH_FIRST = 7
    const val ATTR_TOUCH_LAST = 20
    const val ATTR_ANC_CYCLE = 21
    const val ATTR_TOUCH_BOTH_HOLD = 24
    const val CHALLENGE_SIZE = 16
    private const val HEADER_SIZE = 7
    private const val CRC_SIZE = 2
    private const val FRAME_OVERHEAD = HEADER_SIZE + CRC_SIZE
}
