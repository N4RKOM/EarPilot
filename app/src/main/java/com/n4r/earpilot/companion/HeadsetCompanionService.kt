package com.n4r.earpilot.companion

import android.os.LocaleList
import com.n4r.earpilot.AppLocales
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import com.n4r.earpilot.AppShortcuts
import com.n4r.earpilot.MainActivity
import com.n4r.earpilot.R
import com.n4r.earpilot.artwork.ArtworkDownloadPreferences
import com.n4r.earpilot.artwork.HeadsetColorStore
import com.n4r.earpilot.artwork.HeadsetArtworkCatalog
import com.n4r.earpilot.artwork.HeadsetArtworkRepository
import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.EarbudPlacement
import com.n4r.earpilot.repository.BatteryHistoryAnalyzer
import com.n4r.earpilot.repository.EarbudRuntimeInput
import com.n4r.earpilot.repository.DiagnosticRepository
import com.n4r.earpilot.repository.HeadsetRuntimeEstimate
import com.n4r.earpilot.scenario.HeadsetSignals
import com.n4r.earpilot.scenario.Scenario
import com.n4r.earpilot.scenario.ScenarioAction
import com.n4r.earpilot.scenario.ScenarioCodec
import com.n4r.earpilot.scenario.ScenarioLog
import com.n4r.earpilot.scenario.ScenarioLogEntry
import com.n4r.earpilot.scenario.ScenarioMonitor
import com.n4r.earpilot.scenario.ScenarioRestoreStore
import com.n4r.earpilot.scenario.ScenarioStore
import com.n4r.earpilot.scenario.ScenarioRunKind
import com.n4r.earpilot.scenario.ScenarioRunOutcome
import com.n4r.earpilot.scenario.ScenarioUpdate
import com.n4r.earpilot.scenario.code
import com.n4r.earpilot.scenario.mergedActions
import com.n4r.earpilot.util.FailureKind
import com.n4r.earpilot.util.failureKind
import com.n4r.earpilot.transport.BluetoothAvailability
import com.n4r.earpilot.transport.TransportMode
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.ui.UiPreferences
import com.n4r.earpilot.util.runSuspendCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import javax.inject.Inject

@AndroidEntryPoint
class HeadsetCompanionService : Service() {
    @Inject lateinit var repository: DiagnosticRepository
    @Inject lateinit var artworkRepository: HeadsetArtworkRepository
    @Inject lateinit var artworkDownloadPreferences: ArtworkDownloadPreferences
    @Inject lateinit var colorStore: HeadsetColorStore

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val commandMutex = Mutex()
    private val operationMessage = MutableStateFlow<String?>(null)
    private var currentSnapshot = HeadsetCompanionSnapshot()
    private var startedForeground = false
    private var startupConnectionPending = true
    private var clearMessageJob: Job? = null
    private var artworkRequestedFor: String? = null
    private var fastDiscoveryPending = false
    private var fastDiscoveryBatteryFresh = false
    private var fastDiscoveryRefreshJob: Job? = null
    private var lastFastDiscoveryAtMs = -FAST_DISCOVERY_COOLDOWN_MS
    private var lastConnectionState: TransportState = TransportState.Disconnected
    private var lowCaseBatteryAlertState = LowCaseBatteryAlertState()
    private var latestConnectionStartId = 0
    private var sessionMetadataRefreshJob: Job? = null
    private var lastNightMode = Configuration.UI_MODE_NIGHT_UNDEFINED
    private var lastLocales: LocaleList? = null
    private var scenarioMonitor: ScenarioMonitor? = null
    private val headsetSignals = MutableStateFlow(HeadsetSignals())

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocales.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        lastNightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        lastLocales = resources.configuration.locales
        // startForegroundService() gives the process only a short deadline to
        // promote this service. Keep the first notification deliberately cheap:
        // store reads, repository state and custom RemoteViews are initialized only
        // after Android has observed startForeground().
        createNotificationChannel()
        // Android 14 rejects a connectedDevice foreground service without Bluetooth
        // permission, and a sticky restart from background may be refused entirely.
        // Either way the service must stop instead of crashing the process.
        if (!hasBluetoothPermission(this) || !startAsForeground(buildStartupNotification())) {
            stopSelf()
            return
        }
        if (!repository.hasPermissions()) {
            stopWithoutNotification()
            return
        }
        createFastDiscoveryChannel()
        createLostEarbudChannel()
        createLowCaseBatteryChannel()
        createScenarioChannel()
        lowCaseBatteryAlertState = HeadsetCompanionStore.readLowCaseBatteryAlertState(this)
        lastConnectionState = repository.state.value
        currentSnapshot = HeadsetCompanionStore.read(this)
            .forDevice(repository.rememberedDeviceAddress.value)
            .copy(
            connected = repository.state.value is TransportState.Ready,
            connectionLabel = repository.state.value.notificationLabel(),
            operationMessage = if (repository.state.value is TransportState.Ready) null else CompanionMessage.CONNECTING,
            )
        updateForegroundNotification(buildNotification(currentSnapshot))
        observeHeadset()
        startPeriodicBatteryRefresh()
        startEstimateRefresh()
        scenarioMonitor = ScenarioMonitor(
            context = this,
            scope = serviceScope,
            headsetReady = repository.state.map { it is TransportState.Ready },
            headsetSignals = headsetSignals,
            onUpdate = ::handleScenarioUpdate,
        ).also { it.start() }
        serviceScope.launch {
            // Rebuild the notification right away when its view is switched in Settings or onboarding.
            UiPreferences.state.map { it.notificationCardStyle }.distinctUntilChanged().drop(1).collectLatest {
                publishSnapshot(currentSnapshot)
            }
        }
        serviceScope.launch {
            HeadsetArtworkCatalog.revision.drop(1).collectLatest {
                publishSnapshot(currentSnapshot)
            }
        }
        serviceScope.launch {
            artworkDownloadPreferences.enabled.drop(1).collectLatest { enabled ->
                artworkRequestedFor = null
                if (enabled) publishSnapshot(currentSnapshot)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!repository.hasPermissions() || !startedForeground) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_SET_ANC -> intent.getStringExtra(EXTRA_ANC_MODE)
                ?.let { modeName -> AncMode.entries.firstOrNull { it.name == modeName } }
                ?.let { mode ->
                    beginStartupAttempt(startId)
                    setAncMode(mode, startId)
                }
            ACTION_RUN_SCENARIO -> {
                beginStartupAttempt(startId)
                val scenario = intent.getStringExtra(EXTRA_SCENARIO_JSON)
                    ?.let { ScenarioCodec.decode(it).firstOrNull() }
                if (scenario != null) runScenarioNow(scenario, startId) else finishStartupAttempt(startId)
            }
            ACTION_START, null -> {
                // A sticky restart or a stale start request must not revive background
                // work that the user switched off.
                if (!UiPreferences.state.value.backgroundService) {
                    stopWithoutNotification(startId)
                    return START_NOT_STICKY
                }
                beginStartupAttempt(startId)
                serviceScope.launch { ensureBackgroundConnection(startId) }
            }
        }
        return START_STICKY
    }

    private fun beginStartupAttempt(startId: Int) {
        latestConnectionStartId = startId
        startupConnectionPending = true
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val night = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val locales = newConfig.locales
        if (night == lastNightMode && locales == lastLocales) return
        lastNightMode = night
        lastLocales = locales
        // Ring bitmaps carry theme colours and the views carry texts; neither switches on its own.
        if (!startedForeground) return
        HeadsetWidgetProvider.updateAll(this, currentSnapshot)
        if (currentSnapshot.shouldShowNotification) updateOrRestoreStatusNotification(currentSnapshot)
    }

    override fun onDestroy() {
        scenarioMonitor?.stop()
        hideNotification()
        serviceScope.cancel()
        clearPersistedOperationMessage()
        super.onDestroy()
    }

    /**
     * The delayed clear runs in [serviceScope]; when the service stops right after a
     * command (background work off), the message would otherwise stay in the store.
     */
    private fun clearPersistedOperationMessage() {
        if (currentSnapshot.operationMessage == null) return
        val settled = currentSnapshot.copy(operationMessage = null)
        currentSnapshot = settled
        HeadsetCompanionStore.write(this, settled)
        HeadsetWidgetProvider.updateAll(this, settled)
        AncQuickTileService.requestRefresh(this)
    }

    private fun observeHeadset() {
        val protocolSnapshot = combine(
            repository.tlState,
            repository.wmState,
            repository.airohaState,
            repository.protocolFamily,
        ) { tl, wm, ld, family ->
            companionProtocolSnapshot(family, tl, wm, ld)
        }
        val baseSnapshot = combine(
            repository.state,
            protocolSnapshot,
            repository.devices,
            repository.rememberedDeviceAddress,
        ) { connection, protocol, devices, rememberedAddress ->
            handleConnectionTransition(connection, protocol)
            val cached = currentSnapshot.forDevice(rememberedAddress)
            val deviceName = devices.firstOrNull {
                it.address.equals(rememberedAddress, ignoreCase = true)
            }?.name ?: cached.deviceName.takeUnless { it == NO_HEADSET_PLACEHOLDER }
                ?: rememberedAddress?.let { REMEMBERED_HEADSET_PLACEHOLDER }
                ?: NO_HEADSET_PLACEHOLDER
            HeadsetCompanionSnapshot(
                deviceName = deviceName,
                deviceAddress = rememberedAddress,
                connected = connection is TransportState.Ready,
                connectionLabel = connection.notificationLabel(),
                leftBattery = protocol.left ?: cached.leftBattery,
                rightBattery = protocol.right ?: cached.rightBattery,
                caseBattery = retainLastKnownCaseBattery(protocol.case, cached.caseBattery),
                ancMode = protocol.ancMode ?: cached.ancMode,
                ancCycle = protocol.ancCycle ?: cached.ancCycle,
                leftPlacement = protocol.leftPlacement.takeIf { connection is TransportState.Ready },
                rightPlacement = protocol.rightPlacement.takeIf { connection is TransportState.Ready },
                caseLidClosed = if (connection is TransportState.Ready) {
                    protocol.caseLidClosed
                } else {
                    protocol.caseLidClosedWhenDisconnected
                },
            )
        }
        serviceScope.launch {
            baseSnapshot.combine(operationMessage) { snapshot, message ->
                snapshot.copy(operationMessage = message)
            }
                // Every TL field change re-emits here, mostly with an identical snapshot.
                // Publishing rewrites widgets, notification and preferences on the main thread.
                .distinctUntilChanged()
                .collectLatest(::publishSnapshot)
        }
    }

    private fun handleConnectionTransition(
        connection: TransportState,
        protocol: CompanionProtocolSnapshot,
    ) {
        val previous = lastConnectionState
        lastConnectionState = connection
        if (connection is TransportState.Ready) {
            dismissLostEarbudAlert(this)
            return
        }
        val risk = lostEarbudRisk(
            enabled = UiPreferences.state.value.lostEarbudReminder,
            wasReady = previous is TransportState.Ready,
            connectionFailed = connection is TransportState.Error,
            disconnectWasRequested = repository.disconnectWasRequested,
            bluetoothAvailable = repository.bluetoothAvailability.value == BluetoothAvailability.ON,
            // An earbud in the ear travels with the user; only one lying outside the case is at risk.
            leftOutsideCase = protocol.leftPlacement == EarbudPlacement.OUT_OF_CASE,
            rightOutsideCase = protocol.rightPlacement == EarbudPlacement.OUT_OF_CASE,
        ) ?: return
        showLostEarbudAlert(risk)
    }

    private fun showLostEarbudAlert(risk: LostEarbudRisk) {
        // Opens the find page; the reconnect attempts continue meanwhile.
        val openFind = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java)
                .setAction(AppShortcuts.ACTION_FIND_EARBUDS)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val message = getString(
            when (risk) {
                LostEarbudRisk.LEFT -> R.string.lost_earbud_notification_left
                LostEarbudRisk.RIGHT -> R.string.lost_earbud_notification_right
                LostEarbudRisk.BOTH -> R.string.lost_earbud_notification_both
            },
        )
        val notification = NotificationCompat.Builder(this, LOST_EARBUD_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rlme)
            .setContentTitle(getString(R.string.lost_earbud_notification_title))
            .setContentText(message)
            .setSubText(currentSnapshot.deviceName)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(openFind)
            .addAction(R.drawable.ic_companion_earbuds, getString(R.string.page_find_earbuds), openFind)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .applyCompanionAccent(this)
            .build()
        getSystemService(NotificationManager::class.java).notify(LOST_EARBUD_NOTIFICATION_ID, notification)
    }

    private fun startPeriodicBatteryRefresh() {
        serviceScope.launch {
            repository.state.collectLatest { connection ->
                if (connection !is TransportState.Ready) return@collectLatest
                while (isActive) {
                    delay(BATTERY_REFRESH_INTERVAL_MS)
                    val result = requestCurrentBattery(currentBatteryRefreshAction())
                    result.exceptionOrNull()?.let { error ->
                        Timber.w(error, "Periodic battery refresh failed")
                    }
                }
            }
        }
    }

    private fun startEstimateRefresh() {
        serviceScope.launch {
            repository.state.collectLatest { connection ->
                if (connection !is TransportState.Ready) return@collectLatest
                while (isActive) {
                    delay(ESTIMATE_REFRESH_INTERVAL_MS)
                    if (currentSnapshot.shouldShowNotification && headsetEstimate(currentSnapshot) != null) {
                        updateOrRestoreStatusNotification(currentSnapshot)
                    }
                }
            }
        }
    }

    private fun currentBatteryRefreshAction(): BatteryRefreshAction = batteryRefreshAction(
        family = repository.protocolFamily.value,
        tlDetected = repository.tlState.value.protocolDetected,
        wmAuthenticated = repository.wmState.value.authenticated,
        mode = repository.mode.value,
    )

    private suspend fun requestCurrentBattery(action: BatteryRefreshAction): Result<Unit> =
        repository.runSerializedCommand {
            when (action) {
                BatteryRefreshAction.REQUEST_TL_BATTERY -> repository.requestTlBattery()
                BatteryRefreshAction.REQUEST_WM_SETTINGS -> repository.requestWmSettings()
                BatteryRefreshAction.REQUEST_AIROHA_OVERVIEW -> repository.requestAirohaOverview()
                BatteryRefreshAction.NONE -> Result.success(Unit)
            }
        }

    private fun refreshFastDiscoveryBattery() {
        fastDiscoveryRefreshJob?.cancel()
        fastDiscoveryRefreshJob = serviceScope.launch {
            val action = currentBatteryRefreshAction()
            if (action == BatteryRefreshAction.NONE) {
                fastDiscoveryPending = false
                return@launch
            }
            val result = requestCurrentBattery(action)
            if (result.isFailure) {
                fastDiscoveryPending = false
                Timber.w(result.exceptionOrNull(), "Fast discovery battery refresh failed")
                return@launch
            }
            // State reducers run before the command completes. Give the combined
            // snapshot collector one main-loop turn to publish those values.
            delay(150)
            fastDiscoveryBatteryFresh = true
            maybeShowFastDiscovery(currentSnapshot)
        }
    }

    private fun setAncMode(mode: AncMode, startId: Int) {
        serviceScope.launch {
            commandMutex.withLock {
                setOperationMessage(CompanionMessage.switching(mode))
                val result = repository.runSerializedCommand {
                    runSuspendCatching {
                        ensureReadyForCommand()
                        when (ancCommandTarget(repository.protocolFamily.value)) {
                            AncCommandTarget.TL -> repository.setTlAncMode(mode).getOrThrow()
                            AncCommandTarget.WM -> repository.setWmNoiseMode(mode.toWmNoiseMode()).getOrThrow()
                            AncCommandTarget.UNSUPPORTED ->
                                error("Quick ANC control is not supported for this protocol")
                        }
                    }
                }
                if (result.isSuccess) {
                    setOperationMessage(CompanionMessage.mode(mode), clearAfterMillis = 2_500)
                } else {
                    val error = result.exceptionOrNull()
                    Timber.w(error, "Noise mode change failed")
                    setOperationMessage(
                        failureMessage(error, CompanionMessage.CHANGE_MODE_FAILED),
                        clearAfterMillis = 6_000,
                    )
                }
                finishStartupAttempt(startId)
            }
        }
    }

    private class ScenarioSendResult(
        val sent: Int,
        val unsupported: List<String>,
        val error: Throwable?,
        /** Every setting already had the scenario's value; nothing was sent. */
        val alreadySet: Boolean = false,
        /** Codes of the actions the earbuds refused because they are in the case. */
        val refusedInCase: Set<String> = emptySet(),
    ) {
        val outcome: ScenarioRunOutcome
            get() = when {
                error != null && sent == 0 -> ScenarioRunOutcome.FAILED
                unsupported.isEmpty() && error == null -> ScenarioRunOutcome.APPLIED
                sent > 0 -> ScenarioRunOutcome.PARTIAL
                else -> ScenarioRunOutcome.FAILED
            }
    }

    /** Puts back what ended scenarios changed, then runs the new ones. */
    private fun handleScenarioUpdate(update: ScenarioUpdate) {
        serviceScope.launch {
            commandMutex.withLock {
                if (repository.state.value !is TransportState.Ready) return@withLock
                ScenarioRestoreStore.retain(ScenarioStore.scenarios.value.filter { it.revertOnEnd }.map { it.id }.toSet())
                if (update.ended.isNotEmpty()) restoreScenarios(update.ended)
                if (update.retried.isNotEmpty()) delay(OUT_OF_CASE_SETTLE_MS)
                if (update.fired.isNotEmpty()) {
                    applyScenarios(update.fired, ScenarioRunKind.TRIGGERED, connectIfNeeded = false, retried = update.retried)
                }
            }
        }
    }

    private fun runScenarioNow(scenario: Scenario, startId: Int) {
        serviceScope.launch {
            commandMutex.withLock {
                applyScenarios(listOf(scenario), ScenarioRunKind.MANUAL, connectIfNeeded = true)
                finishStartupAttempt(startId)
            }
        }
    }

    /** Several scenarios firing together send each kind of setting once, the last one winning. */
    private suspend fun applyScenarios(
        scenarios: List<Scenario>,
        kind: ScenarioRunKind,
        connectIfNeeded: Boolean,
        /** Scenarios that carry only the actions refused earlier; the rest of their restore plan stays. */
        retried: Set<String> = emptySet(),
    ) {
        val actions = mergedActions(scenarios)
        if (actions.isEmpty()) return
        val earbudsOut = headsetSignals.value.earbudsOutOfCase ?: 0
        val result = sendScenarioActions(actions, connectIfNeeded) {
            // Read just before sending, after the connection is ready and settings are known.
            val current = { action: ScenarioAction ->
                currentScenarioValue(this, repository, liveAncMode(), action)
            }
            if (kind != ScenarioRunKind.TRIGGERED) return@sendScenarioActions actions
            scenarios.filter { it.revertOnEnd && it.trigger.hasEnd }.forEach { scenario ->
                val earlier = ScenarioRestoreStore[scenario.id]
                val codes = scenario.actions.map { it.code }
                val kept = if (scenario.id in retried) earlier.filter { it.applied.code !in codes } else emptyList()
                ScenarioRestoreStore.put(scenario.id, kept + restorePlan(scenario.actions, earlier, current))
            }
            // Found running again (the app restarted, the earbuds reconnected): send only what differs.
            actionsToSend(actions, current)
        }
        if (result.alreadySet) {
            Timber.d("Scenarios %s: every setting is already set", scenarios.map { it.id })
            return
        }
        if (kind == ScenarioRunKind.TRIGGERED && result.refusedInCase.isNotEmpty()) {
            // A moment that has passed (a set time, a finished call) is not worth waiting for.
            val waiting = scenarios.filter { scenario ->
                scenario.trigger.appliesOnConnect && scenario.actions.any { it.code in result.refusedInCase }
            }
            if (waiting.isNotEmpty()) {
                scenarioMonitor?.waitForEarbuds(waiting.map { it.id }, result.refusedInCase, earbudsOut)
                ScenarioLog.add(
                    scenarioLogEntry(scenarios, kind, ScenarioRunOutcome.WAITING_FOR_EARBUDS)
                        .copy(unsupported = result.unsupported),
                )
                return
            }
        }
        logScenarioRun(scenarios, kind, result)
        showScenarioNotification(
            scenarios.filter { it.notify || kind == ScenarioRunKind.MANUAL },
            kind,
            result.outcome,
        )
    }

    /** The mode the earbuds reported; the snapshot may still hold one from before the connection. */
    private fun liveAncMode(): AncMode? = companionProtocolSnapshot(
        repository.protocolFamily.value,
        repository.tlState.value,
        repository.wmState.value,
        repository.airohaState.value,
    ).ancMode

    private suspend fun restoreScenarios(scenarios: List<Scenario>) {
        // A setting is put back only while it still has the value the scenario set.
        val steps = scenarios.flatMap { ScenarioRestoreStore.remove(it.id) }.filter { step ->
            sameScenarioValue(currentScenarioValue(this, repository, liveAncMode(), step.applied), step.applied)
        }
        if (steps.isEmpty()) {
            ScenarioLog.add(scenarioLogEntry(scenarios, ScenarioRunKind.RESTORED, ScenarioRunOutcome.NOTHING_TO_RESTORE))
            return
        }
        val result = sendScenarioActions(steps.map { it.previous }.distinctBy { it.code }, connectIfNeeded = false) {
            steps.map { it.previous }.distinctBy { it.code }
        }
        logScenarioRun(scenarios, ScenarioRunKind.RESTORED, result)
        showScenarioNotification(scenarios.filter { it.notify }, ScenarioRunKind.RESTORED, result.outcome)
    }

    private suspend fun sendScenarioActions(
        actions: List<ScenarioAction>,
        connectIfNeeded: Boolean,
        /** Runs once the settings are known; returns the actions to send. */
        prepare: () -> List<ScenarioAction>,
    ): ScenarioSendResult {
        var sent = 0
        var alreadySet = false
        val unsupported = mutableListOf<String>()
        val refusedInCase = mutableSetOf<String>()
        var failureCause: Throwable? = null
        repository.runSerializedCommand {
            runSuspendCatching {
                if (!connectIfNeeded && repository.state.value !is TransportState.Ready) {
                    error("Headset is not connected")
                }
                // Airoha runs on its own transport; switching to standard SPP would drop it.
                if (repository.protocolFamily.value != ProtocolFamily.LD_AIROHA_RACE) {
                    ensureReadyForCommand()
                }
                val toSend = prepare()
                alreadySet = toSend.isEmpty()
                toSend.forEach { action ->
                    runSuspendCatching { applyScenarioAction(this@HeadsetCompanionService, repository, action) }
                        .onSuccess { sent += 1 }
                        .onFailure { failure ->
                            Timber.w(failure, "Scenario action failed")
                            if (failure is ScenarioActionUnsupported) {
                                unsupported += action.code
                            } else {
                                if (failure.failureKind() == FailureKind.EARBUDS_IN_CASE) refusedInCase += action.code
                                failureCause = failureCause ?: failure
                            }
                        }
                }
            }.onFailure { failure ->
                Timber.w(failure, "Scenario could not run")
                failureCause = failure
            }
        }
        return ScenarioSendResult(sent, unsupported, failureCause, alreadySet && failureCause == null, refusedInCase)
    }

    private fun logScenarioRun(scenarios: List<Scenario>, kind: ScenarioRunKind, result: ScenarioSendResult) {
        ScenarioLog.add(
            scenarioLogEntry(scenarios, kind, result.outcome).copy(
                unsupported = result.unsupported,
                error = result.error?.let { it.message ?: it.javaClass.simpleName },
            ),
        )
    }

    private fun scenarioLogEntry(scenarios: List<Scenario>, kind: ScenarioRunKind, outcome: ScenarioRunOutcome) =
        ScenarioLogEntry(
            timeMs = System.currentTimeMillis(),
            kind = kind,
            scenarioIds = scenarios.map { it.id },
            scenarioNames = scenarios.map { it.name },
            outcome = outcome,
        )

    private fun showScenarioNotification(
        scenarios: List<Scenario>,
        kind: ScenarioRunKind,
        outcome: ScenarioRunOutcome,
    ) {
        if (scenarios.isEmpty()) return
        val names = scenarios.joinToString(", ") { it.name.ifBlank { getString(R.string.scenario_untitled) } }
        val openApp = PendingIntent.getActivity(
            this,
            4,
            Intent(this, MainActivity::class.java)
                .setAction(AppShortcuts.ACTION_SCENARIOS)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, SCENARIO_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rlme)
            .setContentTitle(
                getString(
                    when {
                        outcome == ScenarioRunOutcome.FAILED -> R.string.scenario_notification_failed
                        kind == ScenarioRunKind.RESTORED -> R.string.scenario_notification_restored
                        outcome == ScenarioRunOutcome.PARTIAL -> R.string.scenario_notification_partial
                        else -> R.string.scenario_notification_applied
                    },
                ),
            )
            .setContentText(names)
            .setSubText(currentSnapshot.deviceName)
            .setContentIntent(openApp)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setTimeoutAfter(SCENARIO_NOTIFICATION_TIMEOUT_MS)
            .setAutoCancel(true)
            .applyCompanionAccent(this)
            .build()
        runCatching {
            getSystemService(NotificationManager::class.java).notify(SCENARIO_NOTIFICATION_ID, notification)
        }
    }

    private suspend fun ensureBackgroundConnection(startId: Int) {
        commandMutex.withLock {
            var attempt = 0
            var result: Result<Unit>
            do {
                attempt += 1
                result = repository.runSerializedCommand {
                    runSuspendCatching { ensureReadyForCommand(syncNoiseControl = false) }
                }
                if (result.isSuccess || !shouldRetryCompanionStartup(
                        attempt = attempt,
                        maximumAttempts = STARTUP_CONNECTION_ATTEMPTS,
                        rememberedHeadsetAudioConnected = repository.isRememberedHeadsetAudioConnected(),
                    )
                ) break
                setOperationMessage(CompanionMessage.CONNECTING)
                delay(STARTUP_RETRY_DELAY_MS)
            }
            while (true)
            result.onFailure {
                Timber.w(it, "Background connection failed")
                setOperationMessage(failureMessage(it, CompanionMessage.CONNECT_FAILED), 6_000)
            }
            finishStartupAttempt(startId)
        }
    }

    private fun finishStartupAttempt(startId: Int) {
        if (startId != latestConnectionStartId) return
        startupConnectionPending = false
        val ready = repository.state.value is TransportState.Ready
        if (ready) scheduleSessionMetadataRefresh()
        if (
            shouldStopCompanionAfterAttempt(
                completedStartId = startId,
                latestStartId = latestConnectionStartId,
                ready = ready,
                backgroundServiceEnabled = UiPreferences.state.value.backgroundService,
            )
        ) {
            stopWithoutNotification(startId)
        }
    }

    private fun scheduleSessionMetadataRefresh() {
        sessionMetadataRefreshJob?.cancel()
        sessionMetadataRefreshJob = serviceScope.launch {
            delay(SESSION_METADATA_REFRESH_DELAY_MS)
            if (
                repository.state.value is TransportState.Ready &&
                repository.protocolFamily.value == ProtocolFamily.TL_OPPO_V1
            ) {
                repository.runSerializedCommand(repository::refreshTlSessionMetadata)
            }
        }
    }

    private suspend fun ensureReadyForCommand(syncNoiseControl: Boolean = true) {
        if (!repository.hasPermissions()) throw BluetoothPermissionMissing()
        repository.awaitRememberedHeadsetAudioConnection().getOrThrow()
        if (repository.mode.value != TransportMode.STANDARD_SPP) {
            repository.selectMode(TransportMode.STANDARD_SPP)
        }
        if (repository.state.value !is TransportState.Ready) {
            repository.refreshBondedDevices().getOrThrow()
            repository.reconnectNow().getOrThrow()
            // withTimeout would surface as a cancellation and silently end the command.
            withTimeoutOrNull(CONNECTION_TIMEOUT_MS) {
                repository.state.filterIsInstance<TransportState.Ready>().first()
            } ?: error("The headset did not connect in time")
        }
        when (repository.protocolFamily.value) {
            ProtocolFamily.TL_OPPO_V1 -> if (!repository.tlState.value.sessionSynchronized) {
                repository.detectAndSyncProtocol().getOrThrow()
                check(repository.tlState.value.protocolDetected) { "TL protocol was not detected" }
            } else if (syncNoiseControl && repository.tlState.value.ancRawValue == null) {
                repository.requestTlNoiseControl().getOrThrow()
            }
            ProtocolFamily.WM_SIMPLE_SPP -> if (!repository.wmState.value.authenticated) {
                repository.authenticateAndReadWm().getOrThrow()
            } else {
                repository.requestWmSettings().getOrThrow()
            }
            else -> error("No control protocol is confirmed for this address")
        }
    }

    /** Missing permission has its own message; other failures use [fallback]. Details go to the log. */
    private fun failureMessage(error: Throwable?, fallback: String): String =
        if (error is BluetoothPermissionMissing) CompanionMessage.PERMISSION_REQUIRED else fallback

    private class BluetoothPermissionMissing : IllegalStateException("Bluetooth permission is missing")

    private fun setOperationMessage(message: String?, clearAfterMillis: Long? = null) {
        clearMessageJob?.cancel()
        operationMessage.value = message
        if (clearAfterMillis != null) {
            clearMessageJob = serviceScope.launch {
                delay(clearAfterMillis)
                if (operationMessage.value == message) operationMessage.value = null
            }
        }
    }

    private fun publishSnapshot(snapshot: HeadsetCompanionSnapshot) {
        headsetSignals.value = scenarioHeadsetSignals(snapshot)
        if (!currentSnapshot.connected && snapshot.connected) {
            fastDiscoveryPending = true
            fastDiscoveryBatteryFresh = false
            refreshFastDiscoveryBattery()
        }
        if (!snapshot.connected || !UiPreferences.state.value.fastDiscovery) {
            fastDiscoveryPending = false
            fastDiscoveryBatteryFresh = false
            fastDiscoveryRefreshJob?.cancel()
            getSystemService(NotificationManager::class.java).cancel(FAST_DISCOVERY_NOTIFICATION_ID)
        }
        currentSnapshot = snapshot
        HeadsetCompanionStore.write(this, snapshot)
        HeadsetWidgetProvider.updateAll(this, snapshot)
        AncQuickTileService.requestRefresh(this)
        applyLowCaseBatteryAlert(snapshot)
        maybeShowFastDiscovery(snapshot)
        if (snapshot.connected) startupConnectionPending = false
        if (!snapshot.shouldShowNotification && startupConnectionPending) return
        if (!snapshot.shouldShowNotification) {
            stopWithoutNotification(latestConnectionStartId.takeIf { it > 0 })
            return
        }
        val deviceName = snapshot.deviceName.takeUnless {
            it.isBlank() || it == NO_HEADSET_PLACEHOLDER || it == REMEMBERED_HEADSET_PLACEHOLDER
        }
        if (artworkDownloadPreferences.enabled.value &&
            deviceName != null &&
            !deviceName.equals(artworkRequestedFor, ignoreCase = true)
        ) {
            artworkRequestedFor = deviceName
            val colorId = colorStore.colorFor(repository.rememberedDeviceAddress.value)
            serviceScope.launch { artworkRepository.ensureArtwork(deviceName, colorId = colorId) }
        }
        updateOrRestoreStatusNotification(snapshot)
    }

    private fun updateOrRestoreStatusNotification(snapshot: HeadsetCompanionSnapshot) {
        val manager = getSystemService(NotificationManager::class.java)
        val notification = buildNotification(snapshot)
        val statusNotificationActive = runCatching {
            manager.activeNotifications.any { it.id == NOTIFICATION_ID }
        }.getOrDefault(true)
        if (
            !shouldRepromoteStatusNotification(snapshot.connected, statusNotificationActive) ||
            !startAsForeground(notification)
        ) {
            manager.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun maybeShowFastDiscovery(snapshot: HeadsetCompanionSnapshot) {
        val now = SystemClock.elapsedRealtime()
        if (!shouldShowFastDiscovery(
                pending = fastDiscoveryPending,
                enabled = UiPreferences.state.value.fastDiscovery,
                freshBatteryData = fastDiscoveryBatteryFresh,
                snapshot = snapshot,
                elapsedRealtimeMs = now,
                lastShownAtMs = lastFastDiscoveryAtMs,
            )
        ) return
        fastDiscoveryPending = false
        lastFastDiscoveryAtMs = now
        getSystemService(NotificationManager::class.java).notify(
            FAST_DISCOVERY_NOTIFICATION_ID,
            buildFastDiscoveryNotification(snapshot),
        )
    }

    private fun applyLowCaseBatteryAlert(snapshot: HeadsetCompanionSnapshot) {
        val update = updateLowCaseBatteryAlert(lowCaseBatteryAlertState, snapshot)
        if (update.state != lowCaseBatteryAlertState) {
            lowCaseBatteryAlertState = update.state
            HeadsetCompanionStore.writeLowCaseBatteryAlertState(this, update.state)
        }
        when (update.decision) {
            LowCaseBatteryAlertDecision.SHOW -> showLowCaseBatteryAlert(snapshot)
            LowCaseBatteryAlertDecision.DISMISS ->
                getSystemService(NotificationManager::class.java).cancel(LOW_CASE_BATTERY_NOTIFICATION_ID)
            LowCaseBatteryAlertDecision.NONE -> Unit
        }
    }

    private fun showLowCaseBatteryAlert(snapshot: HeadsetCompanionSnapshot) {
        val battery = snapshot.caseBattery ?: return
        val openApp = PendingIntent.getActivity(
            this,
            3,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val message = getString(R.string.low_case_battery_notification_text, battery.level)
        val notification = NotificationCompat.Builder(this, LOW_CASE_BATTERY_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rlme)
            .setContentTitle(getString(R.string.low_case_battery_notification_title))
            .setContentText(message)
            .setSubText(localizedCompanionDeviceName(snapshot))
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(openApp)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .applyCompanionAccent(this)
            .build()
        getSystemService(NotificationManager::class.java).notify(
            LOW_CASE_BATTERY_NOTIFICATION_ID,
            notification,
        )
    }

    private fun buildFastDiscoveryNotification(snapshot: HeadsetCompanionSnapshot): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, FAST_DISCOVERY_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rlme)
            .setContentTitle(localizedCompanionDeviceName(snapshot))
            .setContentText(localizedCompanionBatterySummary(snapshot))
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(buildCompactNotificationView(snapshot, openApp))
            .setCustomBigContentView(buildExpandedNotificationView(snapshot, openApp))
            .setCustomHeadsUpContentView(buildExpandedNotificationView(snapshot, openApp))
            .applyCompanionAccent(this)
            .setContentIntent(openApp)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setTimeoutAfter(FAST_DISCOVERY_TIMEOUT_MS)
            .setShowWhen(false)
            .build()
    }

    private fun buildNotification(snapshot: HeadsetCompanionSnapshot): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rlme)
            .setContentTitle(localizedCompanionDeviceName(snapshot))
            .setContentText(localizedCompanionSummary(snapshot))
            .setSubText(localizedCompanionDeviceName(snapshot))
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(buildCompactNotificationView(snapshot, openApp))
            .setCustomBigContentView(buildExpandedNotificationView(snapshot, openApp))
            .applyCompanionAccent(this)
            .setContentIntent(openApp)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .build()
    }

    private fun buildStartupNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rlme)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.companion_notification_starting))
            .setContentIntent(openApp)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .build()
    }

    private fun buildCompactNotificationView(
        snapshot: HeadsetCompanionSnapshot,
        openApp: PendingIntent,
    ): RemoteViews = RemoteViews(packageName, R.layout.notification_headset_compact).apply {
        val palettes = CompanionPalettes.themed(this@HeadsetCompanionService)
        setOnClickPendingIntent(R.id.notification_compact_root, openApp)
        // The case matters least at a glance; the expanded view still shows it.
        val earbuds = getString(
            R.string.notification_compact_earbuds,
            snapshot.leftBattery?.percentText ?: "\u2014",
            snapshot.rightBattery?.percentText ?: "\u2014",
        )
        setTextViewText(R.id.notification_compact_battery_summary, earbuds)
        HeadsetRemoteViews.setThemedColor(
            this, R.id.notification_compact_battery_summary, "setTextColor", palettes,
        ) { it.onSurface }
        val remaining = headsetEstimate(snapshot)?.let { notificationRemainingEstimate(it.estimate) }
        setTextViewText(R.id.notification_compact_detail, remaining.orEmpty())
        HeadsetRemoteViews.setThemedColor(
            this, R.id.notification_compact_detail, "setTextColor", palettes,
        ) { it.onSurfaceVariant }
        HeadsetRemoteViews.setThemedColor(
            this, R.id.notification_compact_detail_icon, "setColorFilter", palettes,
        ) { it.onSurfaceVariant }
        setViewVisibility(
            R.id.notification_compact_detail_row,
            if (remaining == null) View.GONE else View.VISIBLE,
        )
        setContentDescription(
            R.id.notification_compact_root,
            listOfNotNull(
                localizedCompanionSummary(snapshot),
                remaining?.let { getString(R.string.notification_remaining_description, it) },
            ).joinToString(" \u00b7 "),
        )
    }

    private fun headsetEstimate(snapshot: HeadsetCompanionSnapshot): HeadsetRuntimeEstimate? {
        if (!snapshot.connected) return null
        val history = repository.batteryHistory.value
        // History belongs to the selected headset only; never mix another device's data in.
        if (!history.deviceAddress.equals(snapshot.deviceAddress, ignoreCase = true)) return null
        val now = System.currentTimeMillis()
        return BatteryHistoryAnalyzer.headset(
            EarbudRuntimeInput(history.left, inUse = snapshot.leftPlacement != EarbudPlacement.IN_CASE),
            EarbudRuntimeInput(history.right, inUse = snapshot.rightPlacement != EarbudPlacement.IN_CASE),
            now,
        )
    }

    private fun buildExpandedNotificationView(
        snapshot: HeadsetCompanionSnapshot,
        openApp: PendingIntent,
    ): RemoteViews = HeadsetNotificationViews.expanded(
        context = this,
        snapshot = snapshot,
        remaining = headsetEstimate(snapshot)?.let { notificationRemainingEstimate(it.estimate) },
        cardStyle = UiPreferences.state.value.notificationCardStyle,
        openApp = openApp,
    )

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.companion_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.companion_notification_channel_description)
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun createFastDiscoveryChannel() {
        val channel = NotificationChannel(
            FAST_DISCOVERY_CHANNEL_ID,
            getString(R.string.fast_discovery_notification_channel),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = getString(R.string.fast_discovery_notification_channel_description)
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun createLostEarbudChannel() {
        val channel = NotificationChannel(
            LOST_EARBUD_CHANNEL_ID,
            getString(R.string.lost_earbud_notification_channel),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = getString(R.string.lost_earbud_notification_channel_description)
            setShowBadge(true)
            enableVibration(true)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun createScenarioChannel() {
        val channel = NotificationChannel(
            SCENARIO_CHANNEL_ID,
            getString(R.string.scenario_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.scenario_notification_channel_description)
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun createLowCaseBatteryChannel() {
        val channel = NotificationChannel(
            LOW_CASE_BATTERY_CHANNEL_ID,
            getString(R.string.low_case_battery_notification_channel),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = getString(R.string.low_case_battery_notification_channel_description)
            setShowBadge(true)
            enableVibration(true)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /** Returns false when Android refuses the foreground start (permission or background limits). */
    private fun startAsForeground(notification: Notification): Boolean {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
            startedForeground = true
            true
        } catch (refused: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException extends IllegalStateException.
            Timber.w(refused, "Companion foreground start was refused")
            false
        } catch (refused: SecurityException) {
            Timber.w(refused, "Companion foreground start lacks a required permission")
            false
        }
    }

    private fun updateForegroundNotification(notification: Notification) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun stopWithoutNotification(startId: Int? = null) {
        val stopping = if (startId == null) {
            stopSelf()
            true
        } else {
            stopSelfResult(startId)
        }
        if (!stopping) return
        hideNotification()
    }

    private fun hideNotification() {
        if (startedForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            startedForeground = false
        }
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        getSystemService(NotificationManager::class.java).cancel(FAST_DISCOVERY_NOTIFICATION_ID)
    }

    companion object {
        const val ACTION_SET_ANC = "com.n4r.earpilot.action.SET_ANC"
        const val EXTRA_ANC_MODE = "anc_mode"
        private const val ACTION_RUN_SCENARIO = "com.n4r.earpilot.action.RUN_SCENARIO"
        private const val EXTRA_SCENARIO_JSON = "scenario_json"
        private const val ACTION_START = "com.n4r.earpilot.action.START_COMPANION"
        const val CHANNEL_ID = "headset_status"
        const val FAST_DISCOVERY_CHANNEL_ID = "headset_fast_discovery"
        const val LOST_EARBUD_CHANNEL_ID = "lost_earbud_reminder"
        const val LOW_CASE_BATTERY_CHANNEL_ID = "low_case_battery"
        private const val NOTIFICATION_ID = 42
        private const val FAST_DISCOVERY_NOTIFICATION_ID = 43
        private const val LOST_EARBUD_NOTIFICATION_ID = 44
        private const val LOW_CASE_BATTERY_NOTIFICATION_ID = 45
        private const val SCENARIO_NOTIFICATION_ID = 46
        /** The wear sensors report an earbud a moment before it accepts a noise mode. */
        private const val OUT_OF_CASE_SETTLE_MS = 1_000L
        const val SCENARIO_CHANNEL_ID = "scenarios"
        private const val SCENARIO_NOTIFICATION_TIMEOUT_MS = 30_000L
        private const val FAST_DISCOVERY_TIMEOUT_MS = 12_000L
        private const val CONNECTION_TIMEOUT_MS = 15_000L
        private const val STARTUP_CONNECTION_ATTEMPTS = 3
        private const val STARTUP_RETRY_DELAY_MS = 2_000L
        private const val SESSION_METADATA_REFRESH_DELAY_MS = 10_000L
        private const val BATTERY_REFRESH_INTERVAL_MS = 15 * 60 * 1_000L
        /** The remaining-time estimate is counted from "now" and must keep moving. */
        private const val ESTIMATE_REFRESH_INTERVAL_MS = 5 * 60 * 1_000L

        /** Starts background work; ignored while the user has it switched off. */
        fun start(context: Context) {
            if (!UiPreferences.state.value.backgroundService) return
            if (!hasBluetoothPermission(context)) return
            HeadsetCompanionStore.setServiceEnabled(context, true)
            ContextCompat.startForegroundService(
                context,
                Intent(context, HeadsetCompanionService::class.java).setAction(ACTION_START),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, HeadsetCompanionService::class.java))
        }

        /** Explicit widget or tile command; allowed even when background work is off. */
        fun setAnc(context: Context, mode: AncMode) {
            if (!hasBluetoothPermission(context)) return
            ContextCompat.startForegroundService(
                context,
                Intent(context, HeadsetCompanionService::class.java)
                    .setAction(ACTION_SET_ANC)
                    .putExtra(EXTRA_ANC_MODE, mode.name),
            )
        }

        /** "Run now" from the editor; the scenario travels whole, so unsaved edits work too. */
        fun runScenario(context: Context, scenario: Scenario) {
            if (!hasBluetoothPermission(context)) return
            ContextCompat.startForegroundService(
                context,
                Intent(context, HeadsetCompanionService::class.java)
                    .setAction(ACTION_RUN_SCENARIO)
                    .putExtra(EXTRA_SCENARIO_JSON, ScenarioCodec.encode(listOf(scenario))),
            )
        }

        fun dismissLostEarbudAlert(context: Context) {
            context.getSystemService(NotificationManager::class.java).cancel(LOST_EARBUD_NOTIFICATION_ID)
        }

        fun hasBluetoothPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}

private fun NotificationCompat.Builder.applyCompanionAccent(context: Context): NotificationCompat.Builder =
    apply { CompanionPalettes.notificationAccent(context)?.let(::setColor) }

private fun TransportState.notificationLabel(): String = when (this) {
    TransportState.Disconnected -> CompanionMessage.DISCONNECTED
    is TransportState.BluetoothOff -> CompanionMessage.BLUETOOTH_OFF
    is TransportState.Connecting -> CompanionMessage.CONNECTING
    is TransportState.Reconnecting -> CompanionMessage.reconnecting(attempt)
    is TransportState.Connected -> CompanionMessage.PREPARING
    is TransportState.Ready -> CompanionMessage.CONNECTED
    is TransportState.Error -> CompanionMessage.CONNECTION_ERROR
}
