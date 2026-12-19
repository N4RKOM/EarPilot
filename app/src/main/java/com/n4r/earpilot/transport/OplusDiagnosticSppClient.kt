package com.n4r.earpilot.transport

import android.annotation.SuppressLint
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import com.n4r.earpilot.protocol.DiagnosticEar
import com.n4r.earpilot.protocol.ExtendedDiagnosticState
import com.n4r.earpilot.protocol.OppoV1Codec
import com.n4r.earpilot.protocol.RawPacketParser
import com.n4r.earpilot.protocol.RawPacketStreamDecoder
import com.n4r.earpilot.protocol.RecognizedPacket
import com.n4r.earpilot.protocol.TlExtendedDiagnosticCodec
import com.n4r.earpilot.protocol.TlPacket
import com.n4r.earpilot.util.AppIoFailure
import com.n4r.earpilot.util.AppLog
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.runSuspendCatching
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

/**
 * The original Oplus SupportDeviceConfig assigns Air 5 Pro a second RFCOMM UUID.
 * Normal RLME controls remain on standard SPP (0x1101); only the manual service
 * diagnostic uses this isolated Oplus socket.
 */
@Singleton
@SuppressLint("MissingPermission")
class OplusDiagnosticSppTransport @Inject constructor(
    @ApplicationContext context: Context,
) : ClassicSppTransport(context) {
    override val serviceUuid: UUID = OPLUS_DIAGNOSTIC_SPP_UUID

    companion object {
        val OPLUS_DIAGNOSTIC_SPP_UUID: UUID =
            UUID.fromString("0000079A-D102-11E1-9B23-00025B00A5A5")
    }
}

internal sealed interface OplusDiagnosticSessionStep {
    data class Send(
        val command: String,
        val ear: DiagnosticEar? = null,
    ) : OplusDiagnosticSessionStep

    data class Pause(val durationMillis: Long) : OplusDiagnosticSessionStep
}

internal object OplusDiagnosticSessionPlan {
    val readSteps: List<OplusDiagnosticSessionStep> = buildList {
        DiagnosticEar.entries.forEach { ear ->
            add(OplusDiagnosticSessionStep.Send(TlExtendedDiagnosticCodec.SWITCH_EAR, ear))
            add(OplusDiagnosticSessionStep.Pause(ROLE_SETTLE_MS))
            TlExtendedDiagnosticCodec.air5ProReadOnlyCommands.forEach { command ->
                add(OplusDiagnosticSessionStep.Pause(COMMAND_GAP_MS))
                add(OplusDiagnosticSessionStep.Send(command))
            }
        }
    }

    const val EXIT_SETTLE_MS = 250L
    private const val ROLE_SETTLE_MS = 250L
    private const val COMMAND_GAP_MS = 100L
}

internal class OplusDiagnosticSessionRunner(
    private val sendCommand: suspend (String, DiagnosticEar?) -> TlPacket,
    private val sendBestEffort: suspend (String) -> Unit,
    private val pause: suspend (Long) -> Unit,
    private val onExitFailure: (Throwable) -> Unit,
) {
    suspend fun read(): ExtendedDiagnosticState {
        var state = ExtendedDiagnosticState()
        var sessionEntered = false
        var operationError: Throwable? = null
        try {
            state = enter(state).also { sessionEntered = true }
            OplusDiagnosticSessionPlan.readSteps.forEach { step ->
                when (step) {
                    is OplusDiagnosticSessionStep.Pause -> pause(step.durationMillis)
                    is OplusDiagnosticSessionStep.Send -> {
                        state = reduce(state, sendCommand(step.command, step.ear))
                    }
                }
            }
            return state
        } catch (error: Throwable) {
            operationError = error
            throw error
        } finally {
            withContext(NonCancellable) {
                leave(sessionEntered)
                    .onFailure { exitError ->
                        onExitFailure(exitError)
                        operationError?.addSuppressed(exitError)
                    }
            }
        }
    }

    private suspend fun enter(state: ExtendedDiagnosticState): ExtendedDiagnosticState = try {
        reduce(state, sendCommand(TlExtendedDiagnosticCodec.ENTER, null))
    } catch (error: Throwable) {
        if (error is TimeoutCancellationException || error.cause is TimeoutCancellationException) {
            throw UnsupportedOperationException(
                "Служебный Oplus SPP-канал работает, но наушники не " +
                    "поддерживают команду диагностики 0x0F03",
                error,
            )
        }
        throw error
    }

    private suspend fun leave(sessionEntered: Boolean): Result<Unit> =
        if (sessionEntered) {
            runCatching {
                sendCommand(TlExtendedDiagnosticCodec.EXIT, null)
                Unit
            }
        } else {
            // If the enter ACK was lost, firmware could still have changed mode.
            // Transmit EXIT without adding a second response timeout.
            runCatching {
                sendBestEffort(TlExtendedDiagnosticCodec.EXIT)
                pause(OplusDiagnosticSessionPlan.EXIT_SETTLE_MS)
            }
        }

    private fun reduce(
        state: ExtendedDiagnosticState,
        response: TlPacket,
    ): ExtendedDiagnosticState = TlExtendedDiagnosticCodec.reduce(state, response.payload)
}

@Singleton
class OplusDiagnosticSppClient @Inject constructor(
    private val transport: OplusDiagnosticSppTransport,
    private val parser: RawPacketParser,
    private val appLog: AppLog,
) {
    private val operationMutex = Mutex()
    private val decoder = RawPacketStreamDecoder(parser)
    private var responseWaiter: CompletableDeferred<TlPacket>? = null
    private var expectedResponseCommand: Int? = null
    private var expectedTransferId: Int? = null
    private var nextTransferId = 0

    suspend fun readExtendedDiagnostics(address: String): Result<ExtendedDiagnosticState> =
        operationMutex.withLock { readWithConnectedTransport(address) }

    private suspend fun readWithConnectedTransport(
        address: String,
    ): Result<ExtendedDiagnosticState> = coroutineScope {
        val eventJob = launch(start = CoroutineStart.UNDISPATCHED) {
            transport.events.collect(::handleEvent)
        }
        try {
            runSuspendCatching {
                openTransport(address)
                probeTransport()
                createSessionRunner().read()
            }
        } finally {
            withContext(NonCancellable) {
                responseWaiter?.cancel()
                responseWaiter = null
                expectedResponseCommand = null
                expectedTransferId = null
                decoder.reset()
                try {
                    transport.disconnect()
                } finally {
                    eventJob.cancelAndJoin()
                }
            }
        }
    }

    private suspend fun openTransport(address: String) {
        decoder.reset()
        nextTransferId = 0
        appLog.info("Opening isolated Oplus diagnostic RFCOMM socket")
        // withTimeout would surface as a cancellation instead of a diagnostic failure.
        withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
            transport.connect(address).getOrThrow()
        } ?: throw AppIoFailure(FailureKind.NO_RESPONSE, "Служебный Oplus SPP-канал не открылся: timed out")
    }

    private suspend fun probeTransport() {
        // Verify that this model-specific RFCOMM service accepts an ordinary,
        // read-only TL query before entering the diagnostic session.
        appLog.info("Probing Oplus SPP with the read-only TL capabilities request")
        val probe = sendTlRequest(TL_GET_CAPABILITIES, byteArrayOf())
        check(probe.payload.firstOrNull()?.toInt() == 0) {
            "Служебный Oplus SPP-канал отклонил проверочный TL-запрос"
        }
        delay(INIT_SETTLE_MS)
    }

    private fun createSessionRunner() = OplusDiagnosticSessionRunner(
        sendCommand = ::send,
        sendBestEffort = { command ->
            sendWithoutResponse(
                command = TlExtendedDiagnosticCodec.REQUEST_COMMAND,
                payload = TlExtendedDiagnosticCodec.requestPayload(command),
            )
        },
        pause = { durationMillis -> delay(durationMillis) },
        onExitFailure = { exitError ->
            appLog.error(
                "Unable to leave Oplus SPP diagnostic session: " +
                    (exitError.message ?: exitError.javaClass.simpleName),
            )
        },
    )

    private suspend fun send(command: String, ear: DiagnosticEar? = null): TlPacket {
        val response = sendTlRequest(
            command = TlExtendedDiagnosticCodec.REQUEST_COMMAND,
            payload = TlExtendedDiagnosticCodec.requestPayload(command, ear),
        )
        val parsed = TlExtendedDiagnosticCodec.parse(response.payload)
        check(parsed.command == command) {
            "Наушники ответили на другую диагностическую команду: ${parsed.command ?: "без имени"}"
        }
        check(parsed.succeeded != false) { "Наушники отклонили диагностическую команду $command" }
        return response
    }

    private suspend fun sendTlRequest(command: Int, payload: ByteArray): TlPacket {
        val transferId = nextTransferId.also { nextTransferId = (it + 1) and 0xFF }
        val responseCommand = command or 0x8000
        val packet = TlPacket(command = command, transferId = transferId, payload = payload)
        val frame = OppoV1Codec.wrapSingle(packet.serialize())
        val waiter = CompletableDeferred<TlPacket>()
        expectedResponseCommand = responseCommand
        expectedTransferId = transferId
        responseWaiter = waiter
        appLog.info("Oplus SPP TL request: 0x${command.toString(16).padStart(4, '0')} transfer=$transferId")
        transport.send(frame).getOrThrow()
        return try {
            withTimeout(RESPONSE_TIMEOUT_MS) { waiter.await() }
        } catch (error: TimeoutCancellationException) {
            throw IllegalStateException(
                "Наушники не ответили на TL 0x${command.toString(16).padStart(4, '0')} " +
                    "через служебный Oplus SPP-канал",
                error,
            )
        } finally {
            if (responseWaiter === waiter) responseWaiter = null
            if (expectedResponseCommand == responseCommand) expectedResponseCommand = null
            if (expectedTransferId == transferId) expectedTransferId = null
        }
    }

    private suspend fun sendWithoutResponse(command: Int, payload: ByteArray) {
        val transferId = nextTransferId.also { nextTransferId = (it + 1) and 0xFF }
        val packet = TlPacket(command = command, transferId = transferId, payload = payload)
        val frame = OppoV1Codec.wrapSingle(packet.serialize())
        appLog.info(
            "Oplus SPP best-effort TL request: " +
                "0x${command.toString(16).padStart(4, '0')} transfer=$transferId",
        )
        transport.send(frame).getOrThrow()
    }

    private fun handleEvent(event: TransportEvent) {
        when (event) {
            is TransportEvent.Log -> appLog.info("[Oplus diagnostic SPP] ${event.message}")
            is TransportEvent.RawTx -> appLog.rawTx(event.bytes)
            is TransportEvent.RawRx -> {
                appLog.rawRx(event.bytes)
                val result = decoder.feed(event.bytes)
                result.frames.forEach { frame ->
                    val packet = frame.logicalPacket as? RecognizedPacket.RealmeTl ?: return@forEach
                    if (
                        packet.command == expectedResponseCommand &&
                        packet.transferId == expectedTransferId
                    ) {
                        responseWaiter?.complete(
                            TlPacket(packet.command, packet.transferId, packet.payload),
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000L
        const val RESPONSE_TIMEOUT_MS = 5_000L
        const val INIT_SETTLE_MS = 150L
        const val TL_GET_CAPABILITIES = 0x0100
    }
}
