package com.n4r.earpilot.repository

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.n4r.earpilot.transport.BluetoothAvailability
import com.n4r.earpilot.util.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Owns Android Bluetooth adapter and A2DP profile observation for the repository facade. */
internal class BluetoothProfileConnectionTracker(
    private val context: Context,
    private val appLog: AppLog,
    private val hasPermissions: () -> Boolean,
    /** Called once per actual change, whether a broadcast or a direct read observed it. */
    private val onAvailabilityChanged: (previous: BluetoothAvailability, current: BluetoothAvailability) -> Unit,
    private val onDeviceConnected: (String?) -> Unit,
) {
    val availabilityState = MutableStateFlow(readAvailability())
    val connectedAudioAddressesState = MutableStateFlow<Set<String>>(emptySet())

    /** False until the A2DP profile proxy has listed the connected devices for the first time. */
    val connectedAudioAddressesKnown = MutableStateFlow(false)

    private var a2dpProfile: BluetoothA2dp? = null
    @Volatile private var a2dpProfileRequested = false

    private val profileListener = object : BluetoothProfile.ServiceListener {
        @SuppressLint("MissingPermission")
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile != BluetoothProfile.A2DP) return
            val a2dp = proxy as? BluetoothA2dp ?: return
            a2dpProfile = a2dp
            a2dpProfileRequested = true
            val connected = runCatching {
                a2dp.connectedDevices.mapNotNull { device ->
                    runCatching { device.address }.getOrNull()
                }.toSet()
            }.getOrElse {
                appLog.error(it.message ?: "Could not read connected A2DP devices")
                emptySet()
            }
            connectedAudioAddressesState.value = connected
            connectedAudioAddressesKnown.value = true
            connected.forEach(onDeviceConnected)
            appLog.info("Loaded ${connected.size} connected A2DP devices")
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile != BluetoothProfile.A2DP) return
            a2dpProfile = null
            a2dpProfileRequested = false
            connectedAudioAddressesState.value = emptySet()
        }
    }

    private val stateReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(receiverContext: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> handleAdapterState(intent)
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> handleA2dpState(intent)
            }
        }
    }

    fun start() {
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(context, stateReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        ensureTracking()
    }

    @SuppressLint("MissingPermission")
    fun ensureTracking() {
        if (!hasPermissions() || a2dpProfile != null || a2dpProfileRequested) return
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (!runCatching { adapter.isEnabled }.getOrDefault(false)) return
        a2dpProfileRequested = runCatching {
            adapter.getProfileProxy(context, profileListener, BluetoothProfile.A2DP)
        }.getOrDefault(false)
    }

    /**
     * Whether the phone has a Bluetooth link to [address] right now, read synchronously. The
     * A2DP list arrives about a second after a cold start, too late for the first frames;
     * this answers before it. Uses the hidden but long-standing BluetoothDevice.isConnected(),
     * so any failure is treated as not connected.
     */
    @SuppressLint("MissingPermission")
    fun isDeviceLinked(address: String): Boolean {
        if (!hasPermissions()) return false
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return false
        return runCatching {
            val device = adapter.getRemoteDevice(address)
            device.bondState == BluetoothDevice.BOND_BONDED &&
                BluetoothDevice::class.java.getMethod("isConnected").invoke(device) == true
        }.getOrDefault(false)
    }

    fun isEnabled(): Boolean {
        val availability = readAvailability()
        updateAvailability(availability)
        return availability == BluetoothAvailability.ON
    }

    /**
     * Single owner of availability transitions. A direct read used to overwrite the state
     * silently, so the broadcast that followed looked unchanged and its pause/resume
     * handling was skipped.
     */
    private fun updateAvailability(availability: BluetoothAvailability) {
        val previous = synchronized(this) {
            availabilityState.value.also { availabilityState.value = availability }
        }
        if (previous == availability) return
        onAvailabilityChanged(previous, availability)
        if (availability == BluetoothAvailability.ON) {
            ensureTracking()
        } else if (
            availability == BluetoothAvailability.OFF ||
            availability == BluetoothAvailability.TURNING_OFF
        ) {
            connectedAudioAddressesState.value = emptySet()
        }
    }

    private fun handleAdapterState(intent: Intent) {
        val availability = when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
            BluetoothAdapter.STATE_ON -> BluetoothAvailability.ON
            BluetoothAdapter.STATE_TURNING_ON -> BluetoothAvailability.TURNING_ON
            BluetoothAdapter.STATE_TURNING_OFF -> BluetoothAvailability.TURNING_OFF
            BluetoothAdapter.STATE_OFF -> BluetoothAvailability.OFF
            else -> readAvailability()
        }
        updateAvailability(availability)
    }

    @Suppress("DEPRECATION")
    private fun handleA2dpState(intent: Intent) {
        val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
        val address = runCatching { device?.address }.getOrNull() ?: return
        when (intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)) {
            BluetoothProfile.STATE_CONNECTED -> {
                updateAudioConnection(address, connected = true)
                onDeviceConnected(address)
            }
            BluetoothProfile.STATE_DISCONNECTED -> updateAudioConnection(address, connected = false)
        }
    }

    private fun updateAudioConnection(address: String, connected: Boolean) {
        connectedAudioAddressesState.update { current ->
            updatedAudioAddresses(current, address, connected)
        }
    }

    @SuppressLint("MissingPermission")
    private fun readAvailability(): BluetoothAvailability {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: return BluetoothAvailability.UNAVAILABLE
        return runCatching {
            when (adapter.state) {
                BluetoothAdapter.STATE_ON -> BluetoothAvailability.ON
                BluetoothAdapter.STATE_TURNING_ON -> BluetoothAvailability.TURNING_ON
                BluetoothAdapter.STATE_TURNING_OFF -> BluetoothAvailability.TURNING_OFF
                BluetoothAdapter.STATE_OFF -> BluetoothAvailability.OFF
                else -> BluetoothAvailability.UNAVAILABLE
            }
        }.getOrDefault(BluetoothAvailability.UNAVAILABLE)
    }
}

internal fun updatedAudioAddresses(
    current: Set<String>,
    address: String,
    connected: Boolean,
): Set<String> {
    val withoutAddress = current.filterNot { it.equals(address, ignoreCase = true) }.toSet()
    return if (connected) withoutAddress + address else withoutAddress
}
