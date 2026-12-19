package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.MultiConnectAction
import com.n4r.earpilot.protocol.MultiConnectDevice
import com.n4r.earpilot.protocol.TlPacket
import com.n4r.earpilot.transport.BluetoothAvailability
import com.n4r.earpilot.transport.TransportState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticRepositoryPolicyTest {
    @Test
    fun `transport observation separates reconnect from session cleanup`() {
        assertTrue(
            transportObservationAction(TransportState.Error("AA", "failed")).scheduleReconnect,
        )
        assertTrue(
            transportObservationAction(TransportState.BluetoothOff("AA")).scheduleReconnect,
        )
        assertTrue(
            transportObservationAction(TransportState.Disconnected).clearSession,
        )
        assertEquals(
            TransportObservationAction(),
            transportObservationAction(TransportState.Ready("AA")),
        )
    }

    @Test
    fun `Bluetooth policy ignores duplicates and pauses on adapter shutdown`() {
        assertEquals(
            BluetoothTransitionDecision.Ignore,
            bluetoothTransitionDecision(
                previous = BluetoothAvailability.OFF,
                current = BluetoothAvailability.OFF,
                autoReconnectEligible = true,
                stateIsBluetoothOff = true,
                hasPermissions = true,
            ),
        )
        assertEquals(
            BluetoothTransitionDecision.PauseConnection,
            bluetoothTransitionDecision(
                previous = BluetoothAvailability.ON,
                current = BluetoothAvailability.TURNING_OFF,
                autoReconnectEligible = true,
                stateIsBluetoothOff = false,
                hasPermissions = true,
            ),
        )
    }

    @Test
    fun `Bluetooth on either reconnects or clears stale off state`() {
        assertEquals(
            BluetoothTransitionDecision.AdapterOn(
                scheduleReconnect = true,
                clearBluetoothOffState = false,
            ),
            bluetoothTransitionDecision(
                previous = BluetoothAvailability.OFF,
                current = BluetoothAvailability.ON,
                autoReconnectEligible = true,
                stateIsBluetoothOff = true,
                hasPermissions = true,
            ),
        )
        assertEquals(
            BluetoothTransitionDecision.AdapterOn(
                scheduleReconnect = false,
                clearBluetoothOffState = true,
            ),
            bluetoothTransitionDecision(
                previous = BluetoothAvailability.OFF,
                current = BluetoothAvailability.ON,
                autoReconnectEligible = false,
                stateIsBluetoothOff = true,
                hasPermissions = true,
            ),
        )
    }

    @Test
    fun `multi connect command validates state and reverses MAC for wire format`() {
        val device = device(
            address = "01:23:45:67:89:AB",
            connectionState = MultiConnectDevice.STATE_DISCONNECTED,
        )
        val command = MultiConnectPolicy.prepare(
            dualConnectionEnabled = true,
            devices = listOf(device),
            requestedDevice = device.copy(address = device.address.lowercase()),
            action = MultiConnectAction.CONNECT,
        ).getOrThrow()

        assertArrayEquals(
            byteArrayOf(
                1,
                0xAB.toByte(),
                0x89.toByte(),
                0x67,
                0x45,
                0x23,
                0x01,
                MultiConnectAction.CONNECT.rawValue.toByte(),
            ),
            command.payload,
        )
    }

    @Test
    fun `multi connect rejects unsafe actions and malformed address`() {
        val thisPhone = device(
            address = "01:23:45:67:89:AB",
            connectionState = MultiConnectDevice.STATE_CONNECTED,
            isThisPhone = true,
        )
        assertTrue(
            MultiConnectPolicy.prepare(
                true,
                listOf(thisPhone),
                thisPhone,
                MultiConnectAction.DISCONNECT,
            ).isFailure,
        )
        val malformed = device("01:23:45:67:89:ZZ")
        assertTrue(
            MultiConnectPolicy.prepare(
                true,
                listOf(malformed),
                malformed,
                MultiConnectAction.CONNECT,
            ).isFailure,
        )
    }

    @Test
    fun `multi connect readback confirms each action explicitly`() {
        val disconnected = device("01:23:45:67:89:AB")
        val connect = MultiConnectPolicy.prepare(
            true,
            listOf(disconnected),
            disconnected,
            MultiConnectAction.CONNECT,
        ).getOrThrow()
        assertTrue(
            MultiConnectPolicy.isConfirmed(
                connect,
                listOf(disconnected.copy(connectionState = MultiConnectDevice.STATE_CONNECTING)),
            ),
        )

        val connected = disconnected.copy(connectionState = MultiConnectDevice.STATE_CONNECTED)
        val disconnect = MultiConnectPolicy.prepare(
            true,
            listOf(connected),
            connected,
            MultiConnectAction.DISCONNECT,
        ).getOrThrow()
        assertTrue(MultiConnectPolicy.isConfirmed(disconnect, listOf(disconnected)))

        val forget = MultiConnectPolicy.prepare(
            true,
            listOf(disconnected),
            disconnected,
            MultiConnectAction.FORGET,
        ).getOrThrow()
        assertTrue(MultiConnectPolicy.isConfirmed(forget, emptyList()))
        assertFalse(MultiConnectPolicy.isConfirmed(forget, listOf(disconnected)))
    }

    @Test
    fun `TL packet effects classify finder battery and ear fit events`() {
        assertEquals(
            PhoneFinderAction.START,
            TlPacketEffectPolicy.phoneFinderAction(packet(0x0502, 5)),
        )
        assertEquals(
            PhoneFinderAction.STOP,
            TlPacketEffectPolicy.phoneFinderAction(packet(0x0502, 6)),
        )
        assertEquals(
            PhoneFinderAction.UNKNOWN,
            TlPacketEffectPolicy.phoneFinderAction(packet(0x0502, 99)),
        )
        assertTrue(TlPacketEffectPolicy.isBatteryPacket(packet(0x8106)))
        assertTrue(TlPacketEffectPolicy.isBatteryPacket(packet(0x0204, 1)))
        assertTrue(TlPacketEffectPolicy.isEarFitPacket(packet(0x0204, 4)))
        assertFalse(TlPacketEffectPolicy.isEarFitPacket(packet(0x0204, 1)))
    }

    private fun device(
        address: String,
        connectionState: Int = MultiConnectDevice.STATE_DISCONNECTED,
        isThisPhone: Boolean = false,
    ) = MultiConnectDevice(
        address = address,
        name = "Device",
        connectionState = connectionState,
        isThisPhone = isThisPhone,
    )

    private fun packet(command: Int, vararg payload: Int) = TlPacket(
        command = command,
        transferId = 1,
        payload = payload.map(Int::toByte).toByteArray(),
    )

    @Test
    fun `automatic connect keeps an already ready session for the same headset`() {
        assertTrue(automaticConnectAlreadySatisfied(TransportState.Ready("84:0F:2A:AC:9F:7E"), "84:0f:2a:ac:9f:7e"))
        assertFalse(automaticConnectAlreadySatisfied(TransportState.Ready("11:22:33:44:55:66"), "84:0F:2A:AC:9F:7E"))
        assertFalse(automaticConnectAlreadySatisfied(TransportState.Connecting("84:0F:2A:AC:9F:7E"), "84:0F:2A:AC:9F:7E"))
        assertFalse(automaticConnectAlreadySatisfied(TransportState.Disconnected, "84:0F:2A:AC:9F:7E"))
    }
}
