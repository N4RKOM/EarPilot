package com.n4r.earpilot.viewmodel

import android.net.Uri
import com.n4r.earpilot.R
import com.n4r.earpilot.backup.SettingsBackupManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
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
import com.n4r.earpilot.artwork.ArtworkDownloadPreferences
import com.n4r.earpilot.artwork.HeadsetColorStore
import com.n4r.earpilot.artwork.HeadsetArtworkRepository
import com.n4r.earpilot.repository.DiagnosticRepository
import com.n4r.earpilot.transport.TransportMode
import com.n4r.earpilot.transport.TransportState
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
    val repository: DiagnosticRepository,
    private val artworkRepository: HeadsetArtworkRepository,
    private val artworkDownloadPreferences: ArtworkDownloadPreferences,
    private val colorStore: HeadsetColorStore,
    private val settingsBackup: SettingsBackupManager,
) : ViewModel() {
    val devices = repository.devices
    val fastPairDevices = repository.fastPairDevices
    val fastPairScanning = repository.fastPairScanning
    val fastPairScanFailure = repository.fastPairScanFailure
    val mode = repository.mode
    val connection = repository.state
    val tlState = repository.tlState
    val wmState = repository.wmState
    val airohaState = repository.airohaState
    val protocolFamily = repository.protocolFamily
    val hearingCalibration = repository.hearingCalibration
    val hearingProfiles = repository.hearingProfiles
    val hearingPreviewPlayback = repository.hearingPreviewPlayback
    val firstConnectedAt = repository.firstConnectedAt
    val logs = repository.logs
    val rememberedDeviceAddress = repository.rememberedDeviceAddress
    val autoReconnect = repository.autoReconnect
    val restoringRememberedHeadset = repository.restoringRememberedHeadset
    val showRawLogs = repository.showRawLogs
    val batteryHistory = repository.batteryHistory
    val artworkDownloadsEnabled = artworkDownloadPreferences.enabled
    val artworkPromptAnswered = artworkDownloadPreferences.promptAnswered
    val artworkTransfer = artworkRepository.transfer
    private val commands = MainViewModelCommands(repository, viewModelScope)
    val messages = commands.messages
    val commandBusy = commands.commandBusy
    internal val protocolSetup = commands.protocolSetup
    private var initialized = false

    init {
        viewModelScope.launch {
            combine(
                repository.devices,
                repository.rememberedDeviceAddress,
                artworkDownloadPreferences.enabled,
                colorStore.colors,
            ) { devices, address, downloadEnabled, colors ->
                val name = if (downloadEnabled) {
                    devices.firstOrNull { it.address.equals(address, ignoreCase = true) }?.name
                } else {
                    null
                }
                name to address?.let { colors[it.uppercase()] }
            }.distinctUntilChanged().collectLatest { (deviceName, colorId) ->
                if (!deviceName.isNullOrBlank()) artworkRepository.ensureArtwork(deviceName, colorId = colorId)
            }
        }
        // The headset's own colour report, attributed to the headset it is connected to.
        viewModelScope.launch {
            combine(repository.state, repository.tlState) { state, tl ->
                (state as? TransportState.Ready)?.address to tl.colorId
            }.distinctUntilChanged().collect { (address, colorId) ->
                if (address != null && colorId != null) colorStore.put(address, colorId)
            }
        }
        // Before the first connection the colour is only known from the Fast Pair advertisement.
        viewModelScope.launch {
            combine(repository.fastPairDevices, repository.devices) { found, bonded ->
                found.mapNotNull { result ->
                    val colorId = result.advertisement.colorId ?: return@mapNotNull null
                    result.address.takeIf { address -> bonded.any { it.address.equals(address, ignoreCase = true) } }
                        ?.let { it to colorId }
                }
            }.collect { colors -> colors.forEach { (address, colorId) -> colorStore.putIfAbsent(address, colorId) } }
        }
        viewModelScope.launch {
            repository.state.collectLatest { state ->
                if (state is TransportState.Ready) {
                    if (commands.prepareConnectedHeadset()) {
                        commands.recoverInterruptedFindSessions()
                    }
                } else {
                    commands.resetProtocolSetup()
                }
            }
        }
    }

    fun initialize() {
        if (initialized) return
        initialized = true
        viewModelScope.launch {
            commands.report(repository.refreshBondedDevices())
            val result = repository.runSerializedCommand {
                if (repository.mode.value != TransportMode.STANDARD_SPP) {
                    repository.selectMode(TransportMode.STANDARD_SPP)
                }
                Result.success(Unit)
            }
            commands.report(result)
            if (repository.rememberedDeviceAddress.value != null) {
                repository.beginAutomaticRecovery()
            }
        }
    }

    fun refreshDevices() = commands.refreshDevices()
    fun startFastPairScan() = commands.startFastPairScan()
    fun stopFastPairScan() = repository.stopFastPairScan()
    fun setArtworkDownloadsEnabled(enabled: Boolean) = artworkDownloadPreferences.setEnabled(enabled)
    fun markArtworkPromptAnswered() = artworkDownloadPreferences.markPromptAnswered()
    fun retryArtwork(deviceName: String) {
        val colorId = colorStore.colorFor(repository.rememberedDeviceAddress.value)
        viewModelScope.launch { artworkRepository.ensureArtwork(deviceName, force = true, colorId = colorId) }
    }
    fun selectMode(mode: TransportMode) = commands.selectMode(mode)
    fun connect(address: String) = commands.connect(address)
    fun disconnect() = commands.disconnect()
    fun reconnectNow() = commands.reconnectNow()
    fun enableNotifications(service: UUID, characteristic: UUID) =
        commands.enableNotifications(service, characteristic)
    fun requestBattery() = commands.requestBattery()
    fun requestNoiseControl() = commands.requestNoiseControl()
    fun requestTouchControls() = commands.requestTouchControls()
    fun requestFeatureSwitches() = commands.requestFeatureSwitches()
    fun requestHeadsetOverview() = commands.requestHeadsetOverview()
    fun requestAll() = commands.requestAll()
    internal fun loadQuietly(data: PageData) = commands.loadQuietly(data)
    fun confirmAndProbeTl() = commands.confirmAndProbeTl()
    fun confirmAndAuthenticateWm() = commands.confirmAndAuthenticateWm()
    fun retryProtocolSetup() = commands.retryProtocolSetup()
    fun requestAirohaOverview() = commands.requestAirohaOverview()
    fun setAirohaGameMode(enabled: Boolean) = commands.setAirohaGameMode(enabled)
    fun setWmNoiseMode(mode: WmNoiseMode) = commands.setWmNoiseMode(mode)
    fun setWmGameMode(enabled: Boolean) = commands.setWmGameMode(enabled)
    fun requestDynamicBass() = commands.requestDynamicBass()
    fun requestMultiConnect() = commands.requestMultiConnect()
    fun requestCustomEqualizers() = commands.requestCustomEqualizers()
    fun requestPersonalizedNoiseProfile() = commands.requestPersonalizedNoiseProfile()
    fun requestUseTime() = commands.requestUseTime()
    fun requestExtendedDiagnostics() = commands.requestExtendedDiagnostics()
    fun runHardwareDiagnostic(featureId: Int) = commands.runHardwareDiagnostic(featureId)
    fun loadHardwareDiagnosticsAt() = repository.loadHardwareDiagnosticsAt()
    fun loadHardwareDiagnosticResults() = repository.loadHardwareDiagnosticResults()
    fun saveHardwareDiagnosticResults(results: List<com.n4r.earpilot.protocol.HardwareDiagnosticResult>) =
        repository.saveHardwareDiagnosticResults(results)
    fun setAncMode(mode: AncMode) = commands.setAncMode(mode)
    fun setAncStrength(strength: AncStrength) = commands.setAncStrength(strength)
    fun setAncCycle(cycle: AncCycle) = commands.setAncCycle(cycle)
    fun setEqPreset(preset: EqPreset) = commands.setEqPreset(preset)
    fun setFeatureSwitch(feature: FeatureSwitch, enabled: Boolean) =
        commands.setFeatureSwitch(feature, enabled)
    fun setTouchFunction(assignment: TouchAssignment, function: TouchFunction) =
        commands.setTouchFunction(assignment, function)
    fun setDynamicBassLevel(value: Int, type: Int? = null) = commands.setDynamicBassLevel(value, type)
    fun setSpatialAudioMode(mode: SpatialAudioMode) = commands.setSpatialAudioMode(mode)
    fun setMultiConnect(device: MultiConnectDevice, action: MultiConnectAction) =
        commands.setMultiConnect(device, action)
    fun setFindMode(enabled: Boolean) = commands.setFindMode(enabled)
    fun startHardwareFindAfterSeparateFind() = commands.startHardwareFindAfterSeparateFind()
    fun startSeparateFind(onPrepared: () -> Unit) = commands.startSeparateFind(onPrepared)
    fun finishSeparateFind() = commands.finishSeparateFind()
    fun stopFindSessions() = commands.stopFindSessions()
    fun setEarFitTest(enabled: Boolean) = commands.setEarFitTest(enabled)
    fun stopEarFitTestSilently() = commands.stopEarFitTestSilently()
    fun saveCustomEqualizer(profile: CustomEqProfile) = commands.saveCustomEqualizer(profile)
    fun deleteCustomEqualizer(profile: CustomEqProfile) = commands.deleteCustomEqualizer(profile)
    fun setPersonalizedNoise(action: PersonalizedNoiseAction) = commands.setPersonalizedNoise(action)
    fun startNativeHearingCalibration() = commands.startNativeHearingCalibration()
    fun continueNativeHearingCalibration() = commands.continueNativeHearingCalibration()
    fun previewNativeHearingLevel(dbValue: Int) = commands.previewNativeHearingLevel(dbValue)
    fun confirmNativeHearingLevel(dbValue: Int) = commands.confirmNativeHearingLevel(dbValue)
    fun cancelNativeHearingCalibration() = commands.cancelNativeHearingCalibration()
    fun startHearingPreview(
        mode: HearingPreviewMode,
        audioUri: android.net.Uri? = null,
        startPositionMs: Int = 0,
    ) = commands.startHearingPreview(mode, audioUri, startPositionMs)
    fun stopHearingPreview() = commands.stopHearingPreview()
    fun stopHearingPreviewSilently() = commands.stopHearingPreviewSilently()
    fun seekHearingPreview(positionMs: Int) = commands.seekHearingPreview(positionMs)
    fun applyHearingProfile(uid: Int) = commands.applyHearingProfile(uid)
    fun renameHearingProfile(uid: Int, name: String) = commands.renameHearingProfile(uid, name)
    fun deleteHearingProfile(uid: Int) = commands.deleteHearingProfile(uid)
    fun clearLogs() = commands.clearLogs()
    fun clearBatteryHistory() = commands.clearBatteryHistory()
    fun exportLogs(): String = commands.exportLogs()
    fun forgetRememberedDevice() = commands.forgetRememberedDevice()
    fun setAutoReconnect(enabled: Boolean) = commands.setAutoReconnect(enabled)
    fun setShowRawLogs(enabled: Boolean) = commands.setShowRawLogs(enabled)
    fun exportSettings(uri: Uri) =
        commands.runBackupAction(R.string.message_backup_exported) { settingsBackup.export(uri) }
    fun importSettings(uri: Uri) =
        commands.runBackupAction(R.string.message_backup_imported) { settingsBackup.import(uri) }
}
