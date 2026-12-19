package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.*
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.transport.TransportMode
import com.n4r.earpilot.transport.TransportState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolSessionControllerTest {
    @Test
    fun unknownProtocolCannotSynchronize() = runBlocking {
        val fixture = Fixture()

        val result = fixture.controller.syncKnownProtocol()

        assertTrue(result.isFailure)
        assertTrue(fixture.tlCommands.isEmpty())
        assertTrue(fixture.wmCommands.isEmpty())
        assertTrue(fixture.raceCommands.isEmpty())
    }

    @Test
    fun confirmedTlProbeDelegatesFullSynchronization() = runBlocking {
        val fixture = Fixture()
        fixture.onTlCommand = { request ->
            fixture.tlState.value = fixture.tlState.value.copy(protocolDetected = true)
            Result.success(tlResponse(request.command))
        }

        val result = fixture.controller.confirmAndProbeTlProtocol()

        assertTrue(result.isSuccess)
        assertEquals(listOf(TL_GET_CAPABILITIES), fixture.tlCommands.map { it.command })
        assertTrue(fixture.tlCommands.single().allowProtocolProbe)
        assertEquals(listOf(ProtocolFamily.TL_OPPO_V1), fixture.confirmations)
        assertEquals(0, fixture.tlFullSyncCalls)
        assertEquals(1, fixture.tlCurrentCapabilitySyncCalls)
    }

    @Test
    fun automaticSetupDetectsTlBeforeTryingWm() = runBlocking {
        val fixture = Fixture(initialTransportState = TransportState.Ready(ADDRESS))
        fixture.onTlCommand = { request ->
            fixture.tlState.value = fixture.tlState.value.copy(protocolDetected = true)
            Result.success(tlResponse(request.command))
        }

        val result = fixture.controller.detectAndSyncProtocol()

        assertTrue(result.isSuccess)
        assertEquals(ProtocolFamily.TL_OPPO_V1, result.getOrThrow())
        assertEquals(listOf(TL_GET_CAPABILITIES), fixture.tlCommands.map { it.command })
        assertTrue(fixture.wmCommands.isEmpty())
        assertEquals(listOf(ProtocolFamily.TL_OPPO_V1), fixture.confirmations)
        assertEquals(0, fixture.tlFullSyncCalls)
        assertEquals(1, fixture.tlCurrentCapabilitySyncCalls)
    }

    @Test
    fun automaticSetupFallsBackToWmWhenTlDoesNotRespond() = runBlocking {
        val fixture = Fixture(initialTransportState = TransportState.Ready(ADDRESS))
        fixture.onTlCommand = { Result.failure(IllegalStateException("no TL response")) }
        val deviceChallenge = ByteArray(16) { (it + 5).toByte() }
        fixture.onWmCommand = { request ->
            when (request.command) {
                SimpleSppCodec.COMMAND_AUTH_CHALLENGE -> Result.success(
                    wmResponse(
                        request.command,
                        byteArrayOf(0) + SimpleSppCodec.hmacSha256(request.payload) + deviceChallenge,
                    ),
                )
                SimpleSppCodec.COMMAND_AUTH_RESPONSE -> Result.success(
                    wmResponse(
                        request.command,
                        byteArrayOf(0, SimpleSppCodec.AUTH_RESPONSE_MARKER.toByte()),
                    ),
                )
                SimpleSppCodec.COMMAND_READ_SETTINGS ->
                    Result.success(wmResponse(request.command, byteArrayOf(0)))
                else -> Result.failure(IllegalArgumentException("Unexpected WM command"))
            }
        }

        val result = fixture.controller.detectAndSyncProtocol()

        assertTrue(result.isSuccess)
        assertEquals(ProtocolFamily.WM_SIMPLE_SPP, result.getOrThrow())
        assertEquals(1, fixture.tlCommands.size)
        assertEquals(
            listOf(
                SimpleSppCodec.COMMAND_AUTH_CHALLENGE,
                SimpleSppCodec.COMMAND_AUTH_RESPONSE,
                SimpleSppCodec.COMMAND_READ_SETTINGS,
            ),
            fixture.wmCommands.map { it.command },
        )
        assertEquals(listOf(ProtocolFamily.WM_SIMPLE_SPP), fixture.confirmations.distinct())
    }

    @Test
    fun automaticSetupLeavesUnknownDeviceUnconfirmedWhenBothChecksFail() = runBlocking {
        val fixture = Fixture(initialTransportState = TransportState.Ready(ADDRESS))
        fixture.onTlCommand = { Result.failure(IllegalStateException("no TL response")) }
        fixture.onWmCommand = { Result.failure(IllegalStateException("no WM response")) }

        val result = fixture.controller.detectAndSyncProtocol()

        assertTrue(result.isFailure)
        assertEquals(ProtocolFamily.UNKNOWN, fixture.family.value)
        assertTrue(fixture.confirmations.isEmpty())
        assertEquals(1, fixture.tlCommands.size)
        assertEquals(1, fixture.wmCommands.size)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("автоматически определить"))
    }

    @Test
    fun automaticSetupReusesSavedFamilyWithoutProbingOtherProtocols() = runBlocking {
        val fixture = Fixture(
            initialFamily = ProtocolFamily.TL_OPPO_V1,
            initialTransportState = TransportState.Ready(ADDRESS),
        )

        val result = fixture.controller.detectAndSyncProtocol()

        assertTrue(result.isSuccess)
        assertEquals(ProtocolFamily.TL_OPPO_V1, result.getOrThrow())
        assertEquals(1, fixture.tlFullSyncCalls)
        assertTrue(fixture.tlCommands.isEmpty())
        assertTrue(fixture.wmCommands.isEmpty())
    }

    @Test
    fun automaticSetupUsesFastSyncWhenSavedTlCapabilitiesExist() = runBlocking {
        val fixture = Fixture(
            initialFamily = ProtocolFamily.TL_OPPO_V1,
            initialTransportState = TransportState.Ready(ADDRESS),
            initialTlState = TlHeadsetState(capabilities = TlCapabilities(setOf(1, 8))),
        )

        val result = fixture.controller.detectAndSyncProtocol()

        assertTrue(result.isSuccess)
        assertEquals(0, fixture.tlFullSyncCalls)
        assertEquals(1, fixture.tlStartupSyncCalls)
        assertTrue(fixture.tlCommands.isEmpty())
    }

    @Test
    fun repeatedAutomaticSetupDoesNotSynchronizeAnAlreadyReadyTlSession() = runBlocking {
        val fixture = Fixture(
            initialFamily = ProtocolFamily.TL_OPPO_V1,
            initialTransportState = TransportState.Ready(ADDRESS),
            initialTlState = TlHeadsetState(
                protocolDetected = true,
                sessionSynchronized = true,
                capabilities = TlCapabilities(setOf(1, 8)),
            ),
        )

        val result = fixture.controller.detectAndSyncProtocol()

        assertTrue(result.isSuccess)
        assertEquals(0, fixture.tlFullSyncCalls)
        assertEquals(0, fixture.tlStartupSyncCalls)
        assertTrue(fixture.tlCommands.isEmpty())
    }

    @Test
    fun wmAuthenticationVerifiesBothHmacDirectionsAndReadsSettings() = runBlocking {
        val fixture = Fixture()
        val deviceChallenge = ByteArray(16) { (it + 3).toByte() }
        fixture.onWmCommand = { request ->
            when (request.command) {
                SimpleSppCodec.COMMAND_AUTH_CHALLENGE -> {
                    val payload = byteArrayOf(0) +
                        SimpleSppCodec.hmacSha256(request.payload) +
                        deviceChallenge
                    Result.success(wmResponse(request.command, payload))
                }
                SimpleSppCodec.COMMAND_AUTH_RESPONSE -> {
                    val expected = byteArrayOf(SimpleSppCodec.AUTH_RESPONSE_MARKER.toByte()) +
                        SimpleSppCodec.hmacSha256(deviceChallenge)
                    assertEquals(expected.toList(), request.payload.toList())
                    Result.success(
                        wmResponse(
                            request.command,
                            byteArrayOf(0, SimpleSppCodec.AUTH_RESPONSE_MARKER.toByte()),
                        ),
                    )
                }
                SimpleSppCodec.COMMAND_READ_SETTINGS ->
                    Result.success(wmResponse(request.command, byteArrayOf(0)))
                else -> Result.failure(IllegalArgumentException("Unexpected WM command"))
            }
        }

        val result = fixture.controller.authenticateAndReadWm()

        assertTrue(result.isSuccess)
        assertTrue(fixture.wmState.value.protocolDetected)
        assertTrue(fixture.wmState.value.authenticated)
        assertEquals(
            listOf(
                SimpleSppCodec.COMMAND_AUTH_CHALLENGE,
                SimpleSppCodec.COMMAND_AUTH_RESPONSE,
                SimpleSppCodec.COMMAND_READ_SETTINGS,
            ),
            fixture.wmCommands.map { it.command },
        )
        assertTrue(fixture.wmCommands.first().allowProtocolConfirmation)
        assertEquals(listOf(ProtocolFamily.WM_SIMPLE_SPP), fixture.confirmations)
    }

    @Test
    fun extendedDiagnosticFailureIsReflectedInTlState() = runBlocking {
        val fixture = Fixture(
            initialFamily = ProtocolFamily.TL_OPPO_V1,
            initialTransportState = TransportState.Ready(ADDRESS),
        )
        fixture.onExtendedDiagnostics = {
            Result.failure(IllegalStateException("diagnostic link failed"))
        }

        val result = fixture.controller.requestTlExtendedDiagnostics()

        assertTrue(result.isFailure)
        val error = fixture.tlState.value.extendedDiagnostics.lastError
            as ExtendedDiagnosticError.Transport
        assertEquals("diagnostic link failed", error.message)
        assertEquals(listOf(ADDRESS), fixture.diagnosticAddresses)
    }

    @Test
    fun airohaOverviewUsesTheSafeReadOnlyCommandSequence() = runBlocking {
        val fixture = Fixture(
            initialMode = TransportMode.AIROHA_SPP,
            initialFamily = ProtocolFamily.LD_AIROHA_RACE,
        )

        val result = fixture.controller.requestAirohaOverview()

        assertTrue(result.isSuccess)
        assertEquals(
            listOf(
                AirohaRaceCodec.ID_AVAILABLE_DESTINATIONS,
                AirohaRaceCodec.ID_NVKEY_READ_FULL,
                AirohaRaceCodec.ID_BLUETOOTH_BATTERY,
                AirohaRaceCodec.ID_HOST_AUDIO_MMI_ENUM,
            ),
            fixture.raceCommands.map { it.raceId },
        )
    }

    private class Fixture(
        initialMode: TransportMode = TransportMode.STANDARD_SPP,
        initialFamily: ProtocolFamily = ProtocolFamily.UNKNOWN,
        initialTransportState: TransportState = TransportState.Disconnected,
        initialTlState: TlHeadsetState = TlHeadsetState(),
    ) {
        val mode = MutableStateFlow(initialMode)
        val family = MutableStateFlow(initialFamily)
        val transportState = MutableStateFlow(initialTransportState)
        val tlState = MutableStateFlow(initialTlState)
        val wmState = MutableStateFlow(WmHeadsetState())
        val airohaState = MutableStateFlow(AirohaHeadsetState())
        val confirmations = mutableListOf<ProtocolFamily>()
        val tlCommands = mutableListOf<TlCommand>()
        val wmCommands = mutableListOf<WmCommand>()
        val raceCommands = mutableListOf<RaceCommand>()
        val diagnosticAddresses = mutableListOf<String>()
        var tlFullSyncCalls = 0
        var tlCurrentCapabilitySyncCalls = 0
        var tlStartupSyncCalls = 0
        var onTlCommand: suspend (TlCommand) -> Result<TlPacket> = {
            Result.success(tlResponse(it.command))
        }
        var onWmCommand: suspend (WmCommand) -> Result<SimpleSppPacket> = {
            Result.failure(UnsupportedOperationException("WM command not configured"))
        }
        var onRaceCommand: suspend (RaceCommand) -> Result<RacePacket> = {
            Result.success(RacePacket(type = 0, raceId = it.raceId, payload = byteArrayOf(0)))
        }
        var onExtendedDiagnostics: suspend (String) -> Result<ExtendedDiagnosticState> = {
            Result.success(ExtendedDiagnosticState())
        }
        val controller = ProtocolSessionController(
            mode = mode,
            protocolFamily = family,
            transportState = transportState,
            tlState = tlState,
            wmState = wmState,
            airohaState = airohaState,
            confirmProtocolFamily = {
                confirmations += it
                family.value = it
                true
            },
            requestTlAll = {
                tlFullSyncCalls++
                Result.success(Unit)
            },
            requestTlAllWithCurrentCapabilities = {
                tlCurrentCapabilitySyncCalls++
                Result.success(Unit)
            },
            requestTlStartupSync = {
                tlStartupSyncCalls++
                Result.success(Unit)
            },
            commands = ProtocolCommandSender(
                sendTlCommand = { command, payload, allowProbe, statuses, timeout ->
                    val request = TlCommand(command, payload, allowProbe, statuses, timeout)
                    tlCommands += request
                    onTlCommand(request)
                },
                sendWmCommand = { command, payload, allowConfirmation, timeout ->
                    val request = WmCommand(command, payload, allowConfirmation, timeout)
                    wmCommands += request
                    onWmCommand(request)
                },
                sendRaceCommand = { raceId, frame, timeout ->
                    val request = RaceCommand(raceId, frame, timeout)
                    raceCommands += request
                    onRaceCommand(request)
                },
            ),
            readExtendedDiagnostics = { address ->
                diagnosticAddresses += address
                onExtendedDiagnostics(address)
            },
        )
    }

    private data class TlCommand(
        val command: Int,
        val payload: ByteArray,
        val allowProtocolProbe: Boolean,
        val acceptedStatuses: Set<Int>,
        val timeoutMillis: Long,
    )

    private data class WmCommand(
        val command: Int,
        val payload: ByteArray,
        val allowProtocolConfirmation: Boolean,
        val timeoutMillis: Long,
    )

    private data class RaceCommand(
        val raceId: Int,
        val frame: ByteArray,
        val timeoutMillis: Long,
    )

    private companion object {
        const val TL_GET_CAPABILITIES = 0x0100
        const val ADDRESS = "00:11:22:33:44:55"

        fun tlResponse(command: Int) = TlPacket(
            command = command or 0x8000,
            transferId = 1,
            payload = byteArrayOf(0),
        )

        fun wmResponse(command: Int, payload: ByteArray) = SimpleSppPacket(
            command = command,
            sequence = 1,
            payload = payload,
            crcValid = true,
        )
    }
}
