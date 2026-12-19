package com.n4r.earpilot.scenario

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import timber.log.Timber

/** What the scenario triggers need from Android, and whether the user has granted it. */
object ScenarioPermissions {
    fun hasForegroundLocation(context: Context): Boolean =
        granted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    /** The service reads Wi-Fi names and positions without the app on screen. */
    fun hasBackgroundLocation(context: Context): Boolean =
        hasForegroundLocation(context) && (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            )

    fun locationServicesEnabled(context: Context): Boolean =
        context.getSystemService(LocationManager::class.java)
            ?.let(LocationManagerCompat::isLocationEnabled) ?: false

    private fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

/**
 * SSID of the current Wi-Fi network: "" while none is connected, null while unknown (no
 * location permission, so Android hides the name).
 */
@SuppressLint("MissingPermission")
internal fun wifiSsidFlow(context: Context): Flow<String?> {
    if (!ScenarioPermissions.hasForegroundLocation(context)) return flowOf(null)
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return flowOf(null)
    return callbackFlow {
        val wifiNetworks = mutableMapOf<Network, String?>()
        fun publish() {
            trySend(wifiNetworks.values.firstOrNull { !it.isNullOrEmpty() } ?: if (wifiNetworks.isEmpty()) "" else null)
        }
        val onCapabilities = { network: Network, capabilities: NetworkCapabilities ->
            wifiNetworks[network] = ssidOf(context, capabilities)
            publish()
        }
        val onLost = { network: Network ->
            wifiNetworks.remove(network)
            publish()
        }
        // Android 12+ redacts the SSID in callbacks unless the callback asks for location info.
        val callback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                    onCapabilities(network, capabilities)

                override fun onLost(network: Network) = onLost(network)
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                    onCapabilities(network, capabilities)

                override fun onLost(network: Network) = onLost(network)
            }
        }
        // No callback arrives at all while Wi-Fi is off. Existing networks are reported
        // right after registration; an early "" would look like a disconnect.
        launch {
            delay(NO_WIFI_SETTLE_MS)
            if (wifiNetworks.isEmpty()) trySend("")
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        runCatching { connectivity.registerNetworkCallback(request, callback) }
            .onFailure { Timber.w(it, "Wi-Fi callback could not be registered") }
        awaitClose { runCatching { connectivity.unregisterNetworkCallback(callback) } }
    }.distinctUntilChanged()
}

@Suppress("DEPRECATION")
private fun ssidOf(context: Context, capabilities: NetworkCapabilities): String? {
    val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        capabilities.transportInfo as? WifiInfo
    } else {
        null
    } ?: context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo
    return normalizeSsid(info?.ssid)
}

/** Current Wi-Fi name for the editor's "use current network" button. */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
fun currentWifiSsid(context: Context): String? {
    if (!ScenarioPermissions.hasForegroundLocation(context)) return null
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
    if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return null
    val fromCapabilities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        normalizeSsid((capabilities.transportInfo as? WifiInfo)?.ssid)
    } else {
        null
    }
    return fromCapabilities?.takeIf { it.isNotEmpty() }
        ?: normalizeSsid(context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid)
            ?.takeIf { it.isNotEmpty() }
}

/**
 * Low-power position updates from the network provider (cell and Wi-Fi), with the passive
 * provider picking up fixes other apps already paid for. Areas are hundreds of metres,
 * so GPS is not worth its battery cost.
 */
@SuppressLint("MissingPermission")
internal fun locationFlow(context: Context): Flow<GeoPoint?> {
    if (!ScenarioPermissions.hasForegroundLocation(context)) return flowOf(null)
    val manager = context.getSystemService(LocationManager::class.java) ?: return flowOf(null)
    return callbackFlow {
        var best: Location? = null
        fun offer(location: Location) {
            val current = best
            // Ignore an older or much less accurate fix that arrives late from another provider.
            if (current != null && location.time < current.time - STALE_FIX_MS) return
            best = location
            trySend(GeoPoint(location.latitude, location.longitude, location.accuracy))
        }
        val listener = LocationListener(::offer)
        val providers = manager.allProviders.filter {
            it == LocationManager.NETWORK_PROVIDER || it == LocationManager.PASSIVE_PROVIDER ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it == LocationManager.FUSED_PROVIDER)
        }
        providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < LAST_KNOWN_MAX_AGE_MS }
            .maxByOrNull { it.time }
            ?.let(::offer)
        providers.forEach { provider ->
            runCatching {
                manager.requestLocationUpdates(
                    provider,
                    UPDATE_INTERVAL_MS,
                    UPDATE_DISTANCE_M,
                    listener,
                    Looper.getMainLooper(),
                )
            }.onFailure { Timber.w(it, "Location updates from $provider are unavailable") }
        }
        awaitClose { runCatching { manager.removeUpdates(listener) } }
    }
}

/** One fresh position for the editor's "use current location" button. */
@SuppressLint("MissingPermission")
fun lastKnownLocation(context: Context): GeoPoint? {
    if (!ScenarioPermissions.hasForegroundLocation(context)) return null
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    return manager.allProviders
        .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.time }
        ?.let { GeoPoint(it.latitude, it.longitude, it.accuracy) }
}

/** Asks for a new fix when the last known one is missing or old. */
@SuppressLint("MissingPermission")
fun requestCurrentLocation(context: Context, onResult: (GeoPoint?) -> Unit) {
    if (!ScenarioPermissions.hasForegroundLocation(context)) return onResult(null)
    val manager = context.getSystemService(LocationManager::class.java) ?: return onResult(null)
    val provider = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .firstOrNull { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        ?: return onResult(lastKnownLocation(context))
    LocationManagerCompat.getCurrentLocation(
        manager,
        provider,
        null as android.os.CancellationSignal?,
        ContextCompat.getMainExecutor(context),
        androidx.core.util.Consumer<Location?> { location ->
            onResult(location?.let { GeoPoint(it.latitude, it.longitude, it.accuracy) } ?: lastKnownLocation(context))
        },
    )
}

private const val NO_WIFI_SETTLE_MS = 2_000L
private const val UPDATE_INTERVAL_MS = 60_000L
private const val UPDATE_DISTANCE_M = 30f
private const val STALE_FIX_MS = 2 * 60_000L
private const val LAST_KNOWN_MAX_AGE_MS = 10 * 60_000L
