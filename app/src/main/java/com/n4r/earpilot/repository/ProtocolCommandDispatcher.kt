package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.AirohaHeadsetState
import com.n4r.earpilot.protocol.AirohaRaceCodec
import com.n4r.earpilot.protocol.OppoV1Codec
import com.n4r.earpilot.protocol.RacePacket
import com.n4r.earpilot.protocol.SimpleSppCodec
import com.n4r.earpilot.protocol.SimpleSppPacket
import com.n4r.earpilot.protocol.TlPacket
import com.n4r.earpilot.protocol.TransferIdManager
import com.n4r.earpilot.protocol.WmHeadsetState
import com.n4r.earpilot.transport.HeadsetTransport
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.transport.ProtocolRoutingPolicy
import com.n4r.earpilot.transport.TransportMode
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.util.AppFailure
import com.n4r.earpilot.util.AppIoFailure
import com.n4r.earpilot.util.AppLog
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.fail
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

internal class ProtocolCommandDispatcher(
    private val transferIds: TransferIdManager,
    private val appLog: AppLog,
    private val activeTransport: () -> HeadsetTransport,
    private val transportMode: () -> TransportMode,
    private val transportState: () -> TransportState,
    private val protocolFamily: () -> ProtocolFamily,
    private val confirmProtocolFamily: (ProtocolFamily) -> Boolean,
    private val wmState: () -> WmHeadsetState,
    private val updateWmState: (WmHeadsetState) -> Unit,
    private val airohaState: () -> AirohaHeadsetState,
    private val updateAirohaState: (AirohaHeadsetState) -> Unit,
) {
    private val pendingTlResponses =
        ConcurrentHashMap<Int, CompletableDeferred<TlPacket>>()
    private val pendingWmResponses =
        ConcurrentHashMap<Int, CompletableDeferred<SimpleSppPacket>>()
    private val pendingRaceResponses =
        ConcurrentHashMap<Int, CompletableDeferred<RacePacket>>()
    private var wmSequence = 0

    fun handleWmFrame(frame: ByteArray) {
        val packet = SimpleSppCodec.decode(frame) ?: return
        if (!packet.crcValid) {
            appLog.error("WM SimpleSpp frame rejected: CRC16 mismatch")
            return
        }
        if (!confirmProtocolFamily(ProtocolFamily.WM_SIMPLE_SPP)) return
        updateWmState(wmState().copy(protocolDetected = true))
        wmSequence = (packet.sequence + 1) and 0xFF
        if (packet.command == SimpleSppCodec.COMMAND_NOTIFICATION) {
            updateWmState(
                SimpleSppCodec.parseSettings(
                    byteArrayOf(SimpleSppCodec.STATUS_OK.toByte()) + packet.payload,
                    wmState(),
                ),
            )
        }
        pendingWmResponses.remove(packet.command)?.complete(packet)
    }

    fun handleRaceFrame(frame: ByteArray) {
        val packet = AirohaRaceCodec.decode(frame) ?: return
        if (!confirmProtocolFamily(ProtocolFamily.LD_AIROHA_RACE)) return
        updateAirohaState(AirohaRaceCodec.reduce(airohaState(), packet))
        pendingRaceResponses.remove(packet.raceId)?.complete(packet)
    }

    fun completeTlResponse(packet: TlPacket) {
        if (!packet.isResponse) return
        val exact = pendingTlResponses.remove(
            packetKey(packet.requestCommand, packet.transferId),
        )
        val air5ProEqAck = if (
            exact == null &&
            packet.command == TL_GET_EQ_PRESET_RESPONSE &&
            packet.payload.size == 1
        ) {
            pendingTlResponses.remove(packetKey(TL_SET_EQ_PRESET, packet.transferId))
        } else {
            null
        }
        (exact ?: air5ProEqAck)?.complete(packet)
    }

    suspend fun sendWmCommand(
        command: Int,
        payload: ByteArray,
        allowProtocolConfirmation: Boolean,
        timeoutMillis: Long,
    ): Result<SimpleSppPacket> {
        if (transportState() !is TransportState.Ready) {
            return Result.failure(AppFailure(FailureKind.CONNECTION, "Наушники не подключены"))
        }
        if (transportMode() != TransportMode.STANDARD_SPP) {
            return Result.failure(IllegalStateException("Для WM требуется Standard SPP"))
        }
        if (
            !ProtocolRoutingPolicy.canSend(
                confirmed = protocolFamily(),
                target = ProtocolFamily.WM_SIMPLE_SPP,
                explicitConfirmation = allowProtocolConfirmation,
            )
        ) {
            return Result.failure(
                AppFailure(FailureKind.PROTOCOL, "Протокол WM не подтверждён для этого устройства"),
            )
        }
        val waiter = CompletableDeferred<SimpleSppPacket>()
        pendingWmResponses.put(command, waiter)
            ?.completeExceptionally(IllegalStateException("WM command 0x%02X was superseded".format(command)))
        val frame = SimpleSppCodec.encode(command, wmSequence, payload)
        appLog.info("Typed WM command 0x%02X sequence=%d".format(command, wmSequence))
        wmSequence = (wmSequence + 1) and 0xFF
        return try {
            activeTransport().send(frame).getOrThrow()
            Result.success(
                awaitResponse(waiter, timeoutMillis) { "WM command 0x%02X timed out".format(command) },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            appLog.error(
                "WM command 0x%02X failed: %s".format(
                    command,
                    error.message ?: error.javaClass.simpleName,
                ),
            )
            Result.failure(error)
        } finally {
            pendingWmResponses.remove(command, waiter)
        }
    }

    suspend fun sendRaceCommand(
        raceId: Int,
        frame: ByteArray,
        timeoutMillis: Long,
    ): Result<RacePacket> {
        if (transportState() !is TransportState.Ready) {
            return Result.failure(AppFailure(FailureKind.CONNECTION, "Наушники не подключены"))
        }
        if (
            transportMode() != TransportMode.AIROHA_SPP ||
            protocolFamily() != ProtocolFamily.LD_AIROHA_RACE
        ) {
            return Result.failure(
                IllegalStateException("Для LD требуется подтверждённый Airoha SPP"),
            )
        }
        val waiter = CompletableDeferred<RacePacket>()
        pendingRaceResponses.put(raceId, waiter)
            ?.completeExceptionally(IllegalStateException("RACE command 0x%04X was superseded".format(raceId)))
        appLog.info("Typed Airoha RACE command 0x%04X".format(raceId))
        return try {
            activeTransport().send(frame).getOrThrow()
            Result.success(
                awaitResponse(waiter, timeoutMillis) { "RACE command 0x%04X timed out".format(raceId) },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            appLog.error(
                "RACE command 0x%04X failed: %s".format(
                    raceId,
                    error.message ?: error.javaClass.simpleName,
                ),
            )
            Result.failure(error)
        } finally {
            pendingRaceResponses.remove(raceId, waiter)
        }
    }

    suspend fun sendTlCommand(
        command: Int,
        payload: ByteArray,
        allowProtocolProbe: Boolean,
        acceptedStatuses: Set<Int>,
        timeoutMillis: Long,
    ): Result<TlPacket> {
        val address = (transportState() as? TransportState.Ready)?.address
            ?: return Result.failure(AppFailure(FailureKind.CONNECTION, "Наушники не подключены"))
        if (transportMode() != TransportMode.STANDARD_SPP) {
            return Result.failure(
                IllegalStateException("Для команд TL требуется Standard SPP"),
            )
        }
        if (
            !ProtocolRoutingPolicy.canSend(
                confirmed = protocolFamily(),
                target = ProtocolFamily.TL_OPPO_V1,
                explicitConfirmation = allowProtocolProbe,
            )
        ) {
            return Result.failure(
                AppFailure(FailureKind.PROTOCOL, "Протокол TL не подтверждён для этого MAC-адреса"),
            )
        }
        if (
            allowProtocolProbe &&
            protocolFamily() !in setOf(ProtocolFamily.UNKNOWN, ProtocolFamily.TL_OPPO_V1)
        ) {
            return Result.failure(
                AppFailure(
                    FailureKind.PROTOCOL,
                    "TL-проба запрещена: подтверждён протокол ${protocolFamily().title}",
                ),
            )
        }
        val transferId = transferIds.next(address)
        val packet = TlPacket(command, transferId, payload)
        val frame = OppoV1Codec.wrapSingle(packet.serialize())
        val responseKey = packetKey(command, transferId)
        val waiter = CompletableDeferred<TlPacket>()
        pendingTlResponses[responseKey] = waiter
        appLog.info("Typed TL command 0x%04X transfer=%d".format(command, transferId))

        return try {
            activeTransport().send(frame).getOrThrow()
            val response = awaitResponse(waiter, timeoutMillis) {
                "TL command 0x%04X timed out".format(command)
            }
            val status = response.payload.firstOrNull()?.toInt()?.and(0xFF)
                ?: error("TL response has no status byte")
            if (status !in acceptedStatuses) {
                val message = "TL command 0x%04X failed with status %d".format(command, status)
                if (command == TL_SET_NOISE_REDUCTION && status == TL_STATUS_IN_CASE) {
                    fail(FailureKind.EARBUDS_IN_CASE, message)
                }
                error(message)
            }
            if (status == 0) {
                appLog.info("TL command 0x%04X acknowledged".format(command))
            } else {
                appLog.info(
                    (
                        "TL command 0x%04X returned provisional status %d; " +
                            "exact read-back is required"
                    ).format(command, status),
                )
            }
            Result.success(response)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            appLog.error(
                "TL command 0x%04X failed: %s".format(
                    command,
                    error.message ?: error.javaClass.simpleName,
                ),
            )
            Result.failure(error)
        } finally {
            pendingTlResponses.remove(responseKey)
        }
    }

    /**
     * Fails every waiting command with an ordinary I/O error. Cancelling the deferreds
     * would throw CancellationException into callers whose own jobs are still active,
     * silently ending them and skipping their result handling.
     */
    fun cancelPendingResponses() {
        val error = AppIoFailure(FailureKind.CONNECTION, "Сеанс Bluetooth завершён до ответа наушников")
        pendingTlResponses.values.forEach { it.completeExceptionally(error) }
        pendingTlResponses.clear()
        pendingWmResponses.values.forEach { it.completeExceptionally(error) }
        pendingWmResponses.clear()
        pendingRaceResponses.values.forEach { it.completeExceptionally(error) }
        pendingRaceResponses.clear()
    }

    fun resetSession() {
        cancelPendingResponses()
        wmSequence = 0
    }

    /**
     * A missing response is an ordinary command failure. withTimeout would throw
     * TimeoutCancellationException, a CancellationException that the callers rethrow,
     * so every timeout silently ended the calling coroutine without any result.
     */
    private suspend fun <T> awaitResponse(
        waiter: CompletableDeferred<T>,
        timeoutMillis: Long,
        message: () -> String,
    ): T = withTimeoutOrNull(timeoutMillis) { waiter.await() } ?: throw TimeoutException(message())

    private fun packetKey(command: Int, transferId: Int): Int =
        ((transferId and 0xFF) shl 16) or (command and 0x7FFF)

    private companion object {
        const val TL_GET_EQ_PRESET_RESPONSE = 0x810F
        const val TL_SET_EQ_PRESET = 0x0406
        const val TL_SET_NOISE_REDUCTION = 0x0404

        /** Air 5 Pro answers a noise mode change with this while the earbuds are in the case. */
        const val TL_STATUS_IN_CASE = 14
    }
}
