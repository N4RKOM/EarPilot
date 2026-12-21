package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.FeatureSwitch
import com.n4r.earpilot.protocol.HardwareDiagnosticResult
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.TlPacket
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.ensure
import com.n4r.earpilot.util.runSuspendCatching
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Owns read-only TL queries, capability-driven synchronization, and diagnostics. */
internal class TlQueryController(
    private val protocolFamily: () -> ProtocolFamily,
    private val currentState: () -> TlHeadsetState,
    private val commands: ProtocolCommandSender,
) {
    suspend fun requestBattery(): Result<Unit> =
        commands.tl(TL_GET_BATTERY, byteArrayOf()).map { Unit }

    suspend fun requestWearStatus(): Result<Unit> =
        commands.tl(TL_GET_WEAR_STATUS, byteArrayOf()).map { Unit }

    suspend fun requestNoiseControl(): Result<Unit> = runSuspendCatching {
        commands.tl(TL_GET_NOISE_CONTROL, TL_NOISE_CURRENT_QUERY).getOrThrow()
        commands.tl(TL_GET_NOISE_CONTROL, TL_NOISE_CYCLE_QUERY).getOrThrow()
    }

    suspend fun requestTouchControls(): Result<Unit> =
        commands.tl(TL_GET_TOUCH_CONTROLS, TOUCH_FUNCTION_QUERY).map { Unit }

    suspend fun requestFeatureSwitches(): Result<Unit> =
        commands.tl(TL_GET_FEATURE_SWITCHES, FEATURE_SWITCH_QUERY).map { Unit }

    suspend fun requestCapabilities(): Result<Unit> =
        commands.tl(TL_GET_CAPABILITIES, byteArrayOf()).map { Unit }

    /**
     * Multi-band headsets (Buds Air 8 Pro) answer only 0x012C and ignore 0x0124; older ones do
     * the opposite. The command that worked is remembered so the other is not retried each time.
     */
    suspend fun requestDynamicBass(): Result<Unit> {
        val order = if (dynamicBassSingleBand) {
            listOf(TL_GET_DYNAMIC_BASS, TL_GET_MULTI_DYNAMIC_BASS)
        } else {
            listOf(TL_GET_MULTI_DYNAMIC_BASS, TL_GET_DYNAMIC_BASS)
        }
        var failure: Result<Unit>? = null
        for (command in order) {
            val result = commands.tl(command, byteArrayOf()).map { Unit }
            if (result.isSuccess) {
                dynamicBassSingleBand = command == TL_GET_DYNAMIC_BASS
                return result
            }
            failure = result
        }
        return failure ?: Result.success(Unit)
    }

    @Volatile
    private var dynamicBassSingleBand = false

    suspend fun requestMultiConnect(): Result<Unit> =
        commands.tl(TL_GET_MULTI_CONNECT, byteArrayOf()).map { Unit }

    suspend fun requestCustomEqualizers(): Result<Unit> =
        commands.tl(TL_GET_CUSTOM_EQ, byteArrayOf()).map { Unit }

    suspend fun requestPersonalizedNoiseProfile(): Result<Unit> =
        commands.tl(TL_GET_PERSONALIZED_NOISE_EXIST, byteArrayOf()).map { Unit }

    /** Best effort: not every model answers, and its picture colour is only a nicety. */
    suspend fun requestColorId(): Result<Unit> =
        commands.tl(TL_GET_COLOR_ID, byteArrayOf(), timeoutMillis = COLOR_ID_TIMEOUT_MS).map { Unit }

    suspend fun requestUseTime(): Result<Unit> =
        commands.tl(TL_GET_USE_TIME, byteArrayOf()).map { Unit }

    suspend fun runHardwareDiagnostic(featureId: Int): Result<Unit> = runSuspendCatching {
        require(featureId in HARDWARE_DIAGNOSTIC_FEATURES) {
            "Неподтверждённый ID аппаратной диагностики"
        }
        // The headset reports the outcome as a separate 0x812A event with its own transfer id,
        // after the person has done the requested action, so it never matches the request.
        // Wait for a fresh result of this check in the state instead of for a paired response.
        // Touch, case and charge checks are ignored by the headset unless its detection mode is
        // on (the original app enables it before the checks and disables it afterwards).
        setDetectionMode(enabled = true).getOrThrow()
        val result = try {
            val previous = currentState().lastHardwareDiagnostic?.serial ?: 0L
            coroutineScope {
                val send = async {
                    commands.tl(
                        TL_GET_HARDWARE_DIAGNOSTIC,
                        byteArrayOf(featureId.toByte()),
                        timeoutMillis = HARDWARE_DIAGNOSTIC_TIMEOUT_MS,
                    )
                }
                try {
                    withTimeoutOrNull(HARDWARE_DIAGNOSTIC_TIMEOUT_MS) {
                        awaitHardwareDiagnostic(featureId, previous, send)
                    }
                } finally {
                    send.cancel()
                }
            }
        } finally {
            withContext(NonCancellable) { setDetectionMode(enabled = false) }
        }
        checkNotNull(result) { "Наушники не вернули результат выбранной проверки" }
        check(result.passed) {
            "Действие не выполнено или выполнено другое"
        }
    }

    private suspend fun setDetectionMode(enabled: Boolean): Result<Unit> = commands.tl(
        TL_SET_DETECTION_ACTION,
        byteArrayOf(DETECTION_MODE_ACTION.toByte(), if (enabled) 1 else 0),
    ).map { Unit }

    private suspend fun awaitHardwareDiagnostic(
        featureId: Int,
        previousSerial: Long,
        send: Deferred<Result<TlPacket>>,
    ): HardwareDiagnosticResult {
        while (true) {
            currentState().lastHardwareDiagnostic
                ?.takeIf { it.serial > previousSerial && it.featureId == featureId }
                ?.let { return it }
            if (send.isCompleted) {
                // A missing paired response is expected; any other failure ends the check early.
                val failure = send.await().exceptionOrNull()
                if (failure != null && failure !is TimeoutException) throw failure
            }
            delay(HARDWARE_DIAGNOSTIC_POLL_MS)
        }
    }

    suspend fun requestAll(refreshCapabilities: Boolean = true): Result<Unit> = runSuspendCatching {
        val failures = mutableListOf<String>()
        suspend fun attempt(label: String, block: suspend () -> Result<*>) {
            block().exceptionOrNull()?.let {
                failures += "$label: ${it.message ?: it.javaClass.simpleName}"
            }
        }

        ensure(protocolFamily() == ProtocolFamily.TL_OPPO_V1, FailureKind.PROTOCOL) {
            "Протокол TL не подтверждён для этого устройства"
        }
        if (refreshCapabilities || currentState().capabilities == null) {
            attempt("capabilities") {
                requestCapabilities()
            }
        }
        val capabilities = currentState().capabilities
            ?: error("Наушники не вернули корректную карту возможностей")

        if (capabilities.firmwareVersions) attempt("firmware") {
            commands.tl(TL_GET_FIRMWARE, byteArrayOf())
        }
        if (capabilities.battery) attempt("battery") { requestBattery() }
        if (capabilities.wearStatus) attempt("wear status") { requestWearStatus() }
        if (capabilities.noiseControl) attempt("noise control") { requestNoiseControl() }
        if (capabilities.equalizer) attempt("sound profile") {
            commands.tl(TL_GET_EQ_PRESET, byteArrayOf())
        }
        if (capabilities.touchControls) attempt("touch controls") { requestTouchControls() }
        if (capabilities.featureSwitches) attempt("feature switches") {
            requestFeatureSwitches()
        }
        if (currentState().featureSwitches[FeatureSwitch.DUAL_CONNECTION.id] == true) {
            attempt("dual connection devices") { requestMultiConnect() }
        }
        if (
            capabilities.dynamicBassLevel ||
            currentState().featureSwitches.containsKey(FeatureSwitch.DYNAMIC_BASS.id)
        ) {
            attempt("dynamic bass") { requestDynamicBass() }
        }
        if (capabilities.customEqualizer) {
            attempt("custom equalizer") { requestCustomEqualizers() }
        }
        if (capabilities.personalizedNoiseCalibration) {
            attempt("personalized noise profile") { requestPersonalizedNoiseProfile() }
        }
        if (capabilities.useTime) attempt("use time") { requestUseTime() }
        if (currentState().colorId == null) requestColorId()

        if (failures.isNotEmpty()) {
            error("Чтение завершено с ошибками (${failures.size}): ${failures.joinToString("; ")}")
        }
    }

    /**
     * Restores only volatile controls after process start. The stable capability
     * map is supplied by the per-device cache and can still be refreshed through
     * the explicit full synchronization action.
     */
    suspend fun requestStartupSync(): Result<Unit> = runSuspendCatching {
        val capabilities = currentState().capabilities
            ?: error("Карта возможностей ещё не сохранена для этих наушников")
        val failures = mutableListOf<String>()
        suspend fun attempt(label: String, block: suspend () -> Result<*>) {
            block().exceptionOrNull()?.let {
                failures += "$label: ${it.message ?: it.javaClass.simpleName}"
            }
        }

        ensure(protocolFamily() == ProtocolFamily.TL_OPPO_V1, FailureKind.PROTOCOL) {
            "Протокол TL не подтверждён для этого устройства"
        }
        if (capabilities.battery) attempt("battery") { requestBattery() }
        if (capabilities.wearStatus) attempt("wear status") { requestWearStatus() }
        if (capabilities.noiseControl) attempt("noise control") { requestNoiseControl() }
        if (capabilities.equalizer) attempt("sound profile") {
            commands.tl(TL_GET_EQ_PRESET, byteArrayOf())
        }
        if (capabilities.featureSwitches) attempt("feature switches") {
            requestFeatureSwitches()
        }
        if (currentState().colorId == null) requestColorId()

        if (failures.isNotEmpty()) {
            error("Быстрое чтение завершено с ошибками (${failures.size}): ${failures.joinToString("; ")}")
        }
    }

    suspend fun requestOverview(): Result<Unit> = runSuspendCatching {
        commands.tl(TL_GET_CAPABILITIES, byteArrayOf()).getOrThrow()
        commands.tl(TL_GET_FIRMWARE, byteArrayOf()).getOrThrow()
        commands.tl(TL_GET_EQ_PRESET, byteArrayOf()).getOrThrow()
    }

    private companion object {
        const val TL_GET_CAPABILITIES = 0x0100
        const val TL_GET_FIRMWARE = 0x0105
        const val TL_GET_BATTERY = 0x0106
        const val TL_GET_TOUCH_CONTROLS = 0x0108
        const val TL_GET_WEAR_STATUS = 0x0109
        const val TL_GET_COLOR_ID = 0x010B
        const val COLOR_ID_TIMEOUT_MS = 3_000L
        const val TL_GET_NOISE_CONTROL = 0x010C
        const val TL_GET_FEATURE_SWITCHES = 0x010D
        const val TL_GET_EQ_PRESET = 0x010F
        const val TL_GET_DYNAMIC_BASS = 0x0124
        const val TL_GET_MULTI_DYNAMIC_BASS = 0x012C
        const val TL_GET_MULTI_CONNECT = 0x0112
        const val TL_GET_PERSONALIZED_NOISE_EXIST = 0x011A
        const val TL_GET_CUSTOM_EQ = 0x0122
        const val TL_GET_USE_TIME = 0x0128
        const val TL_GET_HARDWARE_DIAGNOSTIC = 0x012A
        const val TL_ACTION_NOISE_REDUCTION = 1
        const val TL_ACTION_NOISE_CYCLE = 2
        const val TL_ENABLED = 1
        /** Long enough to tap, wear, remove or put the earbuds in the case after starting. */
        const val HARDWARE_DIAGNOSTIC_TIMEOUT_MS = 30_000L
        const val HARDWARE_DIAGNOSTIC_POLL_MS = 100L
        const val TL_SET_DETECTION_ACTION = 0x040D
        /** Headset detection mode in the 0x040D action set; value 1 enables, 0 disables. */
        const val DETECTION_MODE_ACTION = 9
        val HARDWARE_DIAGNOSTIC_FEATURES = 1..15
        val TOUCH_FUNCTION_QUERY = byteArrayOf(
            14, 1, 3, 4, 5, 6, 11, 12, 8, 13, 17, 31, 26, 27, 0,
        )
        val TL_NOISE_CYCLE_QUERY =
            byteArrayOf(TL_ACTION_NOISE_CYCLE.toByte(), TL_ENABLED.toByte())
        val TL_NOISE_CURRENT_QUERY =
            byteArrayOf(TL_ACTION_NOISE_REDUCTION.toByte(), TL_ENABLED.toByte())
        val FEATURE_SWITCH_QUERY = byteArrayOf(
            FeatureSwitch.queryOrder.size.toByte(),
            *FeatureSwitch.queryOrder.map { it.id.toByte() }.toByteArray(),
        )
    }
}
