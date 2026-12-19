package com.n4r.earpilot.companion

import com.n4r.earpilot.AppLocales
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import timber.log.Timber

/** System-bound bridge that restores the headset service even when the app process is absent. */
@RequiresApi(Build.VERSION_CODES.S)
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
class HeadsetPresenceService : CompanionDeviceService() {
    private val a2dpReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action != BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) return
            val device = intent.bluetoothDevice() ?: return
            val connected = intent.getIntExtra(
                BluetoothProfile.EXTRA_STATE,
                BluetoothProfile.STATE_DISCONNECTED,
            ) == BluetoothProfile.STATE_CONNECTED
            val snapshot = HeadsetCompanionStore.read(context)
            if (shouldRestoreCompanionForA2dp(
                    rememberedAddress = snapshot.deviceAddress,
                    eventAddress = device.address,
                    connected = connected,
                    serviceEnabled = HeadsetCompanionStore.isServiceEnabled(context),
                )
            ) {
                restoreConnection()
            } else if (!connected && snapshot.deviceAddress.equals(device.address, ignoreCase = true)) {
                publishDisconnected()
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocales.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this,
            a2dpReceiver,
            IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        restoreConnection()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(a2dpReceiver) }
        super.onDestroy()
    }

    override fun onDeviceAppeared(address: String) {
        restoreConnection()
    }

    override fun onDeviceDisappeared(address: String) {
        publishDisconnected()
    }

    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        restoreConnection()
    }

    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        publishDisconnected()
    }

    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        when (event.event) {
            DevicePresenceEvent.EVENT_BT_CONNECTED,
            DevicePresenceEvent.EVENT_BLE_APPEARED,
            DevicePresenceEvent.EVENT_SELF_MANAGED_APPEARED -> restoreConnection()

            DevicePresenceEvent.EVENT_BT_DISCONNECTED,
            DevicePresenceEvent.EVENT_BLE_DISAPPEARED,
            DevicePresenceEvent.EVENT_SELF_MANAGED_DISAPPEARED -> publishDisconnected()
        }
    }

    private fun restoreConnection() {
        if (!HeadsetCompanionStore.isServiceEnabled(this)) return
        runCatching { HeadsetCompanionService.start(this) }
            .onFailure { Timber.tag(TAG).w(it, "Companion presence restore was deferred") }
    }

    private fun publishDisconnected() {
        val disconnected = HeadsetCompanionStore.read(this).copy(
            connected = false,
            connectionLabel = CompanionMessage.DISCONNECTED,
            operationMessage = null,
        )
        HeadsetCompanionStore.write(this, disconnected)
        HeadsetWidgetProvider.updateAll(this, disconnected)
        AncQuickTileService.requestRefresh(this)
    }

    private companion object {
        const val TAG = "HeadsetPresenceService"
    }
}

@Suppress("DEPRECATION")
private fun Intent.bluetoothDevice(): BluetoothDevice? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
    } else {
        getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
    }
