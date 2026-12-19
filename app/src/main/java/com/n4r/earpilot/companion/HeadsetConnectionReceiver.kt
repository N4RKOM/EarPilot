package com.n4r.earpilot.companion

import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import dagger.hilt.android.AndroidEntryPoint
import com.n4r.earpilot.repository.DiagnosticPreferences
import timber.log.Timber
import javax.inject.Inject

/** Wakes the companion connection when the remembered headset reconnects to Android. */
@AndroidEntryPoint
class HeadsetConnectionReceiver : BroadcastReceiver() {
    @Inject lateinit var preferences: DiagnosticPreferences

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) return
        val device = intent.bluetoothDevice() ?: return
        if (!device.address.equals(preferences.rememberedDeviceAddress, ignoreCase = true)) return

        when (intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)) {
            BluetoothProfile.STATE_CONNECTED -> {
                if (!shouldRestoreCompanionForA2dp(
                        rememberedAddress = preferences.rememberedDeviceAddress,
                        eventAddress = device.address,
                        connected = true,
                        serviceEnabled = HeadsetCompanionStore.isServiceEnabled(context),
                    )
                ) return
                runCatching { HeadsetCompanionService.start(context) }
                    .onFailure { Timber.tag(TAG).w(it, "Background companion restore was deferred") }
            }
            BluetoothProfile.STATE_DISCONNECTED -> {
                val disconnected = HeadsetCompanionStore.read(context).copy(
                    connected = false,
                    connectionLabel = CompanionMessage.DISCONNECTED,
                    operationMessage = null,
                )
                HeadsetCompanionStore.write(context, disconnected)
                HeadsetWidgetProvider.updateAll(context, disconnected)
                AncQuickTileService.requestRefresh(context)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun Intent.bluetoothDevice(): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    private companion object {
        const val TAG = "HeadsetConnectionReceiver"
    }
}
