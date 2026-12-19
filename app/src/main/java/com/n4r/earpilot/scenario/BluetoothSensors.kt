package com.n4r.earpilot.scenario

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import timber.log.Timber

internal fun hasBluetoothConnectPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
        PackageManager.PERMISSION_GRANTED

/** Paired devices for the editor, by name. */
@SuppressLint("MissingPermission")
fun bondedBluetoothDevices(context: Context): List<BluetoothTarget> {
    if (!hasBluetoothConnectPermission(context)) return emptyList()
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
    return runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        .map { device -> BluetoothTarget(device.address.uppercase(), device.displayName()) }
        .sortedBy { it.name.lowercase() }
}

@SuppressLint("MissingPermission")
private fun BluetoothDevice.displayName(): String {
    val alias = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runCatching { alias }.getOrNull() else null
    return alias?.takeIf { it.isNotBlank() } ?: name?.takeIf { it.isNotBlank() } ?: address
}

/**
 * Addresses of connected Bluetooth devices. The audio and call profiles give the starting
 * set (a car usually holds both); link events keep it current. Null until the first set.
 */
@SuppressLint("MissingPermission")
internal fun connectedBluetoothFlow(context: Context): Flow<Set<String>?> {
    if (!hasBluetoothConnectPermission(context)) return flowOf(null)
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return flowOf(null)
    return callbackFlow {
        val connected = mutableSetOf<String>()
        var seeded = false
        fun publish() {
            if (seeded) trySend(connected.toSet())
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    BluetoothAdapter.ACTION_STATE_CHANGED -> {
                        val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF)
                        if (state != BluetoothAdapter.STATE_ON) connected.clear()
                    }
                    else -> {
                        val device = IntentCompat.getParcelableExtra(
                            intent,
                            BluetoothDevice.EXTRA_DEVICE,
                            BluetoothDevice::class.java,
                        ) ?: return
                        val address = device.address.uppercase()
                        if (intent.action == BluetoothDevice.ACTION_ACL_CONNECTED) {
                            connected += address
                        } else {
                            connected -= address
                        }
                    }
                }
                publish()
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val proxies = mutableListOf<Pair<Int, BluetoothProfile>>()
        var pendingProfiles = SEED_PROFILES.size
        fun seedDone() {
            if (seeded) return
            seeded = true
            publish()
        }
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                proxies += profile to proxy
                runCatching { proxy.connectedDevices }.getOrDefault(emptyList())
                    .forEach { connected += it.address.uppercase() }
                pendingProfiles -= 1
                if (pendingProfiles <= 0) seedDone() else publish()
            }

            override fun onServiceDisconnected(profile: Int) = Unit
        }
        SEED_PROFILES.forEach { profile ->
            val requested = runCatching { adapter.getProfileProxy(context, listener, profile) }.getOrDefault(false)
            if (!requested) pendingProfiles -= 1
        }
        if (pendingProfiles <= 0) seedDone()
        // A profile service that never answers (Bluetooth off) must not keep the state unknown.
        launch {
            delay(SEED_TIMEOUT_MS)
            seedDone()
        }
        awaitClose {
            runCatching { context.unregisterReceiver(receiver) }
            proxies.forEach { (profile, proxy) ->
                runCatching { adapter.closeProfileProxy(profile, proxy) }
                    .onFailure { Timber.w(it, "Bluetooth profile proxy did not close") }
            }
        }
    }.distinctUntilChanged()
}

private val SEED_PROFILES = listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)
private const val SEED_TIMEOUT_MS = 3_000L
