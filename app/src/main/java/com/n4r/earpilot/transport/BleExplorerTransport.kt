package com.n4r.earpilot.transport

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.asConnectionFailure
import com.n4r.earpilot.util.fail

/** BLE diagnostic explorer. It discovers GATT and allows only reads/subscriptions, never value writes. */
@Singleton
@SuppressLint("MissingPermission")
class BleExplorerTransport @Inject constructor(@param:ApplicationContext private val context: Context) : HeadsetTransport {
    override val mode = TransportMode.BLE_EXPLORER
    private val _state = MutableStateFlow<TransportState>(TransportState.Disconnected)
    override val state = _state.asStateFlow()
    private val _events = MutableSharedFlow<TransportEvent>(extraBufferCapacity = 128)
    override val events = _events.asSharedFlow()
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var manualDisconnect = true
    private var connectWaiter: CompletableDeferred<Result<Unit>>? = null
    private var descriptorWaiter: CompletableDeferred<Result<Unit>>? = null

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(active: BluetoothGatt, status: Int, newState: Int) {
            if (gatt !== active) {
                runCatching { active.close() }
                return
            }
            val address = active.device.address
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                _state.value = TransportState.Connected(address)
                emit("GATT connected; discovering services")
                if (!active.discoverServices()) fail(address, "Service discovery could not start")
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                runCatching { active.close() }
                if (gatt === active) gatt = null
                val message = if (status == BluetoothGatt.GATT_SUCCESS) "Connection closed" else "GATT disconnected with status $status"
                _state.value = if (manualDisconnect) TransportState.Disconnected else TransportState.Error(address, message)
                emit(message); connectWaiter?.complete(Result.failure(IOException(message))); connectWaiter = null
            }
        }

        override fun onServicesDiscovered(active: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) { fail(active.device.address, "Service discovery failed: $status"); return }
            val services = active.services.map { service ->
                GattServiceInfo(service.uuid, service.characteristics.map { c ->
                    GattCharacteristicInfo(
                        service.uuid, c.uuid, c.properties,
                        c.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0,
                        c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0,
                        c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0,
                        c.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0,
                    )
                })
            }
            _state.value = TransportState.Ready(active.device.address, services)
            emit("Discovered ${services.size} services and ${services.sumOf { it.characteristics.size }} characteristics")
            connectWaiter?.complete(Result.success(Unit)); connectWaiter = null
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) { _events.tryEmit(TransportEvent.RawRx(value.copyOf())) }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            c.value?.let { _events.tryEmit(TransportEvent.RawRx(it.copyOf())) }
        }
        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            descriptorWaiter?.complete(if (status == BluetoothGatt.GATT_SUCCESS) Result.success(Unit) else Result.failure(IOException("CCCD write failed: $status"))); descriptorWaiter = null
        }
        private fun fail(address: String, message: String) { _state.value = TransportState.Error(address, message); emit(message); connectWaiter?.complete(Result.failure(IOException(message))); connectWaiter = null }
    }

    override suspend fun connect(address: String): Result<Unit> {
        return try {
            disconnect()
            manualDisconnect = false
            _state.value = TransportState.Connecting(address)
            emit("Opening GATT connection. No characteristic data will be written.")
            val waiter = CompletableDeferred<Result<Unit>>(); connectWaiter = waiter
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                ?: fail(FailureKind.BLUETOOTH, "Bluetooth adapter is unavailable")
            gatt = adapter.getRemoteDevice(address)
                .connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            val result = withTimeout(15_000) { waiter.await() }
            result.exceptionOrNull()?.let { Result.failure(it.asConnectionFailure()) } ?: result
        } catch (e: TimeoutCancellationException) {
            failConnect(address, "GATT connection timed out", e)
        } catch (e: CancellationException) {
            closeCurrentGatt()
            throw e
        } catch (e: Exception) {
            failConnect(address, e.message ?: e.javaClass.simpleName, e)
        }
    }

    override suspend fun disconnect() {
        manualDisconnect = true
        connectWaiter?.cancel(); connectWaiter = null; descriptorWaiter?.cancel(); descriptorWaiter = null
        closeCurrentGatt()
        _state.value = TransportState.Disconnected
    }

    override suspend fun enableNotifications(serviceUuid: UUID, characteristicUuid: UUID): Result<Unit> = try {
        val active = gatt ?: fail(FailureKind.CONNECTION, "BLE is not connected")
        val c = active.getService(serviceUuid)?.getCharacteristic(characteristicUuid) ?: error("Characteristic not found")
        require(c.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) { "Characteristic does not support notifications" }
        check(active.setCharacteristicNotification(c, true)) { "Local notification registration failed" }
        val descriptor = c.getDescriptor(CCCD_UUID) ?: error("CCCD descriptor is missing")
        val value = if (c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        val waiter = CompletableDeferred<Result<Unit>>(); descriptorWaiter = waiter
        val started = if (Build.VERSION.SDK_INT >= 33) active.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            active.writeDescriptor(descriptor)
        }
        check(started) { "CCCD operation was rejected" }
        withTimeout(7_000) { waiter.await() }.onSuccess { emit("Notifications enabled for $characteristicUuid") }
    } catch (e: Throwable) {
        descriptorWaiter?.cancel(); descriptorWaiter = null
        emit("Notification setup failed: ${e.message}"); Result.failure(e)
    }

    private fun emit(message: String) { _events.tryEmit(TransportEvent.Log(message)) }

    private fun failConnect(address: String, reason: String, error: Exception): Result<Unit> {
        connectWaiter?.cancel(); connectWaiter = null
        closeCurrentGatt()
        _state.value = TransportState.Error(address, reason)
        emit(reason)
        return Result.failure(if (error is TimeoutCancellationException) error else error.asConnectionFailure())
    }

    private fun closeCurrentGatt() {
        val old = gatt
        gatt = null
        runCatching { old?.disconnect() }
        runCatching { old?.close() }
    }

    companion object { val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb") }
}
