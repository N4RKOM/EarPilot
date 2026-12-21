package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.*
import com.n4r.earpilot.util.AppLog
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.ensure
import com.n4r.earpilot.util.fail
import com.n4r.earpilot.util.runSuspendCatching
import kotlinx.coroutines.delay

/**
 * Owns persistent TL feature writes and read-back verification.
 *
 * Connection lifecycle and protocol-family persistence stay in [DiagnosticRepository].
 */
internal class TlMutationController(
    private val appLog: AppLog,
    private val currentState: () -> TlHeadsetState,
    private val updateState: ((TlHeadsetState) -> TlHeadsetState) -> Unit,
    private val commands: ProtocolCommandSender,
    private val queries: TlQueryController,
) {
    suspend fun setFeatureSwitch(
        feature: FeatureSwitch,
        enabled: Boolean,
    ): Result<Unit> = runSuspendCatching {
        ensure(feature.writable, FailureKind.UNSUPPORTED) { "${feature.name} is read-only" }
        ensure(currentState().featureSwitches.containsKey(feature.id), FailureKind.REFRESH_REQUIRED) {
            "Состояние функции устарело; прочитайте функции ещё раз"
        }
        sendTlCommand(
            TL_SET_FEATURE_SWITCH,
            byteArrayOf(feature.id.toByte(), if (enabled) 1 else 0),
        ).getOrThrow()
        queries.requestFeatureSwitches().getOrThrow()
        check(currentState().featureSwitches[feature.id] == enabled) {
            "Наушники подтвердили «${feature.name}», но повторное чтение не совпало"
        }
    }

    /** [type] selects the band on multi-band headsets; null addresses the single band. */
    suspend fun setDynamicBassLevel(value: Int, type: Int? = null): Result<Unit> = runSuspendCatching {
        val state = currentState()
        val current = (
            if (type == null) state.dynamicBass else state.dynamicBassBands.firstOrNull { it.type == type }
            ) ?: fail(FailureKind.REFRESH_REQUIRED, "Перед изменением прочитайте уровень динамического баса")
        check(state.featureSwitches[FeatureSwitch.DYNAMIC_BASS.id] == true) {
            "Перед изменением уровня включите динамический бас"
        }
        check(value in current.minValue..current.maxValue) {
            "Уровень динамического баса должен быть от ${current.minValue} до ${current.maxValue}"
        }
        val payload = buildList {
            add(current.minValue.toByte())
            add(current.maxValue.toByte())
            add(value.toByte())
            current.type?.takeIf { it > 0 }?.let { add(it.toByte()) }
        }.toByteArray()
        sendTlCommand(TL_SET_DYNAMIC_BASS, payload).getOrThrow()
        queries.requestDynamicBass().getOrThrow()
        val confirmed = if (type == null) {
            currentState().dynamicBass?.currentValue
        } else {
            currentState().dynamicBassBands.firstOrNull { it.type == type }?.currentValue
        }
        check(confirmed == value) {
            "Наушники подтвердили динамический бас, но не сообщили уровень $value"
        }
    }

    suspend fun setMultiConnect(
        device: MultiConnectDevice,
        action: MultiConnectAction,
    ): Result<Unit> = runSuspendCatching {
        val command = MultiConnectPolicy.prepare(
            dualConnectionEnabled =
                currentState().featureSwitches[FeatureSwitch.DUAL_CONNECTION.id] == true,
            devices = currentState().multiConnectDevices,
            requestedDevice = device,
            action = action,
        ).getOrThrow()
        sendTlCommand(TL_SET_MULTI_CONNECT, command.payload).getOrThrow()
        awaitMultiConnectConfirmation(command)
    }

    suspend fun setSpatialAudioMode(mode: SpatialAudioMode): Result<Unit> = runSuspendCatching {
        check(currentState().capabilities?.spatialAudioModes == true) {
            "Наушники не сообщили о поддержке режимов пространственного звука"
        }
        check(currentState().featureSwitches[FeatureSwitch.SPATIAL_AUDIO.id] == true) {
            "Перед выбором режима включите пространственный звук"
        }
        sendTlCommand(
            TL_SET_SPATIAL_AUDIO_MODE,
            byteArrayOf(mode.rawValue.toByte()),
        ).getOrThrow()
        updateCurrentState { it.copy(acknowledgedSpatialAudioMode = mode) }
        appLog.info("Spatial Audio mode acknowledged; protocol exposes no read-back query")
    }

    suspend fun saveCustomEqualizer(profile: CustomEqProfile): Result<Unit> = runSuspendCatching {
        check(currentState().capabilities?.customEqualizer == true) {
            "Наушники не сообщили о поддержке пользовательского эквалайзера"
        }
        val action = if (profile.eqId == 0) CustomEqAction.ADD else CustomEqAction.MODIFY
        if (action == CustomEqAction.ADD) {
            check(currentState().customEqProfiles.size < MAX_CUSTOM_EQ_PROFILES) {
                "Наушники уже хранят максимальное количество пользовательских профилей"
            }
        } else {
            ensure(currentState().customEqProfiles.any { it.eqId == profile.eqId }, FailureKind.REFRESH_REQUIRED) {
                "Профиль эквалайзера устарел; прочитайте список ещё раз"
            }
        }
        val normalized = profile.copy(selected = true)
        val response = sendTlCommand(
            TL_SET_CUSTOM_EQ,
            CustomEqCodec.encode(action, normalized),
        ).getOrThrow()
        val confirmedId = response.payload.getOrNull(1)?.toInt()?.and(0xFF)
            ?.takeIf { it != 0 } ?: normalized.eqId
        delay(CUSTOM_EQ_READBACK_DELAY_MS)
        queries.requestCustomEqualizers().getOrThrow()
        val confirmed = currentState().customEqProfiles.firstOrNull {
            (confirmedId == 0 || it.eqId == confirmedId) && it.name == normalized.name
        }
        check(
            confirmed?.selected == true &&
                confirmed.gains == normalized.gains &&
                confirmed.frequencies == normalized.frequencies
        ) {
            "Наушники подтвердили эквалайзер, но повторное чтение не совпало"
        }
        // The headset then reports a preset value outside the known range (no preset).
        sendTlCommand(TL_GET_EQ_PRESET, byteArrayOf())
            .onFailure { appLog.info("Sound profile read-back after custom EQ failed: ${it.message}") }
    }

    suspend fun deleteCustomEqualizer(profile: CustomEqProfile): Result<Unit> = runSuspendCatching {
        val current = currentState().customEqProfiles.firstOrNull { it.eqId == profile.eqId }
            ?: error("Профиль эквалайзера уже отсутствует")
        sendTlCommand(
            TL_SET_CUSTOM_EQ,
            CustomEqCodec.encode(CustomEqAction.DELETE, current),
        ).getOrThrow()
        delay(CUSTOM_EQ_READBACK_DELAY_MS)
        queries.requestCustomEqualizers().getOrThrow()
        check(currentState().customEqProfiles.none { it.eqId == current.eqId }) {
            "Наушники не подтвердили удаление профиля"
        }
    }

    suspend fun setPersonalizedNoise(action: PersonalizedNoiseAction): Result<Unit> =
        runSuspendCatching {
            check(currentState().capabilities?.personalizedNoiseCalibration == true) {
                "Наушники не сообщили о поддержке персонального шумоподавления"
            }
            if (action == PersonalizedNoiseAction.APPLY_EXISTING) {
                check(currentState().personalizedNoiseProfileExists == true) {
                    "Сохранённый профиль персонального шумоподавления не найден"
                }
            }
            sendTlCommand(
                TL_SET_PERSONALIZED_NOISE,
                byteArrayOf(action.rawValue.toByte()),
            ).getOrThrow()
            updateCurrentState { state ->
                when (action) {
                    PersonalizedNoiseAction.START_TEST -> state.copy(
                        personalizedNoiseCalibrating = true,
                        personalizedNoiseCalibrationResult = null,
                    )
                    PersonalizedNoiseAction.CANCEL_TEST ->
                        state.copy(personalizedNoiseCalibrating = false)
                    PersonalizedNoiseAction.APPLY_EXISTING -> state
                }
            }
        }

    suspend fun setTouchFunction(
        assignment: TouchAssignment,
        function: TouchFunction,
    ): Result<Unit> = runSuspendCatching {
        ensure(function in assignment.editableFunctions, FailureKind.UNSUPPORTED) {
            "Функция недоступна для жеста «${assignment.gestureLabel}»"
        }
        ensure(currentState().touchAssignments.any { it == assignment }, FailureKind.REFRESH_REQUIRED) {
            "Назначение устарело; прочитайте сенсорное управление ещё раз"
        }
        sendTlCommand(
            TL_SET_TOUCH_CONTROL,
            byteArrayOf(1) + assignment.encodeWith(function),
        ).getOrThrow()
        queries.requestTouchControls().getOrThrow()
        val confirmed = currentState().touchAssignments.firstOrNull {
            it.deviceType == assignment.deviceType &&
                it.button == assignment.button &&
                it.action == assignment.action
        }
        check(confirmed?.function == function.rawValue) {
            "Наушники подтвердили изменение, но сообщили: " +
                (confirmed?.functionLabel ?: "назначение отсутствует")
        }
    }

    suspend fun setAncMode(mode: AncMode): Result<Unit> = runSuspendCatching {
        val rawValue = if (mode == AncMode.NOISE_CANCELLATION) {
            currentState().ancStrength?.rawValue ?: AncStrength.MAX.rawValue
        } else {
            mode.rawValue
        }
        setTlNoiseControl(TL_ACTION_NOISE_REDUCTION, TL_ENABLED, rawValue)
        sendTlCommand(TL_GET_NOISE_CONTROL, TL_NOISE_CURRENT_QUERY).getOrThrow()
        check(currentState().ancMode == mode) {
            "Наушники подтвердили изменение ANC, но сообщили: " +
                (currentState().ancMode?.title ?: currentState().ancRawValue)
        }
    }

    suspend fun setAncStrength(strength: AncStrength): Result<Unit> = runSuspendCatching {
        ensure(currentState().ancRawValue != null, FailureKind.REFRESH_REQUIRED) {
            "Перед изменением интенсивности прочитайте настройки шумоподавления"
        }
        setTlNoiseControl(TL_ACTION_NOISE_REDUCTION, TL_ENABLED, strength.rawValue)
        sendTlCommand(TL_GET_NOISE_CONTROL, TL_NOISE_CURRENT_QUERY).getOrThrow()
        check(currentState().ancStrength == strength) {
            "Наушники подтвердили интенсивность ANC, но сообщили значение " +
                currentState().ancRawValue
        }
    }

    suspend fun setAncCycle(cycle: AncCycle): Result<Unit> = runSuspendCatching {
        val type = currentState().ancCycleType
            ?: fail(FailureKind.REFRESH_REQUIRED, "Перед изменением прочитайте цикл удержания")
        val writeResult = sendTlNoiseControl(
            action = TL_ACTION_NOISE_CYCLE,
            type = type,
            value = cycle.rawValue,
            acceptedStatuses = ANC_CYCLE_PROVISIONAL_STATUSES,
        )
        // Air 5 Pro applies this setting but can return status 1. Accept the
        // operation only after an exact read-back.
        var readError: Throwable? = null
        repeat(ANC_CYCLE_READBACK_ATTEMPTS) { attempt ->
            delay(ANC_CYCLE_READBACK_DELAY_MS * (attempt + 1))
            val readResult = sendTlCommand(TL_GET_NOISE_CONTROL, TL_NOISE_CYCLE_QUERY)
            readError = readResult.exceptionOrNull()
            if (readResult.isSuccess && currentState().ancCycle == cycle) {
                if (writeResult.isFailure) {
                    appLog.info("ANC cycle confirmed by read-back despite non-zero write status")
                }
                return@runSuspendCatching
            }
        }
        throw writeResult.exceptionOrNull()
            ?: readError
            ?: IllegalStateException(
                "Наушники сообщили цикл ANC ${currentState().ancCycleRawValue}",
            )
    }

    suspend fun setEqPreset(preset: EqPreset): Result<Unit> = runSuspendCatching {
        sendTlCommand(TL_SET_EQ_PRESET, byteArrayOf(preset.rawValue.toByte())).getOrThrow()
        sendTlCommand(TL_GET_EQ_PRESET, byteArrayOf()).getOrThrow()
        check(currentState().eqPresetRawValue == preset.rawValue) {
            "Наушники подтвердили изменение эквалайзера, но сообщили профиль " +
                currentState().eqPresetRawValue
        }
    }

    private suspend fun awaitMultiConnectConfirmation(command: MultiConnectCommand) {
        var readError: Throwable? = null
        repeat(MULTI_CONNECT_READBACK_ATTEMPTS) { attempt ->
            delay(MULTI_CONNECT_READBACK_DELAY_MS * (attempt + 1))
            val readResult = queries.requestMultiConnect()
            readError = readResult.exceptionOrNull()
            if (
                readResult.isSuccess &&
                MultiConnectPolicy.isConfirmed(command, currentState().multiConnectDevices)
            ) {
                return
            }
        }
        throw readError ?: IllegalStateException(
            "Наушники не подтвердили действие «${command.action.title.lowercase()}»",
        )
    }

    private fun updateCurrentState(transform: (TlHeadsetState) -> TlHeadsetState) {
        updateState(transform)
    }

    private suspend fun setTlNoiseControl(action: Int, type: Int, value: Int) {
        sendTlNoiseControl(action, type, value).getOrThrow()
    }

    private suspend fun sendTlNoiseControl(
        action: Int,
        type: Int,
        value: Int,
        acceptedStatuses: Set<Int> = SUCCESS_STATUS_ONLY,
    ): Result<TlPacket> =
        sendTlCommand(
            command = TL_SET_NOISE_REDUCTION,
            payload = byteArrayOf(action.toByte(), type.toByte(), value.toByte()),
            acceptedStatuses = acceptedStatuses,
        )

    private suspend fun sendTlCommand(
        command: Int,
        payload: ByteArray,
        acceptedStatuses: Set<Int> = SUCCESS_STATUS_ONLY,
    ): Result<TlPacket> =
        commands.tl(command, payload, acceptedStatuses = acceptedStatuses)

    private companion object {
        const val TL_GET_NOISE_CONTROL = 0x010C
        const val TL_GET_EQ_PRESET = 0x010F
        const val TL_SET_NOISE_REDUCTION = 0x0404
        const val TL_SET_FEATURE_SWITCH = 0x0403
        const val TL_SET_TOUCH_CONTROL = 0x0401
        const val TL_SET_EQ_PRESET = 0x0406
        const val TL_SET_DYNAMIC_BASS = 0x041B
        const val TL_SET_SPATIAL_AUDIO_MODE = 0x041E
        const val TL_SET_MULTI_CONNECT = 0x040B
        const val TL_SET_PERSONALIZED_NOISE = 0x0412
        const val TL_SET_CUSTOM_EQ = 0x0418
        const val TL_ACTION_NOISE_REDUCTION = 1
        const val TL_ACTION_NOISE_CYCLE = 2
        const val TL_ENABLED = 1
        const val ANC_CYCLE_READBACK_DELAY_MS = 400L
        const val ANC_CYCLE_READBACK_ATTEMPTS = 3
        const val MULTI_CONNECT_READBACK_DELAY_MS = 300L
        const val MULTI_CONNECT_READBACK_ATTEMPTS = 3
        const val CUSTOM_EQ_READBACK_DELAY_MS = 300L
        const val MAX_CUSTOM_EQ_PROFILES = 3
        val SUCCESS_STATUS_ONLY = setOf(0)
        val ANC_CYCLE_PROVISIONAL_STATUSES = setOf(0, 1)
        val TL_NOISE_CYCLE_QUERY =
            byteArrayOf(TL_ACTION_NOISE_CYCLE.toByte(), TL_ENABLED.toByte())
        val TL_NOISE_CURRENT_QUERY =
            byteArrayOf(TL_ACTION_NOISE_REDUCTION.toByte(), TL_ENABLED.toByte())
    }
}
