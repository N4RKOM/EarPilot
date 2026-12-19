package com.n4r.earpilot.repository

import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectRunnerTest {
    private val address = "84:0F:2A:AC:9F:7E"

    @Test
    fun `runner retries with policy delays until connection succeeds`() = runBlocking {
        var connectCalls = 0
        val delays = mutableListOf<Long>()
        val scheduledAttempts = mutableListOf<Int>()
        val runner = runner(
            waitBeforeRetry = { delays += it },
            connect = {
                connectCalls++
                if (connectCalls == 2) Result.success(Unit) else Result.failure(IllegalStateException("offline"))
            },
            callbacks = ReconnectCallbacks(
                onRetryScheduled = { _, attempt, _ -> scheduledAttempts += attempt },
            ),
        )

        val result = runner.run()

        assertEquals(ReconnectRunResult.CONNECTED, result)
        assertEquals(listOf(2_000L, 5_000L), delays)
        assertEquals(listOf(1, 2), scheduledAttempts)
        assertEquals(2, connectCalls)
    }

    @Test
    fun `runner waits for Bluetooth without consuming retry budget`() = runBlocking {
        var state = defaultSnapshot(bluetoothEnabled = false)
        var waitedForBluetooth = 0
        var connectedAfterResume = false
        val scheduledAttempts = mutableListOf<Int>()
        val runner = ReconnectRunner(
            snapshot = { state },
            awaitBluetoothOn = {
                waitedForBluetooth++
                state = state.copy(bluetoothEnabled = true)
            },
            awaitHeadsetConnected = { error("headset wait is not expected") },
            waitBeforeRetry = { error("retry delay is not expected") },
            connect = { Result.success(Unit) },
            callbacks = ReconnectCallbacks(
                onRetryScheduled = { _, attempt, _ -> scheduledAttempts += attempt },
                onConnected = { connectedAfterResume = it },
            ),
        )

        val result = runner.run()

        assertEquals(ReconnectRunResult.CONNECTED, result)
        assertEquals(1, waitedForBluetooth)
        assertTrue(connectedAfterResume)
        assertTrue(scheduledAttempts.isEmpty())
    }

    @Test
    fun `runner rechecks auto reconnect before opening socket`() = runBlocking {
        var state = defaultSnapshot()
        var connectCalls = 0
        val runner = runner(
            snapshot = { state },
            waitBeforeRetry = {
                state = state.copy(autoReconnect = false)
            },
            connect = {
                connectCalls++
                Result.success(Unit)
            },
        )

        val result = runner.run()

        assertEquals(ReconnectRunResult.STOPPED, result)
        assertEquals(0, connectCalls)
    }

    @Test
    fun `Bluetooth loss during retry delay pauses without consuming another attempt`() = runBlocking {
        var state = defaultSnapshot()
        var bluetoothWaits = 0
        var connectCalls = 0
        val scheduledAttempts = mutableListOf<Int>()
        val runner = ReconnectRunner(
            snapshot = { state },
            awaitBluetoothOn = {
                bluetoothWaits++
                state = state.copy(bluetoothEnabled = true)
            },
            awaitHeadsetConnected = { error("headset wait is not expected") },
            waitBeforeRetry = {
                state = state.copy(bluetoothEnabled = false)
            },
            connect = {
                connectCalls++
                Result.success(Unit)
            },
            callbacks = ReconnectCallbacks(
                onRetryScheduled = { _, attempt, _ -> scheduledAttempts += attempt },
            ),
        )

        val result = runner.run()

        assertEquals(ReconnectRunResult.CONNECTED, result)
        assertEquals(listOf(1), scheduledAttempts)
        assertEquals(1, bluetoothWaits)
        assertEquals(1, connectCalls)
    }

    @Test
    fun `runner waits for connected headset without opening socket or consuming budget`() = runBlocking {
        var state = defaultSnapshot(headsetConnected = false)
        var headsetWaits = 0
        var connectCalls = 0
        val scheduledAttempts = mutableListOf<Int>()
        val runner = ReconnectRunner(
            snapshot = { state },
            awaitBluetoothOn = { error("Bluetooth wait is not expected") },
            awaitHeadsetConnected = {
                headsetWaits++
                state = state.copy(headsetConnected = true)
            },
            waitBeforeRetry = { error("retry delay is not expected") },
            connect = {
                connectCalls++
                Result.success(Unit)
            },
            callbacks = ReconnectCallbacks(
                onRetryScheduled = { _, attempt, _ -> scheduledAttempts += attempt },
            ),
        )

        val result = runner.run()

        assertEquals(ReconnectRunResult.CONNECTED, result)
        assertEquals(1, headsetWaits)
        assertEquals(1, connectCalls)
        assertTrue(scheduledAttempts.isEmpty())
    }

    @Test
    fun `runner reports exhaustion after finite retry budget`() = runBlocking {
        val delays = mutableListOf<Long>()
        val exhausted = mutableListOf<String>()
        val runner = runner(
            waitBeforeRetry = { delays += it },
            connect = { Result.failure(IllegalStateException("offline")) },
            callbacks = ReconnectCallbacks(onExhausted = { exhausted += it }),
        )

        val result = runner.run()

        assertEquals(ReconnectRunResult.EXHAUSTED, result)
        assertEquals(listOf(2_000L, 5_000L, 10_000L, 20_000L, 30_000L), delays)
        assertEquals(listOf(address), exhausted)
    }

    @Test
    fun `runner propagates cancellation without reporting exhaustion`() {
        var exhausted = false
        val runner = runner(
            waitBeforeRetry = { throw CancellationException("cancelled") },
            connect = { Result.success(Unit) },
            callbacks = ReconnectCallbacks(onExhausted = { exhausted = true }),
        )

        assertThrows(CancellationException::class.java) {
            runBlocking { runner.run() }
        }
        assertTrue(!exhausted)
    }

    private fun runner(
        snapshot: () -> ReconnectSnapshot = { defaultSnapshot() },
        waitBeforeRetry: suspend (Long) -> Unit,
        connect: suspend (String) -> Result<Unit>,
        callbacks: ReconnectCallbacks = ReconnectCallbacks(),
    ) = ReconnectRunner(
        snapshot = snapshot,
        awaitBluetoothOn = { error("Bluetooth wait is not expected") },
        awaitHeadsetConnected = { error("headset wait is not expected") },
        waitBeforeRetry = waitBeforeRetry,
        connect = connect,
        callbacks = callbacks,
    )

    private fun defaultSnapshot(
        bluetoothEnabled: Boolean = true,
        headsetConnected: Boolean = true,
    ) = ReconnectSnapshot(
        autoReconnect = true,
        manualDisconnect = false,
        rememberedAddress = address,
        hasPermissions = true,
        bluetoothEnabled = bluetoothEnabled,
        headsetConnected = headsetConnected,
    )
}
