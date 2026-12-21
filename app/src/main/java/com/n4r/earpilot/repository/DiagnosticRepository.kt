package com.n4r.earpilot.repository

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import com.n4r.earpilot.backup.SettingsBackupCodec
import com.n4r.earpilot.diagnostics.PhoneFinderController
import com.n4r.earpilot.protocol.HardwareDiagnosticResult
import com.n4r.earpilot.protocol.*
import com.n4r.earpilot.transport.*
import com.n4r.earpilot.util.AppFailure
import com.n4r.earpilot.util.AppLog
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.SuspendCommandGate
import com.n4r.earpilot.util.ensure
import com.n4r.earpilot.util.fail
import com.n4r.earpilot.util.runSuspendCatching
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DiagnosticRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val classic: ClassicSppTransport,
    private val airoha: AirohaSppTransport,
    private val ble: BleExplorerTransport,
    private val fastPairScanner: FastPairScanner,
    private val oplusDiagnosticSpp: OplusDiagnosticSppClient,
    private val parser: RawPacketParser,
    private val transferIds: TransferIdManager,
    private val appLog: AppLog,
    private val batteryHistoryStore: BatteryHistoryStore,
    private val diagnosticPreferences: DiagnosticPreferences,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val commandGate = SuspendCommandGate()
    // The primary app flow always starts with the standard RFCOMM transport.
    // Diagnostic transports can still be selected explicitly in Settings.
    private val initialMode = TransportMode.STANDARD_SPP
    private val _mode = MutableStateFlow(initialMode)
    val mode = _mode.asStateFlow()
    private val _state = MutableStateFlow<TransportState>(TransportState.Disconnected)
    val state = _state.asStateFlow()
    private val bluetoothConnections = BluetoothProfileConnectionTracker(
        context = context.applicationContext,
        appLog = appLog,
        hasPermissions = ::hasPermissions,
        onAvailabilityChanged = ::onBluetoothAvailabilityChanged,
        onDeviceConnected = ::onBluetoothDeviceConnected,
    )
    private val _bluetoothAvailability = bluetoothConnections.availabilityState
    val bluetoothAvailability = _bluetoothAvailability.asStateFlow()
    private val _devices = MutableStateFlow<List<BondedDeviceInfo>>(emptyList())
    val devices = _devices.asStateFlow()
    val fastPairDevices = fastPairScanner.results
    val fastPairScanning = fastPairScanner.scanning
    val fastPairScanFailure = fastPairScanner.failure
    private val _connectedAudioAddresses = bluetoothConnections.connectedAudioAddressesState
    private val _tlState = MutableStateFlow(
        TlHeadsetState(
            capabilities = diagnosticPreferences.loadTlCapabilities(
                diagnosticPreferences.rememberedDeviceAddress,
            ),
        ),
    )
    val tlState = _tlState.asStateFlow()
    private val _wmState = MutableStateFlow(WmHeadsetState())
    val wmState = _wmState.asStateFlow()
    private val _airohaState = MutableStateFlow(AirohaHeadsetState())
    val airohaState = _airohaState.asStateFlow()
    private val _rememberedDeviceAddress = MutableStateFlow(diagnosticPreferences.rememberedDeviceAddress)
    val rememberedDeviceAddress = _rememberedDeviceAddress.asStateFlow()
    private val _protocolFamily = MutableStateFlow(
        loadProtocolFamily(_rememberedDeviceAddress.value, initialMode),
    )
    val protocolFamily = _protocolFamily.asStateFlow()
    private val hearingController = HearingCalibrationController(
        context = context,
        scope = scope,
        appLog = appLog,
        preferences = diagnosticPreferences,
        currentAddress = {
            (_state.value as? TransportState.Ready)?.address ?: _rememberedDeviceAddress.value
        },
        protocolFamily = _protocolFamily::value,
        transportState = _state::value,
        tlState = _tlState::value,
        sendTlCommand = { command, payload -> commandSender.tl(command, payload) },
        ensureTlNotification = ::ensureTlNotification,
        requestTlFeatureSwitches = ::requestTlFeatureSwitches,
    )
    val hearingCalibration = hearingController.calibration
    val hearingProfiles = hearingController.profiles
    val hearingPreviewPlayback = hearingController.previewPlayback
    private val _firstConnectedAt = MutableStateFlow(loadFirstConnectedAt(_rememberedDeviceAddress.value))
    val firstConnectedAt = _firstConnectedAt.asStateFlow()
    private val _autoReconnect = MutableStateFlow(diagnosticPreferences.autoReconnect)
    val autoReconnect = _autoReconnect.asStateFlow()
    private val _showRawLogs = MutableStateFlow(diagnosticPreferences.showRawLogs)
    val showRawLogs = _showRawLogs.asStateFlow()
    val logs = appLog.entries
    val batteryHistory = batteryHistoryStore.history
    private var observation: Job? = null
    // Read by protocol, reconnect and UI coroutines while selectMode swaps it.
    @Volatile
    private var active: HeadsetTransport = transportFor(initialMode)
    private val protocolCommands = ProtocolCommandDispatcher(
        transferIds = transferIds,
        appLog = appLog,
        activeTransport = { active },
        transportMode = _mode::value,
        transportState = _state::value,
        protocolFamily = _protocolFamily::value,
        confirmProtocolFamily = ::confirmProtocolFamily,
        wmState = _wmState::value,
        updateWmState = { _wmState.value = it },
        airohaState = _airohaState::value,
        updateAirohaState = { _airohaState.value = it },
    )
    private val commandSender = ProtocolCommandSender(
        sendTlCommand = protocolCommands::sendTlCommand,
        sendWmCommand = protocolCommands::sendWmCommand,
        sendRaceCommand = protocolCommands::sendRaceCommand,
    )
    private val tlQueries = TlQueryController(
        protocolFamily = _protocolFamily::value,
        currentState = _tlState::value,
        commands = commandSender,
    )
    private val tlTimedSessions = TlTimedSessionController(
        scope = scope,
        appLog = appLog,
        currentState = _tlState::value,
        updateState = { transform -> _tlState.update(transform) },
        ensureNotification = ::ensureTlNotification,
        commands = commandSender,
        refreshWearStatus = tlQueries::requestWearStatus,
        onFindModeStopped = {
            diagnosticPreferences.saveHardwareFindStopPending(false)
        },
    )
    private val tlMutations = TlMutationController(
        appLog = appLog,
        currentState = _tlState::value,
        updateState = { transform -> _tlState.update(transform) },
        commands = commandSender,
        queries = tlQueries,
    )
    private val protocolSession = ProtocolSessionController(
        mode = _mode,
        protocolFamily = _protocolFamily,
        transportState = _state,
        tlState = _tlState,
        wmState = _wmState,
        airohaState = _airohaState,
        confirmProtocolFamily = ::confirmProtocolFamily,
        requestTlAll = { requestTlAllAndNotifications() },
        requestTlAllWithCurrentCapabilities = {
            requestTlAllAndNotifications(refreshCapabilities = false)
        },
        requestTlStartupSync = ::requestTlStartupSync,
        commands = commandSender,
        readExtendedDiagnostics = oplusDiagnosticSpp::readExtendedDiagnostics,
    )
    private val phoneFinderController = PhoneFinderController(context.applicationContext)
    private val incomingPackets = IncomingPacketRouter(
        parser = parser,
        appLog = appLog,
        confirmTlProtocol = { confirmProtocolFamily(ProtocolFamily.TL_OPPO_V1) },
        updateTlState = ::updateTlState,
        onWmFrame = protocolCommands::handleWmFrame,
        onRaceFrame = protocolCommands::handleRaceFrame,
        onPhoneFinderAction = ::handlePhoneFinderAction,
        onHearingPacket = hearingController::handleEarCanalScanNotification,
        onBatteryPacket = ::recordBatteryPacket,
        onEarFitPacket = tlTimedSessions::onEarFitPacket,
        completeTlResponse = protocolCommands::completeTlResponse,
    )
    private val reconnectCoordinator = BluetoothReconnectCoordinator(
        scope = scope,
        appLog = appLog,
        autoReconnect = _autoReconnect::value,
        rememberedAddress = _rememberedDeviceAddress::value,
        hasPermissions = ::hasPermissions,
        bluetoothAvailability = _bluetoothAvailability,
        connectedAudioAddresses = _connectedAudioAddresses,
        currentState = _state::value,
        updateState = { _state.value = it },
        readBluetoothEnabled = ::isBluetoothEnabled,
        connect = { address ->
            runSerializedCommand {
                // Checked under the command gate, after any concurrent connection finished.
                if (automaticConnectAlreadySatisfied(_state.value, address)) {
                    appLog.info("Automatic reconnect skipped: headset is already connected")
                    Result.success(Unit)
                } else {
                    connectOnce(address)
                }
            }
        },
        prepareConnectionPause = ::stopPhoneFinder,
        pauseConnection = {
            protocolCommands.cancelPendingResponses()
            incomingPackets.reset()
            active.disconnect()
        },
    )
    private val phoneFinderLock = Any()
    private var phoneFinderStopJob: Job? = null
    val disconnectWasRequested: Boolean
        get() = reconnectCoordinator.disconnectWasRequested

    // From process start until the app either begins automatic recovery or is told to disconnect:
    // on a cold start the activity asks for recovery a moment after its first frame.
    private val startupRecoveryPending = MutableStateFlow(true)

    /**
     * The remembered headset is connected to the phone and the app is about to reconnect to it
     * on its own, as on a cold start: the session is expected back within a second or two.
     */
    val restoringRememberedHeadset: StateFlow<Boolean> = combine(
        combine(
            reconnectCoordinator.recoveryArmed,
            startupRecoveryPending,
            reconnectCoordinator.recoveryRunning,
            _state,
        ) { armed, pending, running, state ->
            // An error between automatic attempts is passing; after the last one it stands.
            (armed || pending) && (state !is TransportState.Error || running)
        },
        _autoReconnect,
        _rememberedDeviceAddress,
        _connectedAudioAddresses,
        bluetoothConnections.connectedAudioAddressesKnown,
    ) { recovering, autoReconnect, address, audioAddresses, audioKnown ->
        restoringRememberedHeadset(recovering, autoReconnect, address, audioAddresses, audioKnown)
    }.stateIn(
        scope,
        SharingStarted.Eagerly,
        // Computed now rather than false: the first frame of a cold start already reads it.
        restoringRememberedHeadset(
            recovering = (reconnectCoordinator.recoveryArmed.value || startupRecoveryPending.value) &&
                (_state.value !is TransportState.Error || reconnectCoordinator.recoveryRunning.value),
            autoReconnect = _autoReconnect.value,
            address = _rememberedDeviceAddress.value,
            audioAddresses = _connectedAudioAddresses.value,
            audioKnown = bluetoothConnections.connectedAudioAddressesKnown.value,
        ),
    )

    private fun restoringRememberedHeadset(
        recovering: Boolean,
        autoReconnect: Boolean,
        address: String?,
        audioAddresses: Set<String>,
        audioKnown: Boolean,
    ): Boolean {
        if (!recovering || !autoReconnect || address == null) return false
        return if (audioKnown) {
            audioAddresses.any { it.equals(address, ignoreCase = true) }
        } else {
            bluetoothConnections.isDeviceLinked(address)
        }
    }

    // Notification and metadata bookkeeping is touched by the activity, the companion service
    // and the protocol session at once, so it must be safe without the command gate.
    private val registeredNotificationEvents: MutableSet<Int> = ConcurrentHashMap.newKeySet()
    @Volatile
    private var advertisedNotificationEvents: Set<Int>? = null
    private val tlSessionMetadataRefreshAttempted = AtomicBoolean(false)

    /**
     * Serializes changes of the transport session (mode switch, connect, forget). It is not
     * [commandGate]: callers already inside a serialized command reconnect and switch modes,
     * and that gate is not reentrant. [disconnect] stays outside so it can abort a connect.
     */
    private val sessionLock = Mutex()
    init {
        appLog.setRawCaptureEnabled(_showRawLogs.value)
        batteryHistoryStore.selectDevice(_rememberedDeviceAddress.value)
        bluetoothConnections.start()
        observe(active)
    }

    fun requiredPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN) else emptyArray()
    fun hasPermissions(): Boolean = requiredPermissions().all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    fun isRememberedHeadsetAudioConnected(): Boolean {
        val address = _rememberedDeviceAddress.value ?: return false
        return _connectedAudioAddresses.value.any { it.equals(address, ignoreCase = true) }
    }
    fun beginAutomaticRecovery() {
        bluetoothConnections.ensureTracking()
        reconnectCoordinator.beginAutomaticRecovery()
        startupRecoveryPending.value = false
    }
    suspend fun awaitRememberedHeadsetAudioConnection(): Result<Unit> = runSuspendCatching {
        val address = _rememberedDeviceAddress.value
            ?: error("Сохранённые наушники не выбраны")
        bluetoothConnections.ensureTracking()
        if (isRememberedHeadsetAudioConnected()) return@runSuspendCatching
        val connected = withTimeoutOrNull(A2DP_SNAPSHOT_TIMEOUT_MS) {
            _connectedAudioAddresses.filter { addresses ->
                addresses.any { it.equals(address, ignoreCase = true) }
            }.first()
            true
        } == true
        ensure(connected, FailureKind.CONNECTION) {
            "Наушники сопряжены, но сейчас не подключены к телефону"
        }
    }
    fun requiredFastPairPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31) {
        requiredPermissions()
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    fun hasFastPairPermissions(): Boolean = requiredFastPairPermissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun <T> runSerializedCommand(command: suspend () -> Result<T>): Result<T> =
        commandGate.run(command)

    @SuppressLint("MissingPermission")
    fun refreshBondedDevices(): Result<Unit> = runCatching {
        ensure(hasPermissions(), FailureKind.PERMISSION) { "Требуется разрешение Bluetooth" }
        bluetoothConnections.ensureTracking()
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: fail(FailureKind.BLUETOOTH, "Адаптер Bluetooth недоступен")
        bluetoothConnections.isEnabled()
        ensure(_bluetoothAvailability.value == BluetoothAvailability.ON && adapter.isEnabled, FailureKind.BLUETOOTH) { "Bluetooth выключен" }
        _devices.value = adapter.bondedDevices.orEmpty().map { BondedDeviceInfo(runCatching { it.name }.getOrNull(), it.address, it.bondState, it.type) }.sortedWith(compareBy({ it.name ?: "" }, { it.address }))
        appLog.info("Loaded ${_devices.value.size} bonded Bluetooth devices")
    }.onFailure { appLog.error(it.message ?: "Could not load bonded devices") }

    fun startFastPairScan(): Result<Unit> = runCatching {
        ensure(hasFastPairPermissions(), FailureKind.PERMISSION) { "Требуется разрешение на поиск Bluetooth-устройств" }
        bluetoothConnections.isEnabled()
        ensure(_bluetoothAvailability.value == BluetoothAvailability.ON, FailureKind.BLUETOOTH) { "Bluetooth выключен" }
        fastPairScanner.start().getOrThrow()
    }

    fun stopFastPairScan() = fastPairScanner.stop()

    suspend fun selectMode(newMode: TransportMode) {
        if (newMode == _mode.value) return
        startupRecoveryPending.value = false
        reconnectCoordinator.beginManualDisconnect()
        // Closing first aborts a connect in progress, so the lock below is released promptly.
        active.disconnect()
        sessionLock.withLock { switchTransport(newMode) }
    }

    private suspend fun switchTransport(newMode: TransportMode) {
        if (newMode == _mode.value) return
        active.disconnect()
        resetProtocolSession(_rememberedDeviceAddress.value)
        active = transportFor(newMode)
        _mode.value = newMode
        _protocolFamily.value = loadProtocolFamily(_rememberedDeviceAddress.value, newMode)
        appLog.info("Transport selected: ${newMode.title}")
        observe(active)
    }

    suspend fun connect(address: String): Result<Unit> {
        reconnectCoordinator.beginManualConnection()
        val result = connectOnce(address)
        reconnectCoordinator.onConnectionAttemptFinished(result)
        return result
    }

    suspend fun reconnectNow(): Result<Unit> {
        val address = _rememberedDeviceAddress.value
            ?: return Result.failure(IllegalStateException("Сохранённые наушники не выбраны"))
        return connect(address)
    }

    private suspend fun connectOnce(address: String): Result<Unit> =
        sessionLock.withLock { connectLocked(address) }

    private suspend fun connectLocked(address: String): Result<Unit> {
        if (!hasPermissions()) {
            val error = SecurityException("Требуется разрешение Bluetooth")
            _state.value = TransportState.Error(address, error.message.orEmpty())
            return Result.failure(error)
        }
        bluetoothConnections.isEnabled()
        if (_bluetoothAvailability.value != BluetoothAvailability.ON) {
            val error = AppFailure(FailureKind.BLUETOOTH, "Bluetooth выключен")
            _state.value = TransportState.BluetoothOff(address)
            appLog.info("Bluetooth is off; connection is paused before opening a transport socket")
            return Result.failure(error)
        }
        resetProtocolSession(address)
        _protocolFamily.value = loadProtocolFamily(address, _mode.value)
        hearingController.loadForDevice(address)
        _firstConnectedAt.value = ensureFirstConnectedAt(address)
        transferIds.clear(address)
        return active.connect(address).onSuccess {
            diagnosticPreferences.saveRememberedDevice(address)
            _rememberedDeviceAddress.value = address
            batteryHistoryStore.selectDevice(address)
        }
    }

    suspend fun forgetRememberedDevice() {
        // Close the session first: an open socket would keep reporting the forgotten
        // headset as connected and its packets would re-persist per-device state.
        startupRecoveryPending.value = false
        reconnectCoordinator.beginManualDisconnect()
        stopPhoneFinder()
        protocolCommands.cancelPendingResponses()
        incomingPackets.reset()
        runSuspendCatching { active.disconnect() }
            .onFailure { appLog.error("Disconnect before forgetting failed: ${it.message}") }
        // Wait for an aborted connect to finish so it cannot re-save the forgotten headset.
        sessionLock.withLock { clearRememberedDevice() }
    }

    private fun clearRememberedDevice() {
        diagnosticPreferences.forgetDevice(_rememberedDeviceAddress.value)
        _rememberedDeviceAddress.value = null
        _protocolFamily.value = familyForTransport(_mode.value)
        hearingController.forgetDevice()
        _firstConnectedAt.value = null
        batteryHistoryStore.selectDevice(null)
        _tlState.value = TlHeadsetState()
    }

    fun setAutoReconnect(enabled: Boolean) {
        _autoReconnect.value = enabled
        diagnosticPreferences.saveAutoReconnect(enabled)
        reconnectCoordinator.onAutoReconnectChanged(enabled)
    }

    fun setShowRawLogs(enabled: Boolean) {
        _showRawLogs.value = enabled
        diagnosticPreferences.saveShowRawLogs(enabled)
        appLog.setRawCaptureEnabled(enabled)
    }

    suspend fun disconnect() = runSuspendCatching {
        startupRecoveryPending.value = false
        reconnectCoordinator.beginManualDisconnect()
        stopPhoneFinder()
        protocolCommands.cancelPendingResponses()
        incomingPackets.reset()
        active.disconnect()
    }.onFailure { appLog.error("Disconnect error: ${it.message}") }

    suspend fun enableNotifications(service: UUID, characteristic: UUID) = active.enableNotifications(service, characteristic)

    suspend fun requestTlBattery(): Result<Unit> = tlQueries.requestBattery()
    suspend fun requestTlWearStatus(): Result<Unit> = tlQueries.requestWearStatus()
    suspend fun requestTlNoiseControl(): Result<Unit> = tlQueries.requestNoiseControl()
    suspend fun requestTlTouchControls(): Result<Unit> = tlQueries.requestTouchControls()
    suspend fun requestTlFeatureSwitches(): Result<Unit> = tlQueries.requestFeatureSwitches()
    suspend fun refreshTlCapabilities(): Result<Unit> =
        tlQueries.requestCapabilities().onFailure { error ->
            appLog.error("Background TL capability refresh failed: ${error.message}")
        }
    suspend fun refreshTlSessionMetadata(): Result<Unit> = runSuspendCatching {
        // Both the activity and companion service may schedule this deferred work.
        // Claim it before the first command so a timeout cannot trigger a duplicate pass.
        if (!tlSessionMetadataRefreshAttempted.compareAndSet(false, true)) return@runSuspendCatching
        refreshTlCapabilities().getOrThrow()
        registerAdvertisedTlNotifications()
    }.onFailure { error ->
        appLog.error("Background TL metadata refresh failed: ${error.message}")
    }
    suspend fun requestTlDynamicBass(): Result<Unit> = tlQueries.requestDynamicBass()
    suspend fun requestTlMultiConnect(): Result<Unit> = tlQueries.requestMultiConnect()
    suspend fun requestTlCustomEqualizers(): Result<Unit> = tlQueries.requestCustomEqualizers()
    suspend fun requestTlPersonalizedNoiseProfile(): Result<Unit> =
        tlQueries.requestPersonalizedNoiseProfile()
    suspend fun requestTlUseTime(): Result<Unit> = tlQueries.requestUseTime()
    suspend fun runTlHardwareDiagnostic(featureId: Int): Result<Unit> =
        tlQueries.runHardwareDiagnostic(featureId)

    fun loadHardwareDiagnosticResults(): List<HardwareDiagnosticResult> =
        diagnosticPreferences.loadHardwareDiagnosticResults(_rememberedDeviceAddress.value)

    fun loadHardwareDiagnosticsAt(): Long? =
        diagnosticPreferences.loadHardwareDiagnosticsAt(_rememberedDeviceAddress.value)

    fun saveHardwareDiagnosticResults(results: List<HardwareDiagnosticResult>) {
        _rememberedDeviceAddress.value?.let { diagnosticPreferences.saveHardwareDiagnosticResults(it, results) }
    }

    suspend fun confirmAndProbeTlProtocol(): Result<Unit> =
        protocolSession.confirmAndProbeTlProtocol()

    suspend fun requestTlAll(): Result<Unit> = requestTlAllAndNotifications()

    suspend fun requestTlExtendedDiagnostics(): Result<Unit> =
        protocolSession.requestTlExtendedDiagnostics()

    suspend fun syncKnownProtocol(): Result<Unit> = protocolSession.syncKnownProtocol()

    suspend fun detectAndSyncProtocol(): Result<ProtocolFamily> =
        protocolSession.detectAndSyncProtocol()

    suspend fun confirmAndAuthenticateWm(): Result<Unit> =
        protocolSession.confirmAndAuthenticateWm()

    suspend fun authenticateAndReadWm(): Result<Unit> =
        protocolSession.authenticateAndReadWm()

    suspend fun requestWmSettings(): Result<Unit> = protocolSession.requestWmSettings()

    suspend fun setWmNoiseMode(mode: WmNoiseMode): Result<Unit> =
        protocolSession.setWmNoiseMode(mode)

    suspend fun setWmGameMode(enabled: Boolean): Result<Unit> =
        protocolSession.setWmGameMode(enabled)

    suspend fun setWmAncCycle(mask: Int): Result<Unit> =
        protocolSession.setWmAncCycle(mask)

    suspend fun setWmTouchValue(attribute: Int, value: Int): Result<Unit> =
        protocolSession.setWmTouchValue(attribute, value)

    suspend fun startNativeHearingCalibration(): Result<Unit> =
        hearingController.startCalibration()

    suspend fun continueNativeHearingCalibration(): Result<Unit> =
        hearingController.continueCalibration()

    suspend fun updateNativeHearingLevel(dbValue: Int): Result<Unit> =
        hearingController.updateLevel(dbValue)

    suspend fun confirmNativeHearingLevel(dbValue: Int): Result<Unit> =
        hearingController.confirmLevel(dbValue)

    suspend fun cancelNativeHearingCalibration(): Result<Unit> =
        hearingController.cancelCalibration()

    suspend fun startHearingPreview(
        mode: HearingPreviewMode,
        audioUri: android.net.Uri? = null,
        startPositionMs: Int = 0,
    ): Result<Unit> = hearingController.startPreview(mode, audioUri, startPositionMs)

    suspend fun stopHearingPreview(): Result<Unit> =
        hearingController.stopPreview()

    fun seekHearingPreview(positionMs: Int): Result<Unit> =
        hearingController.seekPreview(positionMs)

    suspend fun applyHearingProfile(uid: Int): Result<Unit> =
        hearingController.applyProfile(uid)

    fun renameHearingProfile(uid: Int, name: String): Result<Unit> =
        hearingController.renameProfile(uid, name)

    fun deleteHearingProfile(uid: Int): Result<Unit> =
        hearingController.deleteProfile(uid)

    suspend fun requestAirohaOverview(): Result<Unit> =
        protocolSession.requestAirohaOverview()

    suspend fun setAirohaGameMode(enabled: Boolean): Result<Unit> =
        protocolSession.setAirohaGameMode(enabled)

    suspend fun setTlFeatureSwitch(
        feature: FeatureSwitch,
        enabled: Boolean,
    ): Result<Unit> = tlMutations.setFeatureSwitch(feature, enabled)

    suspend fun prepareTlSeparateFind(): Result<Unit> = runSuspendCatching {
        val wearDetection = _tlState.value.featureSwitches[FeatureSwitch.WEAR_DETECTION.id]
            ?: error("Состояние обнаружения снятия неизвестно; обновите настройки")
        if (wearDetection) {
            // Persist before the write so a process restart cannot leave the user's
            // setting disabled indefinitely after a partially confirmed command.
            diagnosticPreferences.saveSeparateFindWearRestorePending(true)
            setTlFeatureSwitch(FeatureSwitch.WEAR_DETECTION, false).getOrThrow()
        }
    }

    suspend fun restoreTlSeparateFindWearDetection(): Result<Unit> = runSuspendCatching {
        if (!diagnosticPreferences.separateFindWearRestorePending) return@runSuspendCatching
        if (_tlState.value.featureSwitches[FeatureSwitch.WEAR_DETECTION.id] == null) {
            requestTlFeatureSwitches().getOrThrow()
        }
        if (_tlState.value.featureSwitches[FeatureSwitch.WEAR_DETECTION.id] != true) {
            setTlFeatureSwitch(FeatureSwitch.WEAR_DETECTION, true).getOrThrow()
        }
        diagnosticPreferences.saveSeparateFindWearRestorePending(false)
    }

    suspend fun setTlDynamicBassLevel(value: Int, type: Int? = null): Result<Unit> =
        tlMutations.setDynamicBassLevel(value, type)

    suspend fun setTlMultiConnect(
        device: MultiConnectDevice,
        action: MultiConnectAction,
    ): Result<Unit> = tlMutations.setMultiConnect(device, action)

    suspend fun setTlSpatialAudioMode(mode: SpatialAudioMode): Result<Unit> =
        tlMutations.setSpatialAudioMode(mode)

    suspend fun setTlFindMode(enabled: Boolean): Result<Unit> {
        if (enabled) {
            // Persist before ON: if the process dies after the earbuds accept the command,
            // the next connection must force an OFF before another search can start.
            diagnosticPreferences.saveHardwareFindStopPending(true)
        }
        return tlTimedSessions.setFindMode(enabled)
    }

    suspend fun startTlFindModeAfterSeparateFind(): Result<Unit> = runSuspendCatching {
        restoreTlSeparateFindWearDetection().getOrThrow()
        setTlFindMode(true).getOrThrow()
    }

    suspend fun recoverInterruptedTlFindMode(): Result<Unit> = runSuspendCatching {
        if (!diagnosticPreferences.hardwareFindStopPending) return@runSuspendCatching
        tlTimedSessions.forceStopFindMode().getOrThrow()
    }

    suspend fun recoverInterruptedFindSessions(): Result<Unit> = runSuspendCatching {
        recoverInterruptedTlFindMode().getOrThrow()
        restoreTlSeparateFindWearDetection().getOrThrow()
    }

    suspend fun stopTlFindSessions(): Result<Unit> = runSuspendCatching {
        if (_tlState.value.findModeActive) {
            setTlFindMode(false).getOrThrow()
        }
        restoreTlSeparateFindWearDetection().getOrThrow()
    }

    suspend fun setTlEarFitTest(enabled: Boolean): Result<Unit> =
        tlTimedSessions.setEarFitTest(enabled)

    suspend fun saveTlCustomEqualizer(profile: CustomEqProfile): Result<Unit> =
        tlMutations.saveCustomEqualizer(profile)

    suspend fun deleteTlCustomEqualizer(profile: CustomEqProfile): Result<Unit> =
        tlMutations.deleteCustomEqualizer(profile)

    suspend fun setTlPersonalizedNoise(action: PersonalizedNoiseAction): Result<Unit> =
        tlMutations.setPersonalizedNoise(action)

    suspend fun setTlTouchFunction(
        assignment: TouchAssignment,
        function: TouchFunction,
    ): Result<Unit> = tlMutations.setTouchFunction(assignment, function)

    suspend fun requestTlOverview(): Result<Unit> = tlQueries.requestOverview()

    suspend fun setTlAncMode(mode: AncMode): Result<Unit> = tlMutations.setAncMode(mode)

    suspend fun setTlAncStrength(strength: AncStrength): Result<Unit> =
        tlMutations.setAncStrength(strength)

    suspend fun setTlAncCycle(cycle: AncCycle): Result<Unit> = tlMutations.setAncCycle(cycle)

    suspend fun setTlEqPreset(preset: EqPreset): Result<Unit> = tlMutations.setEqPreset(preset)

    /** Hearing profile libraries of every headset, keyed by MAC address. */
    fun exportHearingLibraries(): Map<String, HearingProfileLibrary> =
        diagnosticPreferences.hearingProfileAddresses()
            .associateWith(diagnosticPreferences::loadHearingProfileLibrary)
            .filterValues { it.profiles.isNotEmpty() }

    /** Merges imported libraries into local ones and returns the number of added profiles. */
    fun importHearingLibraries(imported: Map<String, HearingProfileLibrary>): Int {
        var added = 0
        imported.forEach { (address, library) ->
            val existing = diagnosticPreferences.loadHearingProfileLibrary(address)
            val merged = SettingsBackupCodec.mergeHearingLibraries(existing, library, MAX_HEARING_PROFILES)
            val localUids = existing.profiles.mapTo(mutableSetOf(), HearingProfile::uid)
            added += merged.profiles.count { it.uid !in localUids }
            if (merged != existing) diagnosticPreferences.saveHearingProfileLibrary(address, merged)
        }
        hearingController.reloadProfiles()
        appLog.info("Imported hearing profiles: $added added")
        return added
    }

    fun clearLogs() = appLog.clear()
    fun exportLogs(): String = appLog.exportText(includeRaw = _showRawLogs.value)
    fun clearBatteryHistory() = batteryHistoryStore.clearSelected()

    private fun observe(transport: HeadsetTransport) {
        observation?.cancel()
        observation = scope.launch {
            launch { transport.state.collect(::onTransportStateChanged) }
            launch { transport.events.collect { event -> onTransportEvent(transport, event) } }
        }
    }

    private fun onTransportStateChanged(state: TransportState) {
        _state.value = state
        val action = transportObservationAction(state)
        if (action.scheduleReconnect) reconnectCoordinator.scheduleReconnect()
        if (action.clearSession) clearTransportSession()
    }

    private fun clearTransportSession() {
        stopPhoneFinder()
        incomingPackets.reset()
        protocolCommands.cancelPendingResponses()
    }

    private fun onTransportEvent(transport: HeadsetTransport, event: TransportEvent) {
        when (event) {
            is TransportEvent.Log -> appLog.info("[${transport.mode.title}] ${event.message}")
            is TransportEvent.RawRx -> incomingPackets.handle(transport, event.bytes)
            is TransportEvent.RawTx -> appLog.rawTx(event.bytes)
        }
    }

    private fun onBluetoothAvailabilityChanged(
        previous: BluetoothAvailability,
        availability: BluetoothAvailability,
    ) {
        reconnectCoordinator.onBluetoothAvailabilityChanged(previous, availability)
    }

    private fun onBluetoothDeviceConnected(connectedAddress: String?) {
        reconnectCoordinator.onBluetoothDeviceConnected(connectedAddress)
    }

    private fun isBluetoothEnabled(): Boolean = bluetoothConnections.isEnabled()

    private fun transportFor(mode: TransportMode): HeadsetTransport = when (mode) {
        TransportMode.STANDARD_SPP -> classic
        TransportMode.AIROHA_SPP -> airoha
        TransportMode.BLE_EXPLORER -> ble
    }

    private fun handlePhoneFinderAction(action: PhoneFinderAction) {
        when (action) {
            PhoneFinderAction.NONE -> Unit
            PhoneFinderAction.START -> startPhoneFinder()
            PhoneFinderAction.STOP -> stopPhoneFinder()
            PhoneFinderAction.UNKNOWN ->
                appLog.error("Unknown phone operation requested by headset")
        }
    }

    private fun recordBatteryPacket(packet: TlPacket, reducedState: TlHeadsetState) {
        // Wear changes are recorded too: putting an earbud into the case starts charging.
        if (!TlPacketEffectPolicy.isBatteryPacket(packet) && !TlPacketEffectPolicy.isWearPacket(packet)) return
        val address = (_state.value as? TransportState.Ready)?.address
            ?: _rememberedDeviceAddress.value
            ?: return
        if (address.isBlank()) return
        batteryHistoryStore.record(
            address = address,
            left = reducedState.leftBattery?.withCaseCharging(reducedState.leftWear, includeFull = true),
            case = reducedState.caseBattery,
            right = reducedState.rightBattery?.withCaseCharging(reducedState.rightWear, includeFull = true),
        )
    }

    private fun startPhoneFinder() = synchronized(phoneFinderLock) {
        phoneFinderStopJob?.cancel()
        phoneFinderStopJob = null
        phoneFinderController.start()
            .onSuccess {
                appLog.info("Phone finder alert started by headset gesture")
                phoneFinderStopJob = scope.launch {
                    delay(PHONE_FINDER_MAX_DURATION_MS)
                    stopPhoneFinder()
                }
            }
            .onFailure { appLog.error("Phone finder alert failed: ${it.message}") }
        Unit
    }

    private fun stopPhoneFinder() = synchronized(phoneFinderLock) {
        phoneFinderStopJob?.cancel()
        phoneFinderStopJob = null
        phoneFinderController.stop()
        appLog.info("Phone finder alert stopped")
    }

    private suspend fun ensureTlNotification(event: Int) {
        if (event in registeredNotificationEvents) return
        val advertisedEvents = getTlAdvertisedNotificationEvents()
        if (event !in advertisedEvents) {
            // Air 5 Pro advertises only the always-on battery/wear events here even though
            // command 0x0405 is present in the feature capability map. The original app
            // does not try to register an event that is absent from this list. Continue
            // with the feature command and listen for either its response or event 0x04.
            appLog.info(
                "TL notification event $event is not advertised " +
                    "(${advertisedEvents.joinToString()}); continuing without registration",
            )
            return
        }
        commandSender.tl(TL_REGISTER_NOTIFICATION, byteArrayOf(event.toByte())).getOrThrow()
        registeredNotificationEvents += event
        appLog.info("Registered TL notification event $event")
    }

    private suspend fun requestTlAllAndNotifications(
        refreshCapabilities: Boolean = true,
    ): Result<Unit> = runSuspendCatching {
        tlQueries.requestAll(refreshCapabilities).getOrThrow()
        _tlState.update { state -> state.copy(sessionSynchronized = true) }
        tlSessionMetadataRefreshAttempted.set(true)
        registerAdvertisedTlNotifications()
    }

    private suspend fun requestTlStartupSync(): Result<Unit> = runSuspendCatching {
        tlQueries.requestStartupSync().getOrThrow()
        _tlState.update { state -> state.copy(sessionSynchronized = true) }
    }

    private suspend fun registerAdvertisedTlNotifications() {
        val pendingEvents = getTlAdvertisedNotificationEvents() - registeredNotificationEvents
        if (pendingEvents.isEmpty()) return

        val orderedEvents = pendingEvents.sorted()
        val address = (_state.value as? TransportState.Ready)?.address
        val batchAdvertised = _tlState.value.capabilities?.notificationBatchRegistration == true
        val batchKnownUnsupported =
            address != null && diagnosticPreferences.isBatchNotificationRegistrationUnsupported(address)
        if (batchAdvertised && !batchKnownUnsupported) {
            val batch = commandSender.tl(
                TL_REGISTER_MULTI_NOTIFICATION,
                byteArrayOf(orderedEvents.size.toByte()) +
                    orderedEvents.map(Int::toByte).toByteArray(),
                timeoutMillis = BATCH_REGISTRATION_TIMEOUT_MS,
            )
            if (batch.isSuccess) {
                registeredNotificationEvents += orderedEvents
                appLog.info("Registered TL notification events ${orderedEvents.joinToString()} in one command")
                return
            }
            val error = batch.exceptionOrNull()
            // Air 5 Pro advertises batch registration but never answers it. Remember that
            // per headset so later sessions do not wait for the timeout again; other
            // failures (for example a dropped link) are not evidence of missing support.
            if (error !is TimeoutException) throw checkNotNull(error)
            if (address != null) diagnosticPreferences.saveBatchNotificationRegistrationUnsupported(address)
            appLog.info("Batch TL notification registration is not answered; registering events one by one")
        }
        orderedEvents.forEach { event ->
            commandSender.tl(TL_REGISTER_NOTIFICATION, byteArrayOf(event.toByte())).getOrThrow()
            registeredNotificationEvents += event
        }
        appLog.info("Registered TL notification events ${orderedEvents.joinToString()}")
    }

    private suspend fun getTlAdvertisedNotificationEvents(): Set<Int> {
        advertisedNotificationEvents?.let { return it }
        val payload = commandSender.tl(
            TL_GET_NOTIFICATION_CAPABILITIES,
            byteArrayOf(),
        ).getOrThrow().payload
        val count = payload.getOrNull(1)?.toInt()?.and(0xFF)
            ?: error("Наушники не вернули возможности уведомлений")
        check(payload.size >= 2 + count) { "Некорректная карта уведомлений наушников" }
        return payload.copyOfRange(2, 2 + count)
            .mapTo(linkedSetOf()) { it.toInt() and 0xFF }
            .also { advertisedNotificationEvents = it }
    }

    private fun resetProtocolSession(address: String? = _rememberedDeviceAddress.value) {
        hearingController.resetSession()
        stopPhoneFinder()
        tlTimedSessions.resetSession()
        registeredNotificationEvents.clear()
        advertisedNotificationEvents = null
        tlSessionMetadataRefreshAttempted.set(false)
        incomingPackets.reset()
        protocolCommands.resetSession()
        _tlState.value = TlHeadsetState(
            capabilities = diagnosticPreferences.loadTlCapabilities(address),
        )
        _wmState.value = WmHeadsetState()
        _airohaState.value = AirohaHeadsetState()
    }

    private fun updateTlState(transform: (TlHeadsetState) -> TlHeadsetState): TlHeadsetState {
        // Controllers update the same state concurrently; a read-then-write here would
        // drop their changes whenever a packet is reduced at the same moment.
        var previousCapabilities: TlCapabilities? = null
        val next = _tlState.updateAndGet { current ->
            previousCapabilities = current.capabilities
            transform(current)
        }
        val confirmedCapabilities = next.capabilities ?: return next
        if (confirmedCapabilities == previousCapabilities) return next
        val address = (_state.value as? TransportState.Ready)?.address
            ?: _rememberedDeviceAddress.value
            ?: return next
        diagnosticPreferences.saveTlCapabilities(address, confirmedCapabilities)
        appLog.info("Cached TL capability map for $address")
        return next
    }

    private fun confirmProtocolFamily(family: ProtocolFamily): Boolean {
        val current = _protocolFamily.value
        if (current != ProtocolFamily.UNKNOWN && current != family) {
            appLog.error("Ignored protocol family ${family.title}: ${current.title} is saved for this MAC")
            return false
        }
        if (current == family) return true
        _protocolFamily.value = family
        val address = (_state.value as? TransportState.Ready)?.address ?: _rememberedDeviceAddress.value
        if (!address.isNullOrBlank()) {
            diagnosticPreferences.saveProtocolFamily(address, family)
            appLog.info("Protocol family confirmed and saved for $address: ${family.title}")
        }
        return true
    }

    /** True for a headset the app has already set up: its control protocol is saved. */
    fun isKnownHeadset(address: String): Boolean =
        diagnosticPreferences.loadProtocolFamily(address, TransportMode.STANDARD_SPP) != ProtocolFamily.UNKNOWN

    private fun loadProtocolFamily(address: String?, mode: TransportMode): ProtocolFamily =
        diagnosticPreferences.loadProtocolFamily(address, mode)

    private fun familyForTransport(mode: TransportMode): ProtocolFamily = when (mode) {
        TransportMode.STANDARD_SPP -> ProtocolFamily.UNKNOWN
        TransportMode.AIROHA_SPP -> ProtocolFamily.LD_AIROHA_RACE
        TransportMode.BLE_EXPLORER -> ProtocolFamily.BLE_GATT
    }

    private fun ensureFirstConnectedAt(address: String): Long =
        diagnosticPreferences.ensureFirstConnectedAt(address)

    private fun loadFirstConnectedAt(address: String?): Long? =
        diagnosticPreferences.loadFirstConnectedAt(address)

    private companion object {
        const val TL_GET_NOTIFICATION_CAPABILITIES = 0x0200
        const val TL_REGISTER_NOTIFICATION = 0x0201
        const val TL_REGISTER_MULTI_NOTIFICATION = 0x0205
        /** Real responses arrive within ~100 ms; a short wait limits the cost of a silent headset. */
        const val BATCH_REGISTRATION_TIMEOUT_MS = 1_500L
        const val A2DP_SNAPSHOT_TIMEOUT_MS = 2_000L
        const val PHONE_FINDER_MAX_DURATION_MS = 3 * 60_000L
    }
}
