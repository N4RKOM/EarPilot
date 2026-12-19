package com.n4r.earpilot.scenario

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import timber.log.Timber

data class NearbyWifi(val ssid: String, val signalLevel: Int)

/** Signal strength on a 0..4 scale. */
internal fun wifiSignalLevel(rssi: Int): Int = when {
    rssi >= -55 -> 4
    rssi >= -66 -> 3
    rssi >= -77 -> 2
    rssi >= -88 -> 1
    else -> 0
}

/** One entry per name (2.4 and 5 GHz radios share it), strongest first, hidden networks dropped. */
internal fun nearbyNetworks(results: List<Pair<String?, Int>>): List<NearbyWifi> =
    results.mapNotNull { (ssid, rssi) -> normalizeSsid(ssid)?.takeIf(String::isNotEmpty)?.let { it to rssi } }
        .groupBy { it.first.lowercase() }
        .map { (_, entries) ->
            val strongest = entries.maxBy { it.second }
            NearbyWifi(strongest.first, wifiSignalLevel(strongest.second))
        }
        .sortedWith(compareByDescending<NearbyWifi> { it.signalLevel }.thenBy { it.ssid.lowercase() })

/**
 * Networks the phone currently sees. The cached results come at once; a new scan is asked
 * for, but Android throttles apps to a few scans every two minutes, so it may not run.
 */
@SuppressLint("MissingPermission")
fun nearbyWifiFlow(context: Context): Flow<List<NearbyWifi>> {
    if (!ScenarioPermissions.hasForegroundLocation(context)) return flowOf(emptyList())
    val wifi = context.applicationContext.getSystemService(WifiManager::class.java) ?: return flowOf(emptyList())
    return callbackFlow {
        fun publish() {
            val results = runCatching { wifi.scanResults }
                .onFailure { Timber.w(it, "Wi-Fi scan results are unavailable") }
                .getOrDefault(emptyList())
            trySend(nearbyNetworks(results.map { it.ssidName() to it.level }))
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = publish()
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        publish()
        @Suppress("DEPRECATION")
        runCatching { wifi.startScan() }
        awaitClose { runCatching { context.unregisterReceiver(receiver) } }
    }
}

@Suppress("DEPRECATION")
private fun ScanResult.ssidName(): String? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        // A name that is not valid UTF-8 comes as hex without quotes; it is shown as is.
        wifiSsid?.toString()
    } else {
        SSID
    }
