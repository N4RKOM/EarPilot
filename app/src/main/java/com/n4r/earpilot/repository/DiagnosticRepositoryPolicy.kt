package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.MultiConnectAction
import com.n4r.earpilot.protocol.MultiConnectDevice
import com.n4r.earpilot.protocol.TlPacket
import com.n4r.earpilot.transport.BluetoothAvailability
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.fail

internal data class TransportObservationAction(
    val scheduleReconnect: Boolean = false,
    val clearSession: Boolean = false,
)

internal fun transportObservationAction(state: TransportState): TransportObservationAction = when (state) {
    is TransportState.Error,
    is TransportState.BluetoothOff,
    -> TransportObservationAction(scheduleReconnect = true)
    TransportState.Disconnected -> TransportObservationAction(clearSession = true)
    else -> TransportObservationAction()
}

/**
 * An automatic reconnect scheduled while another caller was already connecting must not
 * replace that fresh session: reopening the socket drops the synchronized state.
 */
internal fun automaticConnectAlreadySatisfied(state: TransportState, address: String): Boolean =
    state is TransportState.Ready && state.address.equals(address, ignoreCase = true)

internal sealed interface BluetoothTransitionDecision {
    data object Ignore : BluetoothTransitionDecision
    data object PauseConnection : BluetoothTransitionDecision
    data object WaitForAdapter : BluetoothTransitionDecision
    data class AdapterOn(
        val scheduleReconnect: Boolean,
        val clearBluetoothOffState: Boolean,
    ) : BluetoothTransitionDecision
    data class AdapterUnavailable(val exposeError: Boolean) : BluetoothTransitionDecision
}

internal fun bluetoothTransitionDecision(
    previous: BluetoothAvailability,
    current: BluetoothAvailability,
    autoReconnectEligible: Boolean,
    stateIsBluetoothOff: Boolean,
    hasPermissions: Boolean,
): BluetoothTransitionDecision {
    if (previous == current) return BluetoothTransitionDecision.Ignore
    return when (current) {
        BluetoothAvailability.OFF,
        BluetoothAvailability.TURNING_OFF,
        -> BluetoothTransitionDecision.PauseConnection
        BluetoothAvailability.TURNING_ON -> BluetoothTransitionDecision.WaitForAdapter
        BluetoothAvailability.ON -> BluetoothTransitionDecision.AdapterOn(
            scheduleReconnect = autoReconnectEligible,
            clearBluetoothOffState = !autoReconnectEligible && stateIsBluetoothOff,
        )
        BluetoothAvailability.UNAVAILABLE ->
            BluetoothTransitionDecision.AdapterUnavailable(exposeError = hasPermissions)
    }
}

internal data class MultiConnectCommand(
    val targetAddress: String,
    val action: MultiConnectAction,
    val payload: ByteArray,
)

internal object MultiConnectPolicy {
    fun prepare(
        dualConnectionEnabled: Boolean,
        devices: List<MultiConnectDevice>,
        requestedDevice: MultiConnectDevice,
        action: MultiConnectAction,
    ): Result<MultiConnectCommand> = runCatching {
        check(dualConnectionEnabled) {
            "Перед управлением устройствами включите двойное подключение"
        }
        val current = devices.firstOrNull {
            it.address.equals(requestedDevice.address, ignoreCase = true)
        } ?: fail(FailureKind.REFRESH_REQUIRED, "Список двойного подключения устарел; прочитайте его ещё раз")
        validateAction(current, action)
        val encodedAddress = encodeAddress(current.address)
        MultiConnectCommand(
            targetAddress = current.address,
            action = action,
            payload = byteArrayOf(1) + encodedAddress + byteArrayOf(action.rawValue.toByte()),
        )
    }

    fun isConfirmed(command: MultiConnectCommand, devices: List<MultiConnectDevice>): Boolean {
        val reported = devices.firstOrNull {
            it.address.equals(command.targetAddress, ignoreCase = true)
        }
        return when (command.action) {
            MultiConnectAction.CONNECT -> reported?.connected == true || reported?.connecting == true
            MultiConnectAction.DISCONNECT -> reported != null && !reported.connected && !reported.connecting
            MultiConnectAction.FORGET -> reported == null
        }
    }

    private fun validateAction(device: MultiConnectDevice, action: MultiConnectAction) {
        when (action) {
            MultiConnectAction.CONNECT ->
                check(!device.connected && !device.connecting) { "Устройство уже подключено" }
            MultiConnectAction.DISCONNECT -> {
                check(device.connected || device.connecting) { "Устройство уже отключено" }
                check(!device.isThisPhone) {
                    "Этот телефон нельзя отключить из управляющего приложения"
                }
            }
            MultiConnectAction.FORGET -> {
                check(!device.connected && !device.connecting) {
                    "Перед удалением отключите устройство"
                }
                check(!device.isThisPhone) {
                    "Управляющий телефон нельзя забыть, пока он подключён к наушникам"
                }
            }
        }
    }

    private fun encodeAddress(address: String): ByteArray {
        val octets = address.split(':')
        check(octets.size == BLUETOOTH_ADDRESS_BYTES && octets.all { it.length == 2 }) {
            "Некорректный адрес устройства"
        }
        return octets.asReversed().map { octet ->
            octet.toIntOrNull(16)?.takeIf { it in 0..0xFF }?.toByte()
                ?: error("Некорректный адрес устройства")
        }.toByteArray()
    }

    private const val BLUETOOTH_ADDRESS_BYTES = 6
}

internal enum class PhoneFinderAction {
    NONE,
    START,
    STOP,
    UNKNOWN,
}

internal object TlPacketEffectPolicy {
    fun phoneFinderAction(packet: TlPacket): PhoneFinderAction {
        if (packet.command != REQUEST_PHONE_OPERATION) return PhoneFinderAction.NONE
        return when (packet.payload.firstOrNull()?.toInt()?.and(0xFF)) {
            PHONE_FIND_START -> PhoneFinderAction.START
            PHONE_FIND_STOP -> PhoneFinderAction.STOP
            else -> PhoneFinderAction.UNKNOWN
        }
    }

    fun isBatteryPacket(packet: TlPacket): Boolean =
        packet.command == BATTERY_RESPONSE ||
            notificationEvent(packet) == EVENT_BATTERY

    fun isWearPacket(packet: TlPacket): Boolean =
        packet.command == WEAR_RESPONSE ||
            notificationEvent(packet) == EVENT_WEAR

    fun isEarFitPacket(packet: TlPacket): Boolean =
        notificationEvent(packet) == EVENT_EAR_FIT

    private fun notificationEvent(packet: TlPacket): Int? =
        packet.payload.firstOrNull()?.toInt()?.and(0xFF)
            ?.takeIf { packet.command == NOTIFICATION }

    private const val NOTIFICATION = 0x0204
    private const val REQUEST_PHONE_OPERATION = 0x0502
    private const val BATTERY_RESPONSE = 0x8106
    private const val EVENT_BATTERY = 1
    private const val WEAR_RESPONSE = 0x8109
    private const val EVENT_WEAR = 2
    private const val EVENT_EAR_FIT = 4
    private const val PHONE_FIND_START = 5
    private const val PHONE_FIND_STOP = 6
}
