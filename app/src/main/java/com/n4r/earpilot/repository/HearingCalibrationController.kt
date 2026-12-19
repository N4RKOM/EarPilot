package com.n4r.earpilot.repository

import android.content.Context
import android.net.Uri
import com.n4r.earpilot.diagnostics.HearingAudioFilePlayer
import com.n4r.earpilot.diagnostics.HearingPreviewPlaybackState
import com.n4r.earpilot.diagnostics.HearingPreviewPlayer
import com.n4r.earpilot.protocol.EarCanalScanCodec
import com.n4r.earpilot.protocol.HearingCalibrationEngine
import com.n4r.earpilot.protocol.HearingCalibrationStage
import com.n4r.earpilot.protocol.HearingCalibrationState
import com.n4r.earpilot.protocol.HearingPreviewMode
import com.n4r.earpilot.protocol.HearingProfile
import com.n4r.earpilot.protocol.HearingProfileCodec
import com.n4r.earpilot.protocol.HearingProfileLibrary
import com.n4r.earpilot.protocol.HearingThreshold
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.TlPacket
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.util.AppLog
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.ensure
import com.n4r.earpilot.util.runSuspendCatching
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class HearingCalibrationController(
    context: Context,
    private val scope: CoroutineScope,
    private val appLog: AppLog,
    private val preferences: DiagnosticPreferences,
    private val currentAddress: () -> String?,
    private val protocolFamily: () -> ProtocolFamily,
    private val transportState: () -> TransportState,
    private val tlState: () -> TlHeadsetState,
    private val sendTlCommand: suspend (command: Int, payload: ByteArray) -> Result<TlPacket>,
    private val ensureTlNotification: suspend (event: Int) -> Unit,
    private val requestTlFeatureSwitches: suspend () -> Result<Unit>,
) {
    private val engine = HearingCalibrationEngine()
    private val previewPlayer = HearingPreviewPlayer(context.applicationContext, currentAddress)
    private val audioFilePlayer = HearingAudioFilePlayer(context.applicationContext, currentAddress)
    private var activePreviewAudioUri: Uri? = null
    private var earScanTimeoutJob: Job? = null

    private val _calibration = MutableStateFlow(HearingCalibrationState())
    val calibration = _calibration.asStateFlow()

    private val _profiles = MutableStateFlow(loadProfileLibrary(currentAddress()))
    val profiles = _profiles.asStateFlow()
    private val _previewPlayback = MutableStateFlow(HearingPreviewPlaybackState())
    val previewPlayback = _previewPlayback.asStateFlow()
    private var previewProgressJob: Job? = null

    fun loadForDevice(address: String) {
        val library = loadProfileLibrary(address)
        _profiles.value = library
        _calibration.value = stateFromLibrary(library)
    }

    /** Picks up a library changed outside the controller, such as an imported backup. */
    fun reloadProfiles() {
        val library = loadProfileLibrary(currentAddress())
        _profiles.value = library
        val calibration = _calibration.value
        if (!calibration.active && calibration.previewMode == null) {
            _calibration.value = stateFromLibrary(library)
        }
    }

    fun forgetDevice() {
        _profiles.value = HearingProfileLibrary()
        _calibration.value = HearingCalibrationState()
    }

    fun resetSession() {
        stopPreviewAudio()
        earScanTimeoutJob?.cancel()
        earScanTimeoutJob = null
        _calibration.value = HearingCalibrationState()
    }

    suspend fun startCalibration(): Result<Unit> = runSuspendCatching {
        check(protocolFamily() == ProtocolFamily.TL_OPPO_V1) {
            "Нативный тест слуха доступен только для TL"
        }
        check(tlState().capabilities?.nativeHearingProfile == true) {
            "Наушники не сообщили поддержку нативного теста слуха"
        }
        if (_calibration.value.previewMode != null) {
            stopPreviewAudio()
            sendTlCommand(TL_PROCESS_HEARING_DETECTION, HearingProfileCodec.stopPreviewPayload())
                .getOrThrow()
        }
        ensureTlNotification(TL_EVENT_EAR_CANAL_SCAN)
        val uid = (System.currentTimeMillis() and 0x7FFF_FFFFL).toInt().coerceAtLeast(1)
        sendTlCommand(
            TL_SET_HEARING_DETECTION_ACTION,
            EarCanalScanCodec.startPayload(uid),
        ).getOrThrow()
        _calibration.value = engine.startEarCanalScan(uid)
        earScanTimeoutJob?.cancel()
        earScanTimeoutJob = scope.launch {
            delay(HEARING_EAR_SCAN_TIMEOUT_MS)
            if (_calibration.value.stage != HearingCalibrationStage.EAR_CANAL_SCAN) return@launch
            appLog.error("Ear-canal scan timed out; no result notification was received")
            // Leave the waiting stage instead of keeping the scan screen forever, and
            // ask the earbuds to stop the measurement signal.
            runSuspendCatching {
                sendTlCommand(
                    TL_SET_HEARING_DETECTION_ACTION,
                    EarCanalScanCodec.stopPayload(uid),
                ).getOrThrow()
            }.onFailure { appLog.error("Ear-canal scan stop after timeout failed: ${it.message}") }
            engine.cancel()
            _calibration.value = stateFromLibrary(_profiles.value).copy(earScanTimedOut = true)
        }
        appLog.info("Golden Sound stage 1/2 started: ear-canal scan, uid=$uid")
    }.onFailure {
        earScanTimeoutJob?.cancel()
        earScanTimeoutJob = null
        _calibration.value = engine.cancel()
        appLog.error("Ear-canal scan start failed: ${it.message}")
    }

    suspend fun continueCalibration(): Result<Unit> = runSuspendCatching {
        val state = _calibration.value
        check(state.stage == HearingCalibrationStage.EAR_CANAL_SCAN_COMPLETE) {
            "Сканирование ушного канала ещё не завершено"
        }
        val uid = state.earScanUid ?: error("Идентификатор сканирования отсутствует")
        sendTlCommand(
            TL_SET_HEARING_DETECTION_ACTION,
            EarCanalScanCodec.stopPayload(uid),
        ).getOrThrow()
        delay(HEARING_STAGE_TRANSITION_DELAY_MS)
        sendTlCommand(
            TL_SET_HEARING_DETECTION_ACTION,
            byteArrayOf(HEARING_ACTION_DETECTION.toByte(), TL_ENABLED.toByte()),
        ).getOrThrow()
        _calibration.value = engine.startHearingTest()
        sendCurrentNode().getOrThrow()
        appLog.info("Golden Sound stage 2/2 started: 12-level hearing test")
    }

    suspend fun updateLevel(dbValue: Int): Result<Unit> = runSuspendCatching {
        check(_calibration.value.stage == HearingCalibrationStage.HEARING_TEST) {
            "Проверка слуха не запущена"
        }
        _calibration.value = engine.updateLevel(dbValue)
        sendCurrentNode().getOrThrow()
    }

    suspend fun confirmLevel(dbValue: Int): Result<Unit> = runSuspendCatching {
        check(_calibration.value.stage == HearingCalibrationStage.HEARING_TEST) {
            "Проверка слуха не запущена"
        }
        sendTlCommand(
            TL_PROCESS_HEARING_DETECTION,
            byteArrayOf(HEARING_ACTION_PAUSE.toByte()),
        ).getOrThrow()
        val next = engine.confirmLevel(dbValue)
        _calibration.value = next
        if (next.active) {
            delay(HEARING_NODE_DELAY_MS)
            sendCurrentNode().getOrThrow()
        } else {
            finishCalibration(next.thresholds).getOrThrow()
        }
    }

    suspend fun cancelCalibration(): Result<Unit> = runSuspendCatching {
        val state = _calibration.value
        earScanTimeoutJob?.cancel()
        earScanTimeoutJob = null
        when (state.stage) {
            HearingCalibrationStage.EAR_CANAL_SCAN,
            HearingCalibrationStage.EAR_CANAL_SCAN_COMPLETE,
            -> state.earScanUid?.let { uid ->
                sendTlCommand(
                    TL_SET_HEARING_DETECTION_ACTION,
                    EarCanalScanCodec.stopPayload(uid),
                ).getOrThrow()
            }

            HearingCalibrationStage.HEARING_TEST ->
                sendTlCommand(
                    TL_SET_HEARING_DETECTION_ACTION,
                    byteArrayOf(HEARING_ACTION_DETECTION.toByte(), 0),
                ).getOrThrow()

            else -> Unit
        }
        _calibration.value = engine.cancel()
        appLog.info("Golden Sound calibration cancelled")
    }

    suspend fun startPreview(
        mode: HearingPreviewMode,
        audioUri: Uri? = null,
        startPositionMs: Int = 0,
    ): Result<Unit> = runSuspendCatching {
        check(protocolFamily() == ProtocolFamily.TL_OPPO_V1) {
            "Предпрослушивание профиля доступно только для TL"
        }
        ensure(transportState() is TransportState.Ready, FailureKind.CONNECTION) { "Наушники не подключены" }
        check(tlState().capabilities?.nativeHearingProfile == true) {
            "Наушники не сообщили поддержку персонального слуха"
        }
        val calibration = _calibration.value
        check(!calibration.active) { "Сначала завершите тест слуха" }
        check(calibration.thresholds.size == HEARING_STAGE_COUNT) {
            "Сначала завершите полный тест слуха"
        }
        val knownWearStates = listOfNotNull(tlState().leftWear, tlState().rightWear)
        check(knownWearStates.isEmpty() || knownWearStates.any { it.inEar }) {
            "Вставьте хотя бы один наушник в ухо"
        }

        val keepExistingAudio = calibration.previewMode != null && activePreviewAudioUri == audioUri
        if (!keepExistingAudio) {
            stopPreviewAudio()
            _calibration.update { it.copy(previewMode = null) }
        }
        sendTlCommand(
            TL_PROCESS_HEARING_DETECTION,
            HearingProfileCodec.previewPayload(mode, calibration.thresholds),
        ).getOrThrow()
        try {
            val route = when {
                keepExistingAudio -> "existing Bluetooth route"
                audioUri == null -> previewPlayer.start()
                else -> audioFilePlayer.start(audioUri, startPositionMs)
            }
            activePreviewAudioUri = audioUri
            if (audioUri == null) {
                previewProgressJob?.cancel()
                previewProgressJob = null
                _previewPlayback.value = HearingPreviewPlaybackState()
            } else {
                startPreviewProgressUpdates()
            }
            _calibration.update { it.copy(previewMode = mode) }
            val source = if (audioUri == null) "generated" else "user-audio"
            appLog.info("Hearing profile audition started: ${mode.name}, source=$source, route=$route")
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                runCatching {
                    sendTlCommand(
                        TL_PROCESS_HEARING_DETECTION,
                        HearingProfileCodec.stopPreviewPayload(),
                    ).getOrThrow()
                }
            }
            throw cancelled
        } catch (error: Throwable) {
            runCatching {
                sendTlCommand(
                    TL_PROCESS_HEARING_DETECTION,
                    HearingProfileCodec.stopPreviewPayload(),
                ).getOrThrow()
            }
            throw error
        }
    }.onFailure {
        stopPreviewAudio()
        _calibration.update { it.copy(previewMode = null) }
        appLog.error("Hearing profile audition failed: ${it.message}")
    }

    suspend fun stopPreview(): Result<Unit> = runSuspendCatching {
        val wasPlaying = _calibration.value.previewMode != null
        stopPreviewAudio()
        _calibration.update { it.copy(previewMode = null) }
        if (
            wasPlaying &&
            transportState() is TransportState.Ready &&
            protocolFamily() == ProtocolFamily.TL_OPPO_V1
        ) {
            sendTlCommand(
                TL_PROCESS_HEARING_DETECTION,
                HearingProfileCodec.stopPreviewPayload(),
            ).getOrThrow()
        }
        if (wasPlaying) appLog.info("Hearing profile audition stopped")
    }.onFailure {
        appLog.error("Hearing profile audition stop failed: ${it.message}")
    }

    fun seekPreview(positionMs: Int): Result<Unit> = runCatching {
        ensure(activePreviewAudioUri != null, FailureKind.AUDIO) { "Пользовательский аудиофайл не воспроизводится" }
        _previewPlayback.value = audioFilePlayer.seekTo(positionMs)
    }

    private fun startPreviewProgressUpdates() {
        previewProgressJob?.cancel()
        previewProgressJob = scope.launch {
            while (true) {
                _previewPlayback.value = audioFilePlayer.playbackState()
                delay(PREVIEW_PROGRESS_INTERVAL_MS)
            }
        }
    }

    private fun stopPreviewAudio() {
        previewProgressJob?.cancel()
        previewProgressJob = null
        previewPlayer.stop()
        audioFilePlayer.stop()
        activePreviewAudioUri = null
        _previewPlayback.value = HearingPreviewPlaybackState()
    }

    suspend fun applyProfile(uid: Int): Result<Unit> = runSuspendCatching {
        val profile = _profiles.value.profiles.firstOrNull { it.uid == uid }
            ?: error("Профиль слуха не найден")
        sendTlCommand(
            TL_GET_HEARING_FILTER,
            HearingProfileCodec.filterPayload(profile),
        ).getOrThrow()
        sendTlCommand(
            TL_PROCESS_HEARING_DETECTION,
            HearingProfileCodec.applyPayload(profile),
        ).getOrThrow()
        val library = _profiles.value.copy(selectedUid = uid)
        persistProfileLibrary(library)
        _calibration.value = HearingCalibrationState(
            completedSteps = profile.thresholds.size,
            thresholds = profile.thresholds,
            profileApplied = true,
            profileUid = profile.uid,
            profileName = profile.name,
        )
        appLog.info("Saved hearing profile applied: ${profile.name}")
    }

    fun renameProfile(uid: Int, name: String): Result<Unit> = runCatching {
        val cleanName = name.trim()
        require(cleanName.isNotBlank()) { "Введите название профиля" }
        require(cleanName.length <= MAX_HEARING_PROFILE_NAME_LENGTH) {
            "Название профиля слишком длинное"
        }
        val current = _profiles.value
        check(current.profiles.any { it.uid == uid }) { "Профиль слуха не найден" }
        val library = current.copy(
            profiles = current.profiles.map { profile ->
                if (profile.uid == uid) profile.copy(name = cleanName) else profile
            },
        )
        persistProfileLibrary(library)
        if (_calibration.value.profileUid == uid) {
            _calibration.update { it.copy(profileName = cleanName) }
        }
        appLog.info("Hearing profile renamed locally: $cleanName")
    }

    fun deleteProfile(uid: Int): Result<Unit> = runCatching {
        val current = _profiles.value
        check(current.profiles.any { it.uid == uid }) { "Профиль слуха не найден" }
        val remaining = current.profiles.filterNot { it.uid == uid }
        val library = HearingProfileLibrary(
            profiles = remaining,
            selectedUid = current.selectedUid.takeIf { it != uid },
        )
        persistProfileLibrary(library)
        if (_calibration.value.profileUid == uid) {
            _calibration.value = stateFromLibrary(library)
        }
        appLog.info("Hearing profile removed from local library")
    }

    fun handleEarCanalScanNotification(packet: TlPacket) {
        if (packet.command != TL_NOTIFICATION) return
        val result = EarCanalScanCodec.parseNotification(packet.payload) ?: return
        val calibration = _calibration.value
        if (
            calibration.stage != HearingCalibrationStage.EAR_CANAL_SCAN ||
            result.data.isEmpty()
        ) {
            appLog.info(
                "Ignored ear-canal scan result for uid=${result.uid}, " +
                    "stage=${calibration.stage}, bytes=${result.data.size}",
            )
            return
        }
        earScanTimeoutJob?.cancel()
        earScanTimeoutJob = null
        _calibration.value = engine.completeEarCanalScan(result)
        val requestedUid = calibration.earScanUid
        if (requestedUid != result.uid) {
            appLog.info(
                "Golden Sound scan result uses headset uid=${result.uid}; requested uid=$requestedUid",
            )
        }
        appLog.info(
            "Golden Sound ear-canal scan completed: uid=${result.uid}, bytes=${result.data.size}",
        )
    }

    private suspend fun sendCurrentNode(): Result<Unit> = runSuspendCatching {
        val state = _calibration.value
        val ear = state.currentEar ?: error("Сторона теста слуха не определена")
        val frequency = state.currentFrequencyId ?: error("Частота теста слуха не определена")
        sendTlCommand(
            TL_PROCESS_HEARING_DETECTION,
            byteArrayOf(
                HEARING_ACTION_SWITCH_NODE.toByte(),
                1,
                ear.rawValue.toByte(),
                frequency.toByte(),
                state.currentDbValue.toByte(),
            ),
        ).getOrThrow()
    }

    private suspend fun finishCalibration(
        thresholds: List<HearingThreshold>,
    ): Result<Unit> = runSuspendCatching {
        check(thresholds.size == HEARING_STAGE_COUNT) {
            "Получены не все результаты теста слуха"
        }
        sendTlCommand(
            TL_SET_HEARING_DETECTION_ACTION,
            byteArrayOf(HEARING_ACTION_DETECTION.toByte(), 0),
        ).getOrThrow()
        val uid = (System.currentTimeMillis() and 0x7FFF_FFFFL).toInt().coerceAtLeast(1)
        val profileName = "RLME ${
            SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        }"
        val profile = HearingProfile(
            uid = uid,
            name = profileName,
            createdAtMillis = System.currentTimeMillis(),
            thresholds = thresholds,
        )
        // Keep the measured thresholds even if applying them fails: the saved profile
        // can then be applied later instead of repeating the whole 12-step test.
        saveProfile(profile, selected = false)
        _calibration.value = _calibration.value.copy(
            active = false,
            profileApplied = false,
            profileUid = uid,
            profileName = profileName,
        )
        sendTlCommand(
            TL_GET_HEARING_FILTER,
            HearingProfileCodec.filterPayload(profile),
        ).getOrThrow()
        sendTlCommand(
            TL_PROCESS_HEARING_DETECTION,
            HearingProfileCodec.applyPayload(profile),
        ).getOrThrow()
        _calibration.value = _calibration.value.copy(profileApplied = true)
        saveProfile(profile, selected = true)
        requestTlFeatureSwitches().getOrThrow()
        appLog.info("Native hearing profile applied: $profileName")
    }

    private fun saveProfile(profile: HearingProfile, selected: Boolean) {
        val withoutSameUid = _profiles.value.profiles.filterNot { it.uid == profile.uid }
        val profiles = (listOf(profile) + withoutSameUid)
            .sortedByDescending(HearingProfile::createdAtMillis)
            .take(MAX_HEARING_PROFILES)
        persistProfileLibrary(
            HearingProfileLibrary(
                profiles = profiles,
                selectedUid = if (selected) profile.uid else _profiles.value.selectedUid,
            ),
        )
    }

    private fun persistProfileLibrary(library: HearingProfileLibrary) {
        val address = currentAddress() ?: return
        preferences.saveHearingProfileLibrary(address, library)
        _profiles.value = library
    }

    private fun loadProfileLibrary(address: String?): HearingProfileLibrary =
        preferences.loadHearingProfileLibrary(address)

    private fun stateFromLibrary(library: HearingProfileLibrary): HearingCalibrationState {
        val profile =
            library.selectedProfile ?: library.profiles.firstOrNull()
            ?: return HearingCalibrationState()
        return HearingCalibrationState(
            completedSteps = profile.thresholds.size,
            thresholds = profile.thresholds,
            profileApplied = library.selectedUid == profile.uid,
            profileUid = profile.uid,
            profileName = profile.name,
        )
    }

    private companion object {
        const val TL_GET_HEARING_FILTER = 0x0116
        const val TL_SET_HEARING_DETECTION_ACTION = 0x040D
        const val TL_PROCESS_HEARING_DETECTION = 0x040E
        const val TL_NOTIFICATION = 0x0204
        const val TL_ENABLED = 1
        const val HEARING_ACTION_DETECTION = 2
        const val HEARING_ACTION_SWITCH_NODE = 3
        const val HEARING_ACTION_PAUSE = 4
        const val HEARING_STAGE_COUNT = 12
        const val PREVIEW_PROGRESS_INTERVAL_MS = 200L
        const val HEARING_NODE_DELAY_MS = 700L
        const val HEARING_STAGE_TRANSITION_DELAY_MS = 50L
        const val HEARING_EAR_SCAN_TIMEOUT_MS = 20_000L
        const val TL_EVENT_EAR_CANAL_SCAN = EarCanalScanCodec.NOTIFICATION_EVENT
        const val MAX_HEARING_PROFILE_NAME_LENGTH = 48
    }
}

/** Upper bound of the local hearing profile library, shared with backup import. */
internal const val MAX_HEARING_PROFILES = 10
