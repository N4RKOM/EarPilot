package com.n4r.earpilot.viewmodel

import androidx.annotation.StringRes
import com.n4r.earpilot.R
import com.n4r.earpilot.protocol.AncCycle
import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.AncStrength
import com.n4r.earpilot.protocol.CustomEqProfile
import com.n4r.earpilot.protocol.EqPreset
import com.n4r.earpilot.protocol.FeatureSwitch
import com.n4r.earpilot.protocol.HearingPreviewMode
import com.n4r.earpilot.protocol.MultiConnectAction
import com.n4r.earpilot.protocol.MultiConnectDevice
import com.n4r.earpilot.protocol.PersonalizedNoiseAction
import com.n4r.earpilot.protocol.SpatialAudioMode
import com.n4r.earpilot.protocol.TouchAssignment
import com.n4r.earpilot.protocol.TouchFunction
import com.n4r.earpilot.protocol.WmNoiseMode
import com.n4r.earpilot.repository.DiagnosticRepository
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.transport.TransportMode
import com.n4r.earpilot.transport.TransportState
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal sealed interface ProtocolSetupState {
    data object Idle : ProtocolSetupState
    data object Detecting : ProtocolSetupState
    data class Ready(val family: ProtocolFamily) : ProtocolSetupState
    data class Failed(val message: UiMessage) : ProtocolSetupState
}

/** What a page reads when it opens; see [MainViewModelCommands.loadQuietly]. */
internal enum class PageData { TOUCH_CONTROLS, FEATURE_SWITCHES, MULTI_CONNECT, DYNAMIC_BASS, CUSTOM_EQ, USE_TIME, OVERVIEW }

internal class MainViewModelCommands(
    private val repository: DiagnosticRepository,
    private val scope: CoroutineScope,
) {
    private val _messages = MutableSharedFlow<UiMessage>()
    val messages = _messages.asSharedFlow()

    private val _commandBusy = MutableStateFlow(false)
    val commandBusy = _commandBusy.asStateFlow()
    private val _protocolSetup = MutableStateFlow<ProtocolSetupState>(ProtocolSetupState.Idle)
    val protocolSetup = _protocolSetup.asStateFlow()
    private var separateFindRequested = false

    fun refreshDevices() = report(repository.refreshBondedDevices())

    fun startFastPairScan() = report(repository.startFastPairScan())

    fun selectMode(mode: TransportMode) = runConnectionAction {
        repository.selectMode(mode)
        Result.success(Unit)
    }

    fun connect(address: String) = runConnectionAction { repository.connect(address) }

    fun disconnect() = runConnectionAction { repository.disconnect() }

    fun reconnectNow() = runConnectionAction(repository::reconnectNow)

    fun enableNotifications(service: UUID, characteristic: UUID) =
        runConnectionAction { repository.enableNotifications(service, characteristic) }

    fun requestBattery() =
        runTypedCommand(R.string.message_battery_updated) { repository.requestTlBattery() }

    fun requestNoiseControl() =
        runTypedCommand(R.string.message_noise_control_updated) { repository.requestTlNoiseControl() }

    fun requestTouchControls() =
        runTypedCommand(R.string.message_touch_controls_updated) { repository.requestTlTouchControls() }

    fun requestFeatureSwitches() =
        runTypedCommand(R.string.message_features_updated) { repository.requestTlFeatureSwitches() }

    fun requestHeadsetOverview() =
        runTypedCommand(R.string.message_device_overview_updated) { repository.requestTlOverview() }

    fun requestAll() =
        runTypedCommand(R.string.message_all_settings_updated) { repository.syncKnownProtocol() }

    fun confirmAndProbeTl() =
        runTypedCommand(R.string.message_tl_ready) {
            repository.confirmAndProbeTlProtocol()
        }

    fun confirmAndAuthenticateWm() =
        runTypedCommand(R.string.message_wm_ready) {
            repository.confirmAndAuthenticateWm()
        }

    fun requestAirohaOverview() =
        runTypedCommand(R.string.message_diagnostic_data_updated) { repository.requestAirohaOverview() }

    fun setAirohaGameMode(enabled: Boolean) =
        runTypedCommand(R.string.message_game_mode_updated) {
            repository.setAirohaGameMode(enabled)
        }

    fun setWmNoiseMode(mode: WmNoiseMode) =
        runTypedCommand(R.string.message_noise_mode_updated) { repository.setWmNoiseMode(mode) }

    fun setWmGameMode(enabled: Boolean) =
        runTypedCommand(R.string.message_game_mode_updated) {
            repository.setWmGameMode(enabled)
        }

    fun requestDynamicBass() =
        runTypedCommand(R.string.message_dynamic_bass_updated) { repository.requestTlDynamicBass() }

    fun requestMultiConnect() =
        runTypedCommand(R.string.message_multi_connect_updated) { repository.requestTlMultiConnect() }

    fun requestCustomEqualizers() =
        runTypedCommand(R.string.message_custom_eq_updated) {
            repository.requestTlCustomEqualizers()
        }

    fun requestPersonalizedNoiseProfile() =
        runTypedCommand(R.string.message_personalized_noise_updated) {
            repository.requestTlPersonalizedNoiseProfile()
        }

    fun requestUseTime() =
        runTypedCommand(R.string.message_usage_updated) { repository.requestTlUseTime() }

    fun requestExtendedDiagnostics() =
        runTypedCommand(R.string.message_device_state_updated) {
            repository.requestTlExtendedDiagnostics()
        }

    fun runHardwareDiagnostic(featureId: Int) =
        runTypedCommand(R.string.message_diagnostic_passed) {
            repository.runTlHardwareDiagnostic(featureId)
        }

    fun setAncMode(mode: AncMode) =
        runTypedCommand(R.string.message_anc_mode_updated) { repository.setTlAncMode(mode) }

    fun setAncStrength(strength: AncStrength) =
        runTypedCommand(R.string.message_anc_strength_updated) {
            repository.setTlAncStrength(strength)
        }

    fun setAncCycle(cycle: AncCycle) =
        runTypedCommand(R.string.message_anc_cycle_updated) {
            repository.setTlAncCycle(cycle)
        }

    fun setEqPreset(preset: EqPreset) =
        runTypedCommand(R.string.message_sound_profile_updated) {
            repository.setTlEqPreset(preset)
        }

    fun setFeatureSwitch(feature: FeatureSwitch, enabled: Boolean) =
        runTypedCommand(R.string.message_feature_updated) {
            repository.setTlFeatureSwitch(feature, enabled)
        }

    fun setTouchFunction(assignment: TouchAssignment, function: TouchFunction) =
        runTypedCommand(R.string.message_touch_assignment_updated) {
            repository.setTlTouchFunction(assignment, function)
        }

    fun setDynamicBassLevel(value: Int, type: Int? = null) =
        runTypedCommand(R.string.message_dynamic_bass_level_updated) {
            repository.setTlDynamicBassLevel(value, type)
        }

    fun setSpatialAudioMode(mode: SpatialAudioMode) =
        runTypedCommand(R.string.message_spatial_audio_updated) {
            repository.setTlSpatialAudioMode(mode)
        }

    fun setMultiConnect(device: MultiConnectDevice, action: MultiConnectAction) =
        runTypedCommand(R.string.message_multi_connect_changed) {
            repository.setTlMultiConnect(device, action)
        }

    fun setFindMode(enabled: Boolean) = runTypedCommand(
        if (enabled) R.string.message_find_started else R.string.message_find_stopped,
    ) {
        repository.setTlFindMode(enabled)
    }

    fun startHardwareFindAfterSeparateFind() {
        separateFindRequested = false
        runTypedCommand(R.string.message_find_started) {
            repository.startTlFindModeAfterSeparateFind()
        }
    }

    fun startSeparateFind(onPrepared: () -> Unit) {
        if (_commandBusy.value) return
        separateFindRequested = true
        scope.launch {
            _commandBusy.value = true
            try {
                val result = repository.runSerializedCommand(repository::prepareTlSeparateFind)
                report(result)
                if (result.isSuccess && separateFindRequested) {
                    onPrepared()
                } else {
                    report(
                        repository.runSerializedCommand(
                            repository::restoreTlSeparateFindWearDetection,
                        ),
                    )
                }
            } finally {
                _commandBusy.value = false
            }
        }
    }

    fun finishSeparateFind() {
        separateFindRequested = false
        restoreInterruptedSeparateFind()
    }

    fun restoreInterruptedSeparateFind() {
        scope.launch {
            val result = repository.runSerializedCommand(
                repository::restoreTlSeparateFindWearDetection,
            )
            report(result)
        }
    }

    fun recoverInterruptedFindSessions() {
        separateFindRequested = false
        scope.launch {
            report(
                repository.runSerializedCommand(
                    repository::recoverInterruptedFindSessions,
                ),
            )
        }
    }

    fun stopFindSessions() {
        separateFindRequested = false
        scope.launch {
            report(repository.runSerializedCommand(repository::stopTlFindSessions))
        }
    }

    fun setEarFitTest(enabled: Boolean) =
        runTypedCommand(
            if (enabled) R.string.message_ear_fit_started else R.string.message_ear_fit_stopped,
        ) {
            repository.setTlEarFitTest(enabled)
        }

    fun stopEarFitTestSilently() {
        scope.launch { repository.setTlEarFitTest(false) }
    }

    fun saveCustomEqualizer(profile: CustomEqProfile) =
        runTypedCommand(R.string.message_custom_eq_saved) {
            repository.saveTlCustomEqualizer(profile)
        }

    fun deleteCustomEqualizer(profile: CustomEqProfile) =
        runTypedCommand(R.string.message_custom_eq_deleted) {
            repository.deleteTlCustomEqualizer(profile)
        }

    fun setPersonalizedNoise(action: PersonalizedNoiseAction) =
        runTypedCommand(
            when (action) {
                PersonalizedNoiseAction.START_TEST -> R.string.message_personalized_noise_started
                PersonalizedNoiseAction.APPLY_EXISTING -> R.string.message_personalized_noise_applied
                PersonalizedNoiseAction.CANCEL_TEST -> R.string.message_calibration_cancelled
            },
        ) {
            repository.setTlPersonalizedNoise(action)
        }

    fun startNativeHearingCalibration() =
        runTypedCommand(R.string.message_hearing_scan_started) {
            repository.startNativeHearingCalibration()
        }

    fun continueNativeHearingCalibration() =
        runTypedCommand(R.string.message_hearing_test_started) {
            repository.continueNativeHearingCalibration()
        }

    fun previewNativeHearingLevel(dbValue: Int) {
        scope.launch {
            repository.updateNativeHearingLevel(dbValue).onFailure {
                _messages.emit(
                    userErrorMessage(
                        it,
                        R.string.message_error_hearing_level,
                    ),
                )
            }
        }
    }

    fun confirmNativeHearingLevel(dbValue: Int) =
        runTypedCommand(R.string.message_hearing_level_saved) {
            repository.confirmNativeHearingLevel(dbValue)
        }

    fun cancelNativeHearingCalibration() =
        runTypedCommand(R.string.message_hearing_test_stopped) {
            repository.cancelNativeHearingCalibration()
        }

    fun startHearingPreview(
        mode: HearingPreviewMode,
        audioUri: android.net.Uri? = null,
        startPositionMs: Int = 0,
    ) =
        runTypedCommand(R.string.message_hearing_preview_started) {
            repository.startHearingPreview(mode, audioUri, startPositionMs)
        }

    fun stopHearingPreview() =
        runTypedCommand(R.string.message_hearing_preview_stopped) {
            repository.stopHearingPreview()
        }

    fun stopHearingPreviewSilently() {
        scope.launch { repository.stopHearingPreview() }
    }

    fun seekHearingPreview(positionMs: Int) {
        repository.seekHearingPreview(positionMs)
    }

    fun applyHearingProfile(uid: Int) =
        runTypedCommand(R.string.message_hearing_profile_applied) {
            repository.applyHearingProfile(uid)
        }

    fun renameHearingProfile(uid: Int, name: String) =
        runTypedCommand(R.string.message_profile_renamed) {
            repository.renameHearingProfile(uid, name)
        }

    fun deleteHearingProfile(uid: Int) =
        runTypedCommand(R.string.message_profile_deleted) {
            repository.deleteHearingProfile(uid)
        }

    fun clearLogs() = repository.clearLogs()

    fun clearBatteryHistory() {
        repository.clearBatteryHistory()
        scope.launch { _messages.emit(uiMessage(R.string.message_battery_history_cleared)) }
    }

    fun exportLogs(): String = repository.exportLogs()

    fun forgetRememberedDevice() = runConnectionAction {
        repository.forgetRememberedDevice()
        Result.success(Unit)
    }

    fun setAutoReconnect(enabled: Boolean) = repository.setAutoReconnect(enabled)

    fun setShowRawLogs(enabled: Boolean) = repository.setShowRawLogs(enabled)

    /** Settings backup file actions; a damaged file gets its own message. */
    fun runBackupAction(
        @StringRes successMessage: Int,
        action: suspend () -> Result<*>,
    ) {
        scope.launch {
            val result = action()
            val error = result.exceptionOrNull()
            when {
                error == null -> _messages.emit(uiMessage(successMessage))
                error is IllegalArgumentException -> _messages.emit(uiMessage(R.string.message_backup_invalid))
                else -> _messages.emit(userErrorMessage(error))
            }
        }
    }

    fun report(result: Result<*>) {
        result.exceptionOrNull()?.let { error ->
            scope.launch {
                _messages.emit(userErrorMessage(error))
            }
        }
    }

    fun runConnectionAction(command: suspend () -> Result<*>) {
        scope.launch {
            report(repository.runSerializedCommand(command))
        }
    }

    suspend fun prepareConnectedHeadset(): Boolean {
        if (_commandBusy.value) return false
        val hadCachedTlCapabilities =
            repository.protocolFamily.value == ProtocolFamily.TL_OPPO_V1 &&
                repository.tlState.value.capabilities != null
        _protocolSetup.value = ProtocolSetupState.Detecting
        _commandBusy.value = true
        try {
            delay(CONNECTION_SETTLE_DELAY_MS)
            val result = repository.runSerializedCommand(repository::detectAndSyncProtocol)
            val detectedFamily = repository.protocolFamily.value
            if (detectedFamily != ProtocolFamily.UNKNOWN) {
                _protocolSetup.value = ProtocolSetupState.Ready(detectedFamily)
            } else {
                _protocolSetup.value = ProtocolSetupState.Failed(
                    userErrorMessage(
                        result.exceptionOrNull(),
                        R.string.message_error_protocol_setup,
                    ),
                )
            }
            if (detectedFamily == ProtocolFamily.TL_OPPO_V1) {
                report(
                    repository.runSerializedCommand(
                        repository::restoreTlSeparateFindWearDetection,
                    ),
                )
                if (hadCachedTlCapabilities) refreshTlSessionMetadataInBackground()
            }
            result.exceptionOrNull()?.let { error ->
                if (repository.state.value is TransportState.Ready) {
                    _messages.emit(
                        if (detectedFamily == ProtocolFamily.UNKNOWN) {
                            userErrorMessage(
                                error,
                                R.string.message_error_protocol_setup,
                            )
                        } else {
                            uiMessage(R.string.message_error_partial_settings)
                        },
                    )
                }
            }
            return detectedFamily != ProtocolFamily.UNKNOWN
        } finally {
            _commandBusy.value = false
        }
    }

    private fun refreshTlSessionMetadataInBackground() {
        scope.launch {
            delay(SESSION_METADATA_REFRESH_DELAY_MS)
            if (
                repository.state.value is TransportState.Ready &&
                repository.protocolFamily.value == ProtocolFamily.TL_OPPO_V1
            ) {
                repository.runSerializedCommand(repository::refreshTlSessionMetadata)
            }
        }
    }

    fun retryProtocolSetup() {
        scope.launch { prepareConnectedHeadset() }
    }

    fun resetProtocolSetup() {
        if (_protocolSetup.value !is ProtocolSetupState.Idle) {
            _protocolSetup.value = ProtocolSetupState.Idle
        }
    }

    /**
     * Reads data an opened page shows. The page itself is the confirmation, so there is no
     * success message; errors are still reported. Unlike [runTypedCommand] it waits for a
     * running command instead of being dropped, so the page always gets its data.
     */
    fun loadQuietly(data: PageData): Job = scope.launch {
        val result = repository.runSerializedCommand {
            when (data) {
                PageData.TOUCH_CONTROLS -> repository.requestTlTouchControls()
                PageData.FEATURE_SWITCHES -> repository.requestTlFeatureSwitches()
                PageData.MULTI_CONNECT -> repository.requestTlMultiConnect()
                PageData.DYNAMIC_BASS -> repository.requestTlDynamicBass()
                PageData.CUSTOM_EQ -> repository.requestTlCustomEqualizers()
                PageData.USE_TIME -> repository.requestTlUseTime()
                PageData.OVERVIEW -> repository.requestTlOverview()
            }
        }
        report(result)
    }

    private fun runTypedCommand(
        @StringRes successMessage: Int,
        command: suspend () -> Result<*>,
    ) {
        scope.launch {
            if (_commandBusy.value) return@launch
            _commandBusy.value = true
            try {
                val result = repository.runSerializedCommand(command)
                report(result)
                if (result.isSuccess) _messages.emit(uiMessage(successMessage))
            } finally {
                _commandBusy.value = false
            }
        }
    }

    private companion object {
        const val CONNECTION_SETTLE_DELAY_MS = 250L
        const val SESSION_METADATA_REFRESH_DELAY_MS = 10_000L
    }
}
