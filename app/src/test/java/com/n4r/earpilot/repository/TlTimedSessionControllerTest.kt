package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.EarFitTestIssue
import com.n4r.earpilot.protocol.TlCapabilities
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.TlPacket
import com.n4r.earpilot.protocol.WearState
import com.n4r.earpilot.util.AppLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TlTimedSessionControllerTest {
    @Test
    fun resetSessionCancelsPendingFindModeAutoStop() = runBlocking {
        val delayGate = CompletableDeferred<Unit>()
        val delayCancelled = CompletableDeferred<Unit>()
        val fixture = Fixture(
            initialState = TlHeadsetState(
                capabilities = TlCapabilities(setOf(FIND_EARBUDS_CAPABILITY)),
            ),
            delayAction = { duration ->
                if (duration == FIND_MODE_TIMEOUT_MS) {
                    try {
                        delayGate.await()
                    } finally {
                        delayCancelled.complete(Unit)
                    }
                }
            },
        )

        val result = fixture.controller.setFindMode(true)
        fixture.controller.resetSession()

        withTimeout(1_000) { delayCancelled.await() }
        assertTrue(result.isSuccess)
        assertTrue(fixture.state.findModeActive)
        assertEquals(listOf(listOf(1)), fixture.commands.map { command ->
            command.payload.map { it.toInt() }
        })
    }

    @Test
    fun repeatedStartKeepsPendingFindModeAutoStop() = runBlocking {
        val delayGate = CompletableDeferred<Unit>()
        val fixture = Fixture(
            initialState = TlHeadsetState(
                capabilities = TlCapabilities(setOf(FIND_EARBUDS_CAPABILITY)),
            ),
            delayAction = { duration ->
                if (duration == FIND_MODE_TIMEOUT_MS) delayGate.await()
            },
        )

        assertTrue(fixture.controller.setFindMode(true).isSuccess)
        assertTrue(fixture.controller.setFindMode(true).isSuccess)
        delayGate.complete(Unit)

        assertFalse(fixture.state.findModeActive)
        assertEquals(
            listOf(listOf(1), listOf(0)),
            fixture.commands.map { command -> command.payload.map { it.toInt() } },
        )
    }

    @Test
    fun findModeAutoStopSendsOffAndUpdatesState() = runBlocking {
        val fixture = Fixture(
            initialState = TlHeadsetState(
                capabilities = TlCapabilities(setOf(FIND_EARBUDS_CAPABILITY)),
            ),
            delayAction = {},
        )

        val result = fixture.controller.setFindMode(true)

        assertTrue(result.isSuccess)
        assertFalse(fixture.state.findModeActive)
        assertEquals(
            listOf(listOf(1), listOf(0)),
            fixture.commands.map { command -> command.payload.map { it.toInt() } },
        )
    }

    @Test
    fun stoppingAlreadyInactiveFindModeDoesNotSendRedundantOff() = runBlocking {
        val fixture = Fixture(
            initialState = TlHeadsetState(
                capabilities = TlCapabilities(setOf(FIND_EARBUDS_CAPABILITY)),
            ),
            delayAction = {},
        )

        val result = fixture.controller.setFindMode(false)

        assertTrue(result.isSuccess)
        assertTrue(fixture.commands.isEmpty())
    }

    @Test
    fun findModeRefreshesWearStatusBeforeSendingOn() = runBlocking {
        val fixture = Fixture(
            initialState = TlHeadsetState(
                capabilities = TlCapabilities(setOf(FIND_EARBUDS_CAPABILITY, WEAR_STATUS_CAPABILITY)),
            ),
            delayAction = { gate -> if (gate == FIND_MODE_TIMEOUT_MS) kotlinx.coroutines.awaitCancellation() },
            wearRefresh = { state ->
                state.copy(
                    leftWear = WearState(false, false, false),
                    rightWear = WearState(false, false, false),
                )
            },
        )

        val result = fixture.controller.setFindMode(true)

        assertTrue(result.isSuccess)
        assertEquals(1, fixture.wearRefreshes)
        assertEquals(listOf(listOf(1)), fixture.commands.map { it.payload.map(Byte::toInt) })
        fixture.controller.resetSession()
    }

    @Test
    fun findModeRejectsFreshStatusWhenAnEarbudIsWorn() = runBlocking {
        val fixture = Fixture(
            initialState = TlHeadsetState(
                capabilities = TlCapabilities(setOf(FIND_EARBUDS_CAPABILITY, WEAR_STATUS_CAPABILITY)),
            ),
            delayAction = {},
            wearRefresh = { state ->
                state.copy(leftWear = WearState(false, true, false))
            },
        )

        val result = fixture.controller.setFindMode(true)

        assertTrue(result.isFailure)
        assertEquals(1, fixture.wearRefreshes)
        assertTrue(fixture.commands.isEmpty())
    }

    @Test
    fun forceStopFindModeSendsOffAndCompletesRecoveryWhenStateIsInactive() = runBlocking {
        var stopConfirmed = false
        val fixture = Fixture(
            initialState = TlHeadsetState(),
            delayAction = {},
            onFindModeStopped = { stopConfirmed = true },
        )

        val result = fixture.controller.forceStopFindMode()

        assertTrue(result.isSuccess)
        assertFalse(fixture.state.findModeActive)
        assertTrue(stopConfirmed)
        assertEquals(listOf(listOf(0)), fixture.commands.map { command ->
            command.payload.map { it.toInt() }
        })
    }

    @Test
    fun earFitPacketCancelsItsTimeoutJob() = runBlocking {
        val delayGate = CompletableDeferred<Unit>()
        val delayCancelled = CompletableDeferred<Unit>()
        val fixture = Fixture(
            initialState = earFitReadyState(),
            delayAction = {
                try {
                    delayGate.await()
                } finally {
                    delayCancelled.complete(Unit)
                }
            },
        )

        val result = fixture.controller.setEarFitTest(true)
        fixture.controller.onEarFitPacket()

        withTimeout(1_000) { delayCancelled.await() }
        assertTrue(result.isSuccess)
        assertTrue(fixture.state.earFitTestActive)
        assertEquals(listOf(EAR_FIT_EVENT), fixture.registeredEvents)
        assertEquals(listOf(listOf(1)), fixture.commands.map { command ->
            command.payload.map { it.toInt() }
        })
    }

    @Test
    fun earFitTimeoutStopsTestAndRecordsIssue() = runBlocking {
        val fixture = Fixture(
            initialState = earFitReadyState(),
            delayAction = {},
        )

        val result = fixture.controller.setEarFitTest(true)

        assertTrue(result.isSuccess)
        assertFalse(fixture.state.earFitTestActive)
        assertEquals(EarFitTestIssue.TIMED_OUT, fixture.state.earFitTestIssue)
        assertEquals(
            listOf(listOf(1), listOf(0)),
            fixture.commands.map { command -> command.payload.map { it.toInt() } },
        )
    }

    private class Fixture(
        initialState: TlHeadsetState,
        delayAction: suspend (Long) -> Unit,
        onFindModeStopped: () -> Unit = {},
        wearRefresh: ((TlHeadsetState) -> TlHeadsetState)? = null,
    ) {
        var state = initialState
        var wearRefreshes = 0
        val commands = mutableListOf<Command>()
        val registeredEvents = mutableListOf<Int>()
        val controller = TlTimedSessionController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            appLog = AppLog(),
            currentState = { state },
            updateState = { transform -> state = transform(state) },
            ensureNotification = { registeredEvents += it },
            commands = ProtocolCommandSender(
                sendTlCommand = { command, payload, _, _, _ ->
                    commands += Command(command, payload)
                    Result.success(
                        TlPacket(
                            command = command or 0x8000,
                            transferId = 1,
                            payload = byteArrayOf(0),
                        ),
                    )
                },
            ),
            refreshWearStatus = {
                wearRefreshes += 1
                wearRefresh?.let { state = it(state) }
                Result.success(Unit)
            },
            delayAction = delayAction,
            onFindModeStopped = onFindModeStopped,
        )
    }

    private data class Command(
        val command: Int,
        val payload: ByteArray,
    )

    private companion object {
        const val FIND_EARBUDS_CAPABILITY = 5
        const val WEAR_STATUS_CAPABILITY = 4
        const val FIND_MODE_TIMEOUT_MS = 50_000L
        const val EAR_FIT_CAPABILITY = 9
        const val EAR_FIT_EVENT = 4

        fun earFitReadyState() = TlHeadsetState(
            capabilities = TlCapabilities(setOf(EAR_FIT_CAPABILITY)),
            leftWear = WearState(inBox = false, inEar = true, needsSafeVolumeReminder = false),
            rightWear = WearState(inBox = false, inEar = true, needsSafeVolumeReminder = false),
        )
    }
}
