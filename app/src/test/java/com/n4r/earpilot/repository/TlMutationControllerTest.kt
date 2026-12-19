package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.FeatureSwitch
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.TlPacket
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.util.AppLog
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TlMutationControllerTest {
    @Test
    fun featureSwitchWriteIsVerifiedByAReadBack() = runBlocking {
        val fixture = Fixture(
            initialState = TlHeadsetState(
                featureSwitches = mapOf(FeatureSwitch.GAME_MODE.id to false),
            ),
        )
        fixture.onCommand = { request ->
            if (request.command == TL_GET_FEATURE_SWITCHES) {
                fixture.state = fixture.state.copy(
                    featureSwitches = mapOf(FeatureSwitch.GAME_MODE.id to true),
                )
            }
            Result.success(responseFor(request))
        }

        val result = fixture.controller.setFeatureSwitch(FeatureSwitch.GAME_MODE, true)

        assertTrue(result.isSuccess)
        assertEquals(
            listOf(TL_SET_FEATURE_SWITCH, TL_GET_FEATURE_SWITCHES),
            fixture.commands.map { it.command },
        )
        assertEquals(
            listOf(FeatureSwitch.GAME_MODE.id, 1),
            fixture.commands.first().payload.map { it.toInt() },
        )
    }

    @Test
    fun staleFeatureSwitchStatePreventsAWrite() = runBlocking {
        val fixture = Fixture()

        val result = fixture.controller.setFeatureSwitch(FeatureSwitch.GAME_MODE, true)

        assertTrue(result.isFailure)
        assertTrue(fixture.commands.isEmpty())
    }

    private class Fixture(
        initialState: TlHeadsetState = TlHeadsetState(),
    ) {
        var state = initialState
        val commands = mutableListOf<Command>()
        var onCommand: suspend (Command) -> Result<TlPacket> = { Result.success(responseFor(it)) }
        val sender = ProtocolCommandSender(
            sendTlCommand = { command, payload, allowProtocolProbe, acceptedStatuses, timeoutMillis ->
                val request = Command(
                    command = command,
                    payload = payload,
                    allowProtocolProbe = allowProtocolProbe,
                    acceptedStatuses = acceptedStatuses,
                    timeoutMillis = timeoutMillis,
                )
                commands += request
                onCommand(request)
            },
        )
        val queries = TlQueryController(
            protocolFamily = { ProtocolFamily.TL_OPPO_V1 },
            currentState = { state },
            commands = sender,
        )
        val controller = TlMutationController(
            appLog = AppLog(),
            currentState = { state },
            updateState = { transform -> state = transform(state) },
            commands = sender,
            queries = queries,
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
        const val TL_GET_FEATURE_SWITCHES = 0x010D
        const val TL_SET_FEATURE_SWITCH = 0x0403

        fun responseFor(request: Command) = TlPacket(
            command = request.command or 0x8000,
            transferId = 1,
            payload = byteArrayOf(0),
        )
    }
}
