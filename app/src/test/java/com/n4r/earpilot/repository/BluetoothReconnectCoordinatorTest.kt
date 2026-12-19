package com.n4r.earpilot.repository

import com.n4r.earpilot.transport.BluetoothAvailability
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothReconnectCoordinatorTest {
    @Test
    fun manualConnectionAndDisconnectUpdateRecoveryGuard() = runBlocking {
        val fixture = Fixture(this)

        assertTrue(fixture.coordinator.disconnectWasRequested)

        fixture.coordinator.beginManualConnection()
        assertFalse(fixture.coordinator.disconnectWasRequested)

        fixture.coordinator.beginManualDisconnect()
        assertTrue(fixture.coordinator.disconnectWasRequested)
    }

    @Test
    fun adapterOffPausesTransportAndPublishesBluetoothOff() = runBlocking {
        val fixture = Fixture(this).apply {
            state = TransportState.Ready(ADDRESS)
            bluetoothAvailability.value = BluetoothAvailability.OFF
        }

        fixture.coordinator.onBluetoothAvailabilityChanged(
            previous = BluetoothAvailability.ON,
            current = BluetoothAvailability.OFF,
        )
        withTimeout(1_000) {
            while (fixture.pauseCalls == 0) yield()
        }

        assertEquals(1, fixture.preparePauseCalls)
        assertEquals(1, fixture.pauseCalls)
        assertTrue(fixture.state is TransportState.BluetoothOff)
    }

    @Test
    fun rememberedA2dpConnectionRestartsSppRecovery() = runBlocking {
        val fixture = Fixture(this).apply {
            autoReconnect = true
            state = TransportState.Disconnected
            bluetoothAvailability.value = BluetoothAvailability.ON
        }
        fixture.coordinator.beginManualConnection()

        fixture.coordinator.onBluetoothDeviceConnected(ADDRESS.lowercase())
        withTimeout(1_000) {
            while (fixture.connectCalls == 0) yield()
        }

        assertEquals(1, fixture.connectCalls)
    }

    @Test
    fun pairedButDisconnectedHeadsetDoesNotOpenSppUntilA2dpConnects() = runBlocking {
        val fixture = Fixture(this).apply {
            autoReconnect = true
            connectedAudioAddresses.value = emptySet()
        }

        fixture.coordinator.beginAutomaticRecovery()
        repeat(10) { yield() }
        assertEquals(0, fixture.connectCalls)

        fixture.connectedAudioAddresses.value = setOf(ADDRESS.lowercase())
        withTimeout(1_000) {
            while (fixture.connectCalls == 0) yield()
        }
        assertEquals(1, fixture.connectCalls)
    }

    private class Fixture(
        scope: CoroutineScope,
    ) {
        var autoReconnect = false
        var state: TransportState = TransportState.Disconnected
        val bluetoothAvailability = MutableStateFlow(BluetoothAvailability.ON)
        val connectedAudioAddresses = MutableStateFlow(setOf(ADDRESS))
        var preparePauseCalls = 0
        var pauseCalls = 0
        var connectCalls = 0

        val coordinator = BluetoothReconnectCoordinator(
            scope = scope,
            appLog = AppLog(),
            autoReconnect = { autoReconnect },
            rememberedAddress = { ADDRESS },
            hasPermissions = { true },
            bluetoothAvailability = bluetoothAvailability,
            connectedAudioAddresses = connectedAudioAddresses,
            currentState = { state },
            updateState = { state = it },
            readBluetoothEnabled = {
                bluetoothAvailability.value == BluetoothAvailability.ON
            },
            connect = {
                connectCalls += 1
                Result.success(Unit)
            },
            prepareConnectionPause = {
                preparePauseCalls += 1
            },
            pauseConnection = {
                pauseCalls += 1
            },
            waitBeforeRetry = {},
        )
    }

    private companion object {
        const val ADDRESS = "AA:BB:CC:DD:EE:FF"
    }
}
