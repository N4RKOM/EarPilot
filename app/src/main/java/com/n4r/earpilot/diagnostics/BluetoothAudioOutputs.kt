package com.n4r.earpilot.diagnostics

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/**
 * Finds the Android media output that belongs to the remembered headset.
 *
 * Taking the first Bluetooth output sent search tones and hearing previews to a
 * speaker or car kit whenever another Bluetooth audio device was also connected.
 */
internal fun AudioManager.findBluetoothAudioOutput(preferredAddress: String?): AudioDeviceInfo? =
    selectBluetoothAudioOutput(
        outputs = getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter(::isBluetoothMediaOutput),
        preferredAddress = preferredAddress,
        address = { device ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) device.address else null
        },
    )

private fun isBluetoothMediaOutput(device: AudioDeviceInfo): Boolean =
    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            (device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))

/**
 * Pure selection over already filtered Bluetooth outputs.
 *
 * Without a remembered headset the first output is used. With one, only a matching
 * output is accepted. Android before 9 exposes no addresses, so there the choice
 * falls back to the only reliable option: a single Bluetooth output.
 */
internal fun <T> selectBluetoothAudioOutput(
    outputs: List<T>,
    preferredAddress: String?,
    address: (T) -> String?,
): T? {
    val preferred = preferredAddress?.normalizedMac() ?: return outputs.firstOrNull()
    outputs.firstOrNull { output -> addressMatches(address(output), preferred) }?.let { return it }
    val addressesKnown = outputs.any { output -> !address(output)?.normalizedMac().isNullOrEmpty() }
    return if (!addressesKnown && outputs.size == 1) outputs.single() else null
}

/** Android may anonymize Bluetooth addresses as XX:XX:XX:XX:AB:CD; compare the visible part. */
private fun addressMatches(candidate: String?, preferred: String): Boolean {
    val normalized = candidate?.normalizedMac()?.takeIf(String::isNotEmpty) ?: return false
    if (normalized == preferred) return true
    if (!normalized.startsWith(ANONYMIZED_PREFIX)) return false
    val visibleSuffix = normalized.removePrefix(ANONYMIZED_PREFIX)
    return visibleSuffix.isNotEmpty() && preferred.endsWith(visibleSuffix)
}

private fun String.normalizedMac(): String = trim().uppercase()

private const val ANONYMIZED_PREFIX = "XX:XX:XX:XX:"
