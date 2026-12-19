package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.AirohaHeadsetState
import com.n4r.earpilot.protocol.TlPacket
import com.n4r.earpilot.protocol.TransferIdManager
import com.n4r.earpilot.protocol.WmHeadsetState
import com.n4r.earpilot.transport.HeadsetTransport
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.transport.TransportEvent
import com.n4r.earpilot.transport.TransportMode
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.util.AppLog
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.failureKind
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolCommandDispatcherTest {
    @Test
    fun tlCommandIsRejectedBeforeTransportIsReady() = runBlocking {
        val transport = FakeTransport(TransportState.Disconnected)
        val dispatcher = createDispatcher(transport)

        val result = dispatcher.sendTlCommand(
            command = 0x0106,
            payload = byteArrayOf(),
            allowProtocolProbe = false,
            acceptedStatuses = setOf(0),
            timeoutMillis = 100,
        )

        assertTrue(result.isFailure)
        assertEquals(0, transport.sentFrames.size)
    }

    @Test
    fun air5ProEqualizerAckCompletesOriginalSetCommand() = runBlocking {
        val transport = FakeTransport(TransportState.Ready(ADDRESS))
        val dispatcher = createDispatcher(transport)

        val pending = async {
            dispatcher.sendTlCommand(
                command = TL_SET_EQ_PRESET,
                payload = byteArrayOf(1),
                allowProtocolProbe = false,
                acceptedStatuses = setOf(0),
                timeoutMillis = 1_000,
            )
        }
        yield()

        assertEquals(1, transport.sentFrames.size)
        dispatcher.completeTlResponse(
            TlPacket(
                command = TL_GET_EQ_PRESET_RESPONSE,
                transferId = 0,
                payload = byteArrayOf(0),
            ),
        )

        assertTrue(pending.await().isSuccess)
    }

    @Test
    fun noiseModeRefusedInTheCaseHasItsOwnKind() = runBlocking {
        val dispatcher = createDispatcher(FakeTransport(TransportState.Ready(ADDRESS)))
        val pending = async {
            dispatcher.sendTlCommand(
                command = 0x0404,
                payload = byteArrayOf(1, 1, 8),
                allowProtocolProbe = false,
                acceptedStatuses = setOf(0),
                timeoutMillis = 1_000,
            )
        }
        yield()
        dispatcher.completeTlResponse(TlPacket(command = 0x8404, transferId = 0, payload = byteArrayOf(14)))

        assertEquals(FailureKind.EARBUDS_IN_CASE, pending.await().exceptionOrNull()?.failureKind())
    }

    @Test
    fun cancellingSessionFailsPendingTlCommandWithoutCancellingCaller() = runBlocking {
        val transport = FakeTransport(TransportState.Ready(ADDRESS))
        val dispatcher = createDispatcher(transport)

        val pending = async {
            dispatcher.sendTlCommand(
                command = 0x0106,
                payload = byteArrayOf(),
                allowProtocolProbe = false,
                acceptedStatuses = setOf(0),
                timeoutMillis = 1_000,
            )
        }
        yield()

        dispatcher.cancelPendingResponses()

        val result = pending.await()
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IOException)
    }

    @Test
    fun missingTlResponseReturnsTimeoutFailureInsteadOfCancellingCaller() = runBlocking {
        val transport = FakeTransport(TransportState.Ready(ADDRESS))
        val dispatcher = createDispatcher(transport)

        val result = dispatcher.sendTlCommand(
            command = 0x0205,
            payload = byteArrayOf(),
            allowProtocolProbe = false,
            acceptedStatuses = setOf(0),
            timeoutMillis = 50,
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is java.util.concurrent.TimeoutException)
    }

    private fun createDispatcher(transport: FakeTransport): ProtocolCommandDispatcher {
        var wmState = WmHeadsetState()
        var airohaState = AirohaHeadsetState()
        return ProtocolCommandDispatcher(
            transferIds = TransferIdManager(),
            appLog = AppLog(),
            activeTransport = { transport },
            transportMode = { transport.mode },
            transportState = { transport.state.value },
            protocolFamily = { ProtocolFamily.TL_OPPO_V1 },
            confirmProtocolFamily = { true },
            wmState = { wmState },
            updateWmState = { wmState = it },
            airohaState = { airohaState },
            updateAirohaState = { airohaState = it },
        )
    }

    private class FakeTransport(
        initialState: TransportState,
    ) : HeadsetTransport {
        override val mode = TransportMode.STANDARD_SPP
        override val state = MutableStateFlow(initialState)
        override val events = MutableSharedFlow<TransportEvent>()
        val sentFrames = mutableListOf<ByteArray>()

        override suspend fun connect(address: String): Result<Unit> = Result.success(Unit)

        override suspend fun disconnect() = Unit

        override suspend fun send(bytes: ByteArray): Result<Unit> {
            sentFrames += bytes
            return Result.success(Unit)
        }
    }

    private companion object {
        const val ADDRESS = "00:11:22:33:44:55"
        const val TL_SET_EQ_PRESET = 0x0406
        const val TL_GET_EQ_PRESET_RESPONSE = 0x810F
    }
}
