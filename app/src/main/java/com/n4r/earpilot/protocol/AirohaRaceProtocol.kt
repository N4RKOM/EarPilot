package com.n4r.earpilot.protocol

data class RacePacket(
    val type: Int,
    val raceId: Int,
    val payload: ByteArray,
) {
    val status: Int? get() = payload.firstOrNull()?.u8()
}

data class AirohaHeadsetState(
    val protocolDetected: Boolean = false,
    val agentBattery: Int? = null,
    val partnerBattery: Int? = null,
    val agentIsRight: Boolean? = null,
    val partnerDestination: AirohaDestination? = null,
    val gameMode: Boolean? = null,
)

data class AirohaDestination(val type: Int, val id: Int)

/** Safe MMI subset of Airoha's RACE protocol. No reset, flash, FOTA or OTA IDs exist here. */
object AirohaRaceCodec {
    private val stateReducers: Map<Int, (AirohaHeadsetState, ByteArray) -> AirohaHeadsetState> = mapOf(
        ID_AVAILABLE_DESTINATIONS to ::reduceAvailableDestinations,
        ID_NVKEY_READ_FULL to ::reduceAgentChannel,
        ID_BLUETOOTH_BATTERY to ::reduceAgentBattery,
        ID_HOST_AUDIO_MMI_ENUM to ::reduceGameMode,
        ID_RELAY_PASS to ::reduceRelay,
    )

    fun encode(type: Int, raceId: Int, payload: ByteArray = byteArrayOf()): ByteArray {
        require(type in 0..0xFF)
        require(raceId in 0..0xFFFF)
        val length = payload.size + 2 // RACE length includes the ID.
        return byteArrayOf(
            MARKER.toByte(),
            type.toByte(),
            length.toByte(),
            (length ushr 8).toByte(),
            raceId.toByte(),
            (raceId ushr 8).toByte(),
            *payload,
        )
    }

    fun decode(frame: ByteArray): RacePacket? {
        if (frame.size < HEADER_SIZE || frame[0].u8() != MARKER) return null
        val length = frame[2].u8() or (frame[3].u8() shl 8)
        if (length < 2 || frame.size != length + 4) return null
        val id = frame[4].u8() or (frame[5].u8() shl 8)
        return RacePacket(frame[1].u8(), id, frame.copyOfRange(HEADER_SIZE, frame.size))
    }

    fun getAvailableDestinations() = encode(TYPE_COMMAND_NEEDS_RESPONSE, ID_AVAILABLE_DESTINATIONS)

    fun checkAgentChannel() = encode(
        TYPE_COMMAND_NEEDS_RESPONSE,
        ID_NVKEY_READ_FULL,
        byteArrayOf(0xB5.toByte(), 0xF2.toByte(), 0xE8.toByte(), 0x03),
    )

    fun getBattery() = encode(TYPE_COMMAND_NEEDS_RESPONSE, ID_BLUETOOTH_BATTERY, byteArrayOf(0))

    fun getPartnerBattery(destination: AirohaDestination): ByteArray {
        val inner = getBattery()
        return encode(
            TYPE_COMMAND_NEEDS_RESPONSE,
            ID_RELAY_PASS,
            byteArrayOf(destination.type.toByte(), destination.id.toByte(), *inner),
        )
    }

    fun getGameMode() = encode(
        TYPE_COMMAND_NEEDS_RESPONSE,
        ID_HOST_AUDIO_MMI_ENUM,
        byteArrayOf(6, 0),
    )

    fun setGameMode(enabled: Boolean) = encode(
        TYPE_COMMAND_NEEDS_RESPONSE,
        ID_MMI_KEY_COMMAND,
        byteArrayOf(if (enabled) 0xA4.toByte() else 0xA5.toByte(), 0),
    )

    fun reduce(previous: AirohaHeadsetState, packet: RacePacket): AirohaHeadsetState {
        val detected = previous.copy(protocolDetected = true)
        return stateReducers[packet.raceId]?.invoke(detected, packet.payload) ?: detected
    }

    private fun reduceAvailableDestinations(
        current: AirohaHeadsetState,
        payload: ByteArray,
    ): AirohaHeadsetState {
        val destinations = payload.asList().chunked(2).mapNotNull { pair ->
            if (pair.size == 2) AirohaDestination(pair[0].u8(), pair[1].u8()) else null
        }
        return current.copy(
            partnerDestination = destinations.firstOrNull { it.type == PARTNER_DESTINATION_TYPE },
        )
    }

    private fun reduceAgentChannel(
        current: AirohaHeadsetState,
        payload: ByteArray,
    ): AirohaHeadsetState {
        // The Airoha MMI SDK checks the response flag at payload[2] and channel at payload[3].
        if (payload.size < 4 || payload[2].u8() != 0) return current
        return current.copy(agentIsRight = payload[3].u8() == RIGHT_CHANNEL)
    }

    private fun reduceAgentBattery(
        current: AirohaHeadsetState,
        payload: ByteArray,
    ): AirohaHeadsetState {
        val battery = payload.getOrNull(2)?.u8() ?: return current
        return current.copy(agentBattery = battery.coerceIn(0, 100))
    }

    private fun reduceGameMode(
        current: AirohaHeadsetState,
        payload: ByteArray,
    ): AirohaHeadsetState {
        if (payload.size < 4 || payload[2].u8() != 0) return current
        return current.copy(gameMode = payload[3].u8() != 0)
    }

    private fun reduceRelay(
        current: AirohaHeadsetState,
        payload: ByteArray,
    ): AirohaHeadsetState {
        val inner = decodeRelayPayload(payload) ?: return current
        if (inner.raceId != ID_BLUETOOTH_BATTERY) return current
        val battery = inner.payload.getOrNull(2)?.u8() ?: return current
        return current.copy(partnerBattery = battery.coerceIn(0, 100))
    }

    /** Relay responses contain destination bytes followed by a complete nested RACE frame. */
    fun decodeRelayPayload(payload: ByteArray): RacePacket? =
        payload.indices.firstNotNullOfOrNull { markerIndex ->
            if (payload[markerIndex].u8() == MARKER) {
                decode(payload.copyOfRange(markerIndex, payload.size))
            } else {
                null
            }
        }

    private fun Byte.u8() = toInt() and 0xFF

    const val TYPE_COMMAND_NEEDS_RESPONSE = 0x5A
    const val TYPE_RESPONSE = 0x5B
    const val TYPE_INDICATION = 0x5D
    const val ID_NVKEY_READ_FULL = 0x0A00
    const val ID_HOST_AUDIO_MMI_ENUM = 0x0901
    const val ID_BLUETOOTH_BATTERY = 0x0CD6
    const val ID_AVAILABLE_DESTINATIONS = 0x0D00
    const val ID_RELAY_PASS = 0x0D01
    const val ID_MMI_KEY_COMMAND = 0x1101
    private const val PARTNER_DESTINATION_TYPE = 5
    private const val RIGHT_CHANNEL = 2
    private const val MARKER = 0x05
    private const val HEADER_SIZE = 6
}

private fun Byte.u8() = toInt() and 0xFF
