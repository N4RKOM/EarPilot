package com.n4r.earpilot.transport

import android.bluetooth.BluetoothDevice
import java.util.UUID

enum class TransportMode(val title: String, val description: String) {
    STANDARD_SPP("Standard SPP", "WM SimpleSpp или TL OPPOv1 через стандартный RFCOMM"),
    AIROHA_SPP("Airoha SPP", "Диагностическое подключение LD / Airoha RACE"),
    BLE_EXPLORER("BLE Explorer", "Только поиск сервисов и характеристик"),
}

/**
 * Wire protocol confirmed for one Bluetooth MAC address.
 *
 * STANDARD_SPP is only a socket transport: both TL and WM use it. Keeping the
 * protocol family separate prevents a TL probe from being sent to an unknown
 * WM device (and vice versa).
 */
enum class ProtocolFamily(val title: String, val description: String) {
    UNKNOWN("Не определён", "Подключение пассивное, команды не отправляются"),
    TL_OPPO_V1("TL / OPPOv1", "Realme TL в оболочке OPPOv1"),
    WM_SIMPLE_SPP("WM / SimpleSpp", "RMV, HMAC-SHA256 и CRC16"),
    LD_AIROHA_RACE("LD / Airoha RACE", "RACE через Airoha SPP"),
    BLE_GATT("BLE GATT", "Диагностический просмотр GATT"),
}

enum class BluetoothAvailability {
    UNAVAILABLE,
    OFF,
    TURNING_OFF,
    TURNING_ON,
    ON,
}

data class BondedDeviceInfo(
    val name: String?,
    val address: String,
    val bondState: Int,
    val type: Int,
)

data class GattCharacteristicInfo(
    val serviceUuid: UUID,
    val uuid: UUID,
    val properties: Int,
    val canRead: Boolean,
    val canNotify: Boolean,
    val canIndicate: Boolean,
    val canWrite: Boolean,
)

data class GattServiceInfo(val uuid: UUID, val characteristics: List<GattCharacteristicInfo>)

sealed interface TransportState {
    data object Disconnected : TransportState
    data class BluetoothOff(val address: String?) : TransportState
    data class Connecting(val address: String) : TransportState
    data class Reconnecting(val address: String, val attempt: Int, val delaySeconds: Long) : TransportState
    data class Connected(val address: String) : TransportState
    data class Ready(val address: String, val services: List<GattServiceInfo> = emptyList()) : TransportState
    data class Error(val address: String?, val message: String) : TransportState
}

sealed interface TransportEvent {
    data class Log(val message: String) : TransportEvent
    data class RawRx(val bytes: ByteArray) : TransportEvent
    data class RawTx(val bytes: ByteArray) : TransportEvent
}
