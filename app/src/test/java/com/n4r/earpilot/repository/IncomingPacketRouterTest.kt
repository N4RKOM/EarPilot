package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.OppoV1Codec
import com.n4r.earpilot.protocol.RawPacketParser
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.TlPacket
import com.n4r.earpilot.transport.HeadsetTransport
import com.n4r.earpilot.transport.TransportEvent
import com.n4r.earpilot.transport.TransportMode
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.util.AppLog
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingPacketRouterTest {
    @Test
    fun routesTlPacketThroughStateAndEffectCallbacks() {
        val fixture = Fixture()
        val packet = phoneFinderPacket()

        fixture.router.handle(
            fixture.transport,
            OppoV1Codec.wrapSingle(packet.serialize()),
        )

        assertEquals(1, fixture.confirmations)
        assertEquals(listOf(PhoneFinderAction.START), fixture.phoneActions)
        val expectedPacket = listOf(packet.serialize().toList())
        assertEquals(expectedPacket, fixture.hearingPackets.map { it.serialize().toList() })
        assertEquals(expectedPacket, fixture.batteryPackets.map { it.first.serialize().toList() })
        assertEquals(expectedPacket, fixture.completedPackets.map { it.serialize().toList() })
        assertEquals(1, fixture.stateUpdates.size)
    }

    @Test
    fun buffersTlFrameUntilTheSecondReadCompletesIt() {
        val fixture = Fixture()
        val frame = OppoV1Codec.wrapSingle(phoneFinderPacket().serialize())
        val splitAt = frame.size / 2

        fixture.router.handle(fixture.transport, frame.copyOfRange(0, splitAt))

        assertTrue(fixture.phoneActions.isEmpty())
        assertTrue(fixture.completedPackets.isEmpty())

        fixture.router.handle(fixture.transport, frame.copyOfRange(splitAt, frame.size))

        assertEquals(listOf(PhoneFinderAction.START), fixture.phoneActions)
        assertEquals(1, fixture.completedPackets.size)
    }

    @Test
    fun resetDiscardsAnIncompleteFrame() {
        val fixture = Fixture()
        val frame = OppoV1Codec.wrapSingle(phoneFinderPacket().serialize())
        val splitAt = frame.size / 2

        fixture.router.handle(fixture.transport, frame.copyOfRange(0, splitAt))
        fixture.router.reset()
        fixture.router.handle(fixture.transport, frame.copyOfRange(splitAt, frame.size))

        assertTrue(fixture.phoneActions.isEmpty())
        assertTrue(fixture.completedPackets.isEmpty())
    }

    @Test
    fun routesUnwrappedTlPacketFromBleExplorer() {
        val fixture = Fixture()

        fixture.router.handle(
            FakeTransport(TransportMode.BLE_EXPLORER),
            phoneFinderPacket().serialize(),
        )

        assertEquals(listOf(PhoneFinderAction.START), fixture.phoneActions)
        assertEquals(1, fixture.completedPackets.size)
    }

    @Test
    fun routesWmAndRaceFramesToTheirDedicatedCallbacks() {
        val fixture = Fixture()
        val wmFrame = byteArrayOf(
            'R'.code.toByte(),
            'M'.code.toByte(),
            'V'.code.toByte(),
            4,
            1,
            0,
            0,
            0,
            0,
        )
        val raceFrame = byteArrayOf(5, 0x5D, 3, 0, 0x34, 0x12, 0x7F)

        fixture.router.handle(fixture.transport, wmFrame)
        fixture.router.handle(fixture.transport, raceFrame)

        assertEquals(listOf(wmFrame.toList()), fixture.wmFrames.map { it.toList() })
        assertEquals(listOf(raceFrame.toList()), fixture.raceFrames.map { it.toList() })
    }

    private class Fixture {
        val transport = FakeTransport()
        var confirmations = 0
        var state = TlHeadsetState()
        val stateUpdates = mutableListOf<TlHeadsetState>()
        val wmFrames = mutableListOf<ByteArray>()
        val raceFrames = mutableListOf<ByteArray>()
        val phoneActions = mutableListOf<PhoneFinderAction>()
        val hearingPackets = mutableListOf<TlPacket>()
        val batteryPackets = mutableListOf<Pair<TlPacket, TlHeadsetState>>()
        val completedPackets = mutableListOf<TlPacket>()
        val router = IncomingPacketRouter(
            parser = RawPacketParser(),
            appLog = AppLog(),
            confirmTlProtocol = {
                confirmations++
                true
            },
            updateTlState = { transform ->
                transform(state).also {
                    state = it
                    stateUpdates += it
                }
            },
            onWmFrame = wmFrames::add,
            onRaceFrame = raceFrames::add,
            onPhoneFinderAction = phoneActions::add,
            onHearingPacket = hearingPackets::add,
            onBatteryPacket = { packet, reducedState ->
                batteryPackets += packet to reducedState
            },
            onEarFitPacket = {},
            completeTlResponse = completedPackets::add,
        )
    }

    private class FakeTransport(
        override val mode: TransportMode = TransportMode.STANDARD_SPP,
    ) : HeadsetTransport {
        override val state = MutableStateFlow<TransportState>(TransportState.Disconnected)
        override val events = MutableSharedFlow<TransportEvent>()

        override suspend fun connect(address: String): Result<Unit> = Result.success(Unit)

        override suspend fun disconnect() = Unit
    }

    private companion object {
        fun phoneFinderPacket() = TlPacket(
            command = 0x0502,
            transferId = 1,
            payload = byteArrayOf(5),
        )
    }
}
