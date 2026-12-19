package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.RacePacket
import com.n4r.earpilot.protocol.SimpleSppPacket
import com.n4r.earpilot.protocol.TlPacket

/** Typed command-only boundary shared by protocol-domain controllers. */
internal class ProtocolCommandSender(
    private val sendTlCommand: suspend (
        command: Int,
        payload: ByteArray,
        allowProtocolProbe: Boolean,
        acceptedStatuses: Set<Int>,
        timeoutMillis: Long,
    ) -> Result<TlPacket>,
    private val sendWmCommand: suspend (
        command: Int,
        payload: ByteArray,
        allowProtocolConfirmation: Boolean,
        timeoutMillis: Long,
    ) -> Result<SimpleSppPacket> = { _, _, _, _ ->
        Result.failure(UnsupportedOperationException("WM commands are unavailable"))
    },
    private val sendRaceCommand: suspend (
        raceId: Int,
        frame: ByteArray,
        timeoutMillis: Long,
    ) -> Result<RacePacket> = { _, _, _ ->
        Result.failure(UnsupportedOperationException("RACE commands are unavailable"))
    },
) {
    suspend fun tl(
        command: Int,
        payload: ByteArray,
        allowProtocolProbe: Boolean = false,
        acceptedStatuses: Set<Int> = SUCCESS_STATUS_ONLY,
        timeoutMillis: Long = COMMAND_TIMEOUT_MS,
    ): Result<TlPacket> =
        sendTlCommand(
            command,
            payload,
            allowProtocolProbe,
            acceptedStatuses,
            timeoutMillis,
        )

    suspend fun wm(
        command: Int,
        payload: ByteArray,
        allowProtocolConfirmation: Boolean = false,
        timeoutMillis: Long = COMMAND_TIMEOUT_MS,
    ): Result<SimpleSppPacket> =
        sendWmCommand(command, payload, allowProtocolConfirmation, timeoutMillis)

    suspend fun race(
        raceId: Int,
        frame: ByteArray,
        timeoutMillis: Long = COMMAND_TIMEOUT_MS,
    ): Result<RacePacket> =
        sendRaceCommand(raceId, frame, timeoutMillis)

    private companion object {
        const val COMMAND_TIMEOUT_MS = 4_000L
        val SUCCESS_STATUS_ONLY = setOf(0)
    }
}
