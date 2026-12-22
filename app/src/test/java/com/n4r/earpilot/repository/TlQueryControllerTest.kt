package com.n4r.earpilot.repository

import java.util.concurrent.TimeoutException
import com.n4r.earpilot.protocol.FeatureSwitch
import com.n4r.earpilot.protocol.HardwareDiagnosticResult
import com.n4r.earpilot.protocol.TlCapabilities
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.TlPacket
import com.n4r.earpilot.protocol.TlStateReducer
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.failureKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TlQueryControllerTest {
    @Test
    fun bassReadUsesCurrentHeadsetBitmapOnEveryRequest() = runBlocking {
        val fixture = Fixture()
        val reducer = TlStateReducer()
        // 0x8100 payload starts with status. Bit 6 in bitmap bytes 4 and 6 is bit 38 and 54.
        for ((single, multi) in listOf(0x40 to 0, 0 to 0x40, 0x40 to 0x40, 0x40 to 0)) {
            val payload = byteArrayOf(0, 0, 0, 0, 0, single.toByte(), 0, multi.toByte())
            fixture.state = reducer.reduce(TlHeadsetState(), TlPacket(0x8100, 1, payload))
            assertTrue(fixture.controller.requestDynamicBass().isSuccess)
        }

        assertEquals(listOf(0x0124, 0x012C, 0x012C, 0x0124), fixture.commands.map { it.command })
        assertTrue(fixture.commands.all { it.payload.isEmpty() })
    }

    @Test
    fun bassReadDoesNotProbeAnotherCommandOnTimeout() = runBlocking {
        val fixture = Fixture()
        fixture.onCommand = { Result.failure(TimeoutException("no reply")) }
        for (bit in listOf(38, 54)) {
            fixture.state = TlHeadsetState(capabilities = TlCapabilities(setOf(bit)))
            val result = fixture.controller.requestDynamicBass()
            assertTrue(result.exceptionOrNull() is TimeoutException)
        }
        assertEquals(listOf(0x0124, 0x012C), fixture.commands.map { it.command })
    }

    @Test
    fun bassSwitchAloneNeverTriggersALevelRead() = runBlocking {
        val fixture = Fixture()
        fixture.state = TlHeadsetState(
            featureSwitches = mapOf(FeatureSwitch.DYNAMIC_BASS.id to true),
            colorId = 3,
        )
        val unknown = fixture.controller.requestDynamicBass()
        assertEquals(FailureKind.REFRESH_REQUIRED, unknown.exceptionOrNull()?.failureKind())

        fixture.state = fixture.state.copy(capabilities = TlCapabilities(emptySet()))
        val unsupported = fixture.controller.requestDynamicBass()
        assertEquals(FailureKind.UNSUPPORTED, unsupported.exceptionOrNull()?.failureKind())
        assertTrue(fixture.controller.requestAll(refreshCapabilities = false).isSuccess)
        assertTrue(fixture.commands.isEmpty())
    }

    @Test
    fun fullSyncReadsMultiBandBassWithoutASwitchEntry() = runBlocking {
        val fixture = Fixture()
        fixture.state = TlHeadsetState(capabilities = TlCapabilities(setOf(54)), colorId = 3)
        assertTrue(fixture.controller.requestAll(refreshCapabilities = false).isSuccess)
        assertEquals(listOf(0x012C), fixture.commands.map { it.command })
    }

    @Test
    fun noiseControlReadSendsCurrentAndCycleQueries() = runBlocking {
        val fixture = Fixture()

        val result = fixture.controller.requestNoiseControl()

        assertTrue(result.isSuccess)
        assertEquals(
            listOf(TL_GET_NOISE_CONTROL, TL_GET_NOISE_CONTROL),
            fixture.commands.map { it.command },
        )
        assertEquals(
            listOf(listOf(1, 1), listOf(2, 1)),
            fixture.commands.map { request -> request.payload.map { it.toInt() } },
        )
    }

    @Test
    fun unsupportedUseTimeIsNotQueriedDuringFullSynchronization() = runBlocking {
        val fixture = Fixture()
        fixture.onCommand = { request ->
            when (request.command) {
                TL_GET_CAPABILITIES -> {
                    fixture.state = fixture.state.copy(
                        capabilities = TlCapabilities(emptySet()),
                    )
                    Result.success(responseFor(request))
                }
                else -> Result.success(responseFor(request))
            }
        }

        val result = fixture.controller.requestAll()

        assertTrue(result.isSuccess)
        assertEquals(
            listOf(TL_GET_CAPABILITIES, TL_GET_COLOR_ID),
            fixture.commands.map { it.command },
        )
    }

    @Test
    fun supportedWearAndUseTimeQueriesAreIncludedInFullSynchronization() = runBlocking {
        val fixture = Fixture()
        fixture.onCommand = { request ->
            if (request.command == TL_GET_CAPABILITIES) {
                fixture.state = fixture.state.copy(
                    capabilities = TlCapabilities(setOf(WEAR_STATUS_CAPABILITY, USE_TIME_CAPABILITY)),
                )
            }
            Result.success(responseFor(request))
        }

        val result = fixture.controller.requestAll()

        assertTrue(result.isSuccess)
        assertEquals(
            listOf(TL_GET_CAPABILITIES, TL_GET_WEAR_STATUS, TL_GET_USE_TIME, TL_GET_COLOR_ID),
            fixture.commands.map { it.command },
        )
    }

    @Test
    fun cachedCapabilitiesSkipCapabilityRequestDuringStartupSynchronization() = runBlocking {
        val fixture = Fixture()
        fixture.state = TlHeadsetState(
            capabilities = TlCapabilities(
                setOf(
                    BATTERY_CAPABILITY,
                    WEAR_STATUS_CAPABILITY,
                    NOISE_CONTROL_CAPABILITY,
                    EQUALIZER_CAPABILITY,
                    FEATURE_SWITCH_CAPABILITY,
                ),
            ),
        )

        val result = fixture.controller.requestStartupSync()

        assertTrue(result.isSuccess)
        assertEquals(
            listOf(
                TL_GET_BATTERY,
                TL_GET_WEAR_STATUS,
                TL_GET_NOISE_CONTROL,
                TL_GET_NOISE_CONTROL,
                TL_GET_EQ_PRESET,
                TL_GET_FEATURE_SWITCHES,
                TL_GET_COLOR_ID,
            ),
            fixture.commands.map { it.command },
        )
        assertTrue(fixture.commands.none { it.command == TL_GET_CAPABILITIES })
    }

    @Test
    fun `full synchronization can reuse already confirmed capabilities`() = runBlocking {
        val fixture = Fixture()
        fixture.state = TlHeadsetState(capabilities = TlCapabilities(emptySet()))

        val result = fixture.controller.requestAll(refreshCapabilities = false)

        assertTrue(result.isSuccess)
        assertEquals(listOf(TL_GET_COLOR_ID), fixture.commands.map { it.command })
    }

    @Test
    fun `colour is not asked again once the headset has reported it`() = runBlocking {
        val fixture = Fixture()
        fixture.state = TlHeadsetState(capabilities = TlCapabilities(emptySet()), colorId = 3)

        assertTrue(fixture.controller.requestAll(refreshCapabilities = false).isSuccess)
        assertTrue(fixture.commands.isEmpty())

        assertTrue(fixture.controller.requestStartupSync().isSuccess)
        assertTrue(fixture.commands.isEmpty())
    }

    @Test
    fun `a headset that does not answer the colour query does not fail synchronization`() = runBlocking {
        val fixture = Fixture()
        fixture.state = TlHeadsetState(capabilities = TlCapabilities(emptySet()))
        fixture.onCommand = { request ->
            if (request.command == TL_GET_COLOR_ID) {
                Result.failure(java.util.concurrent.TimeoutException("no answer"))
            } else {
                Result.success(responseFor(request))
            }
        }

        assertTrue(fixture.controller.requestAll(refreshCapabilities = false).isSuccess)
        assertTrue(fixture.controller.requestStartupSync().isSuccess)
    }

    @Test
    fun unverifiedHardwareDiagnosticIdIsRejectedBeforeSending() = runBlocking {
        val fixture = Fixture()

        val result = fixture.controller.runHardwareDiagnostic(16)

        assertTrue(result.isFailure)
        assertTrue(fixture.commands.isEmpty())
    }

    @Test
    fun hardwareDiagnosticUsesSeparateResultEventInsteadOfPairedResponse() = runBlocking {
        val fixture = Fixture()
        fixture.onCommand = { request ->
            if (request.command == TL_GET_HARDWARE_DIAGNOSTIC) {
                // The headset answers with its own transfer id, so the paired wait times out.
                fixture.state = fixture.state.copy(
                    lastHardwareDiagnostic = HardwareDiagnosticResult(
                        featureId = request.payload[0].toInt(),
                        value = 0,
                        serial = 1,
                    ),
                )
                Result.failure(TimeoutException("TL command 0x012A timed out"))
            } else {
                Result.success(responseFor(request))
            }
        }

        val result = fixture.controller.runHardwareDiagnostic(2)

        assertTrue(result.isSuccess)
        // Detection mode is switched on before the check and off again afterwards.
        assertEquals(
            listOf(TL_SET_DETECTION_ACTION, TL_GET_HARDWARE_DIAGNOSTIC, TL_SET_DETECTION_ACTION),
            fixture.commands.map { it.command },
        )
        assertEquals(
            listOf(listOf(9, 1), listOf(9, 0)),
            fixture.commands.filter { it.command == TL_SET_DETECTION_ACTION }
                .map { request -> request.payload.map { it.toInt() } },
        )
    }

    @Test
    fun staleHardwareDiagnosticResultDoesNotCompleteNewRun() = runBlocking {
        val fixture = Fixture()
        fixture.state = fixture.state.copy(
            lastHardwareDiagnostic = HardwareDiagnosticResult(featureId = 2, value = 0, serial = 5),
        )
        fixture.onCommand = { request ->
            if (request.command == TL_GET_HARDWARE_DIAGNOSTIC) {
                Result.failure(java.io.IOException("not connected"))
            } else {
                Result.success(responseFor(request))
            }
        }

        val result = fixture.controller.runHardwareDiagnostic(2)

        assertTrue(result.isFailure)
    }

    private class Fixture {
        var state = TlHeadsetState()
        val commands = mutableListOf<Command>()
        var onCommand: suspend (Command) -> Result<TlPacket> = {
            Result.success(responseFor(it))
        }
        val controller = TlQueryController(
            protocolFamily = { ProtocolFamily.TL_OPPO_V1 },
            currentState = { state },
            commands = ProtocolCommandSender(
                sendTlCommand = { command, payload, allowProtocolProbe, acceptedStatuses, timeoutMillis ->
                    val request = Command(
                        command,
                        payload,
                        allowProtocolProbe,
                        acceptedStatuses,
                        timeoutMillis,
                    )
                    commands += request
                    onCommand(request)
                },
            ),
        )
    }

    private data class Command(
        val command: Int,
        val payload: ByteArray,
        val allowProtocolProbe: Boolean,
        val acceptedStatuses: Set<Int>,
        val timeoutMillis: Long,
    )

    private companion object {
        const val TL_GET_CAPABILITIES = 0x0100
        const val TL_GET_NOISE_CONTROL = 0x010C
        const val TL_GET_BATTERY = 0x0106
        const val TL_GET_WEAR_STATUS = 0x0109
        const val TL_GET_COLOR_ID = 0x010B
        const val TL_GET_FEATURE_SWITCHES = 0x010D
        const val TL_GET_EQ_PRESET = 0x010F
        const val TL_GET_USE_TIME = 0x0128
        const val TL_GET_HARDWARE_DIAGNOSTIC = 0x012A
        const val TL_SET_DETECTION_ACTION = 0x040D
        const val BATTERY_CAPABILITY = 1
        const val WEAR_STATUS_CAPABILITY = 4
        const val FEATURE_SWITCH_CAPABILITY = 7
        const val NOISE_CONTROL_CAPABILITY = 8
        const val EQUALIZER_CAPABILITY = 10
        const val USE_TIME_CAPABILITY = 46

        fun responseFor(request: Command) = TlPacket(
            command = request.command or 0x8000,
            transferId = 1,
            payload = byteArrayOf(0),
        )
    }
}
