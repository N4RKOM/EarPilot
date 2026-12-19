package com.n4r.earpilot.transport

import com.n4r.earpilot.protocol.DiagnosticEar
import com.n4r.earpilot.protocol.TlExtendedDiagnosticCodec
import com.n4r.earpilot.protocol.TlPacket
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class OplusDiagnosticSessionRunnerTest {
    @Test
    fun `session plan reads every command for both ears in stable order`() = runBlocking {
        val sent = mutableListOf<Pair<String, DiagnosticEar?>>()
        val pauses = mutableListOf<Long>()
        var activeEar: DiagnosticEar? = null
        val runner = OplusDiagnosticSessionRunner(
            sendCommand = { command, ear ->
                sent += command to ear
                if (command == TlExtendedDiagnosticCodec.SWITCH_EAR) activeEar = ear
                response(command, activeEar)
            },
            sendBestEffort = { error("best-effort exit is not expected") },
            pause = { pauses += it },
            onExitFailure = { throw AssertionError("exit must succeed", it) },
        )

        val state = runner.read()

        val plannedSends = OplusDiagnosticSessionPlan.readSteps
            .filterIsInstance<OplusDiagnosticSessionStep.Send>()
            .map { it.command to it.ear }
        assertEquals(
            listOf(TlExtendedDiagnosticCodec.ENTER to null) +
                plannedSends +
                listOf(TlExtendedDiagnosticCodec.EXIT to null),
            sent,
        )
        assertEquals(
            OplusDiagnosticSessionPlan.readSteps
                .filterIsInstance<OplusDiagnosticSessionStep.Pause>()
                .map { it.durationMillis },
            pauses,
        )
        assertEquals(TlExtendedDiagnosticCodec.TWS_RSSI, state.lastCommand)
    }

    @Test
    fun `enter timeout sends best-effort exit without waiting for another response`() {
        val bestEffort = mutableListOf<String>()
        val pauses = mutableListOf<Long>()
        val runner = OplusDiagnosticSessionRunner(
            sendCommand = { command, _ ->
                check(command == TlExtendedDiagnosticCodec.ENTER)
                withTimeout(1) { delay(100) }
                error("unreachable")
            },
            sendBestEffort = { bestEffort += it },
            pause = { pauses += it },
            onExitFailure = {},
        )

        val failure = runCatching { runBlocking { runner.read() } }.exceptionOrNull()

        assertTrue(failure is UnsupportedOperationException)
        assertEquals(listOf(TlExtendedDiagnosticCodec.EXIT), bestEffort)
        assertEquals(listOf(OplusDiagnosticSessionPlan.EXIT_SETTLE_MS), pauses)
    }

    @Test
    fun `exit failure is suppressed onto the operation failure`() {
        val operationFailure = IllegalStateException("read failed")
        val exitFailure = IllegalStateException("exit failed")
        val reportedExitFailures = mutableListOf<Throwable>()
        val runner = OplusDiagnosticSessionRunner(
            sendCommand = { command, ear ->
                when (command) {
                    TlExtendedDiagnosticCodec.ENTER -> response(command, ear)
                    TlExtendedDiagnosticCodec.EXIT -> throw exitFailure
                    else -> throw operationFailure
                }
            },
            sendBestEffort = { error("session was entered") },
            pause = {},
            onExitFailure = { reportedExitFailures += it },
        )

        val failure = runCatching { runBlocking { runner.read() } }.exceptionOrNull()

        assertSame(operationFailure, failure)
        assertEquals(listOf(exitFailure), reportedExitFailures)
        assertTrue(operationFailure.suppressed.contains(exitFailure))
    }

    private fun response(command: String, ear: DiagnosticEar?): TlPacket {
        val json = buildString {
            append("{\"cmd\":\"")
            append(command)
            append("\",\"rsp\":true")
            if (ear != null) {
                append(",\"earside\":\"")
                append(ear.wireValue)
                append('"')
            }
            append('}')
        }
        return TlPacket(
            command = TlExtendedDiagnosticCodec.RESPONSE_COMMAND,
            transferId = 0,
            payload = byteArrayOf(0) + json.toByteArray(),
        )
    }
}
