package com.n4r.earpilot.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import dagger.hilt.android.qualifiers.ApplicationContext
import com.n4r.earpilot.protocol.OplusFastPairAdvertisement
import com.n4r.earpilot.protocol.OplusFastPairAdvertisementParser
import com.n4r.earpilot.util.AppLog
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.ensure
import com.n4r.earpilot.util.fail
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class FastPairScanResult(
    val address: String,
    val advertisedName: String?,
    val rssi: Int,
    val advertisement: OplusFastPairAdvertisement,
    val timestampNanos: Long,
)

@Singleton
class FastPairScanner @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val appLog: AppLog,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _results = MutableStateFlow<List<FastPairScanResult>>(emptyList())
    val results = _results.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning = _scanning.asStateFlow()
    /** The last scan failure; the UI shows a message chosen by its failure kind. */
    private val _failure = MutableStateFlow<Throwable?>(null)
    val failure = _failure.asStateFlow()
    private var activeScanner: BluetoothLeScanner? = null
    private val stopRunnable = Runnable { stop() }

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            process(result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach(::process)
        }

        override fun onScanFailed(errorCode: Int) {
            activeScanner = null
            _scanning.value = false
            mainHandler.removeCallbacks(stopRunnable)
            _failure.value = IllegalStateException("Fast Pair BLE scan failed ($errorCode)")
            appLog.error("Fast Pair BLE scan failed: $errorCode")
        }
    }

    @SuppressLint("MissingPermission")
    fun start(): Result<Unit> = runCatching {
        stop()
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: fail(FailureKind.BLUETOOTH, "Адаптер Bluetooth недоступен")
        ensure(adapter.isEnabled, FailureKind.BLUETOOTH) { "Bluetooth выключен" }
        val scanner = adapter.bluetoothLeScanner ?: error("BLE-сканер недоступен")
        _results.value = emptyList()
        _failure.value = null
        scanner.startScan(
            null,
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
            callback,
        )
        activeScanner = scanner
        _scanning.value = true
        mainHandler.postDelayed(stopRunnable, SCAN_DURATION_MS)
        appLog.info("Fast Pair BLE scan started")
    }.onFailure { error ->
        activeScanner = null
        _scanning.value = false
        _failure.value = error
        appLog.error("Could not start Fast Pair BLE scan: ${error.message ?: error.javaClass.simpleName}")
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        mainHandler.removeCallbacks(stopRunnable)
        val scanner = activeScanner
        activeScanner = null
        if (scanner != null) {
            runCatching { scanner.stopScan(callback) }
                .onFailure { appLog.error(it.message ?: "Could not stop Fast Pair BLE scan") }
            appLog.info("Fast Pair BLE scan stopped; found ${_results.value.size} compatible devices")
        }
        _scanning.value = false
    }

    @SuppressLint("MissingPermission")
    private fun process(result: ScanResult) {
        val record = result.scanRecord ?: return
        val advertisement = sequenceOf(
            OplusFastPairAdvertisement.REALME_COMPANY_ID,
            OplusFastPairAdvertisement.OPLUS_COMPANY_ID,
        ).mapNotNull { companyId ->
            record.getManufacturerSpecificData(companyId)?.let { data ->
                OplusFastPairAdvertisementParser.parse(companyId, data)
            }
        }.firstOrNull() ?: return
        val address = runCatching { result.device.address }.getOrNull() ?: return
        val advertisedName = record.deviceName ?: runCatching { result.device.name }.getOrNull()
        val item = FastPairScanResult(
            address = address,
            advertisedName = advertisedName,
            rssi = result.rssi,
            advertisement = advertisement,
            timestampNanos = result.timestampNanos,
        )
        _results.update { current -> mergeFastPairScanResult(current, item) }
    }

    companion object {
        private const val SCAN_DURATION_MS = 12_000L
    }
}

internal fun mergeFastPairScanResult(
    current: List<FastPairScanResult>,
    update: FastPairScanResult,
): List<FastPairScanResult> = (current.filterNot {
    it.address.equals(update.address, ignoreCase = true)
} + update).sortedWith(
    compareByDescending<FastPairScanResult> {
        it.advertisement.productId == OplusFastPairAdvertisement.REALME_BUDS_AIR_5_PRO_PRODUCT_ID
    }.thenByDescending(FastPairScanResult::rssi),
)
