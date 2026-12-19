package com.n4r.earpilot.repository

import com.n4r.earpilot.transport.BluetoothAvailability
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal class BluetoothReconnectCoordinator(
    private val scope: CoroutineScope,
    private val appLog: AppLog,
    private val autoReconnect: () -> Boolean,
    private val rememberedAddress: () -> String?,
    private val hasPermissions: () -> Boolean,
    private val bluetoothAvailability: StateFlow<BluetoothAvailability>,
    private val connectedAudioAddresses: StateFlow<Set<String>>,
    private val currentState: () -> TransportState,
    private val updateState: (TransportState) -> Unit,
    private val readBluetoothEnabled: () -> Boolean,
    private val connect: suspend (String) -> Result<Unit>,
    private val prepareConnectionPause: () -> Unit,
    private val pauseConnection: suspend () -> Unit,
    private val waitBeforeRetry: suspend (Long) -> Unit = { delay(it) },
) {
    private var reconnectJob: Job? = null

    // False until automatic recovery or a manual connection begins, and after a manual disconnect.
    private val _recoveryArmed = MutableStateFlow(false)

    /** Whether the app will bring the connection back on its own once the headset is reachable. */
    val recoveryArmed: StateFlow<Boolean> = _recoveryArmed.asStateFlow()

    private val _recoveryRunning = MutableStateFlow(false)

    /**
     * A series of automatic attempts is under way: a failed attempt's error state is passing,
     * the next attempt follows. False once it connects, gives up or is cancelled.
     */
    val recoveryRunning: StateFlow<Boolean> = _recoveryRunning.asStateFlow()

    private var manualDisconnect: Boolean
        get() = !_recoveryArmed.value
        set(value) {
            _recoveryArmed.value = !value
        }

    val disconnectWasRequested: Boolean
        get() = manualDisconnect

    fun beginManualConnection() {
        cancelReconnect()
        manualDisconnect = false
    }

    fun beginAutomaticRecovery() {
        manualDisconnect = false
        if (
            currentState() !is TransportState.Ready &&
            currentState() !is TransportState.Connected &&
            currentState() !is TransportState.Connecting
        ) {
            scheduleReconnect()
        }
    }

    fun beginManualDisconnect() {
        manualDisconnect = true
        cancelReconnect()
    }

    fun cancelReconnect() {
        reconnectJob?.cancel()
        reconnectJob = null
        _recoveryRunning.value = false
    }

    fun onConnectionAttemptFinished(result: Result<*>) {
        if (result.isFailure && currentState() is TransportState.BluetoothOff) {
            scheduleReconnect()
        }
    }

    fun onAutoReconnectChanged(enabled: Boolean) {
        if (!enabled) {
            cancelReconnect()
        } else if (
            currentState() is TransportState.Error ||
            currentState() is TransportState.BluetoothOff ||
            currentState() is TransportState.Disconnected
        ) {
            scheduleReconnect()
        }
    }

    fun onBluetoothAvailabilityChanged(
        previous: BluetoothAvailability,
        current: BluetoothAvailability,
    ) {
        val decision = bluetoothTransitionDecision(
            previous = previous,
            current = current,
            autoReconnectEligible = shouldAutoReconnect(),
            stateIsBluetoothOff = currentState() is TransportState.BluetoothOff,
            hasPermissions = hasPermissions(),
        )
        applyBluetoothTransition(decision)
    }

    fun onBluetoothDeviceConnected(connectedAddress: String?) {
        val remembered = rememberedAddress()
        if (
            !ReconnectPolicy.shouldResumeAfterDeviceConnected(
                rememberedAddress = remembered,
                connectedAddress = connectedAddress,
                autoReconnect = autoReconnect(),
                manualDisconnect = manualDisconnect,
                hasPermissions = hasPermissions(),
                alreadyReady = currentState() is TransportState.Ready,
            )
        ) {
            return
        }
        if (reconnectJob?.isActive == true) {
            appLog.info("Remembered headset audio profile connected; pending SPP recovery resumed")
        } else {
            appLog.info("Remembered headset audio profile connected; automatic SPP reconnect restarted")
            scheduleReconnect()
        }
    }

    fun scheduleReconnect() {
        if (reconnectJob?.isActive == true) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                createReconnectRunner().run()
            } finally {
                // A replaced series must not clear the flag of the one that follows it.
                val current = reconnectJob
                if (current == null || current === coroutineContext[Job]) _recoveryRunning.value = false
            }
        }
        reconnectJob = job
        _recoveryRunning.value = true
        job.start()
    }

    private fun applyBluetoothTransition(decision: BluetoothTransitionDecision) {
        when (decision) {
            BluetoothTransitionDecision.Ignore -> Unit
            BluetoothTransitionDecision.PauseConnection -> pauseForBluetooth()
            BluetoothTransitionDecision.WaitForAdapter -> {
                updateState(TransportState.BluetoothOff(rememberedAddress()))
                appLog.info("Bluetooth adapter is turning on; waiting before reconnect")
            }
            is BluetoothTransitionDecision.AdapterOn -> handleAdapterOn(decision)
            is BluetoothTransitionDecision.AdapterUnavailable -> {
                if (decision.exposeError) {
                    updateState(
                        TransportState.Error(
                            rememberedAddress(),
                            "Адаптер Bluetooth недоступен",
                        ),
                    )
                }
            }
        }
    }

    private fun handleAdapterOn(decision: BluetoothTransitionDecision.AdapterOn) {
        appLog.info("Bluetooth adapter turned on; automatic connection may continue")
        if (decision.scheduleReconnect) scheduleReconnect()
        if (decision.clearBluetoothOffState) {
            updateState(TransportState.Disconnected)
        }
    }

    private fun pauseForBluetooth() {
        appLog.info("Bluetooth adapter turned off; active connection and reconnect timer are paused")
        prepareConnectionPause()
        scope.launch {
            cancelReconnect()
            pauseConnection()
            finishBluetoothPause()
        }
    }

    private fun finishBluetoothPause() {
        if (
            bluetoothAvailability.value != BluetoothAvailability.OFF &&
            bluetoothAvailability.value != BluetoothAvailability.TURNING_OFF
        ) {
            return
        }
        updateState(TransportState.BluetoothOff(rememberedAddress()))
        if (shouldAutoReconnect()) scheduleReconnect()
    }

    private fun shouldAutoReconnect(): Boolean =
        autoReconnect() &&
            !manualDisconnect &&
            !rememberedAddress().isNullOrBlank() &&
            hasPermissions()

    private fun createReconnectRunner() = ReconnectRunner(
        snapshot = {
            ReconnectSnapshot(
                autoReconnect = autoReconnect(),
                manualDisconnect = manualDisconnect,
                rememberedAddress = rememberedAddress(),
                hasPermissions = hasPermissions(),
                bluetoothEnabled = readBluetoothEnabled(),
                headsetConnected = isRememberedHeadsetAudioConnected(),
            )
        },
        awaitBluetoothOn = {
            bluetoothAvailability.filter { it == BluetoothAvailability.ON }.first()
        },
        awaitHeadsetConnected = { address ->
            connectedAudioAddresses.filter { addresses ->
                addresses.any { it.equals(address, ignoreCase = true) }
            }.first()
        },
        waitBeforeRetry = waitBeforeRetry,
        connect = connect,
        callbacks = ReconnectCallbacks(
            onWaitingForBluetooth = { address ->
                updateState(TransportState.BluetoothOff(address))
                appLog.info("Bluetooth is off; reconnect is paused until ACTION_STATE_CHANGED reports ON")
            },
            onBluetoothResumed = {
                appLog.info("Bluetooth is on; reconnect resumes immediately")
            },
            onWaitingForHeadset = { address ->
                if (currentState() !is TransportState.Disconnected) {
                    updateState(TransportState.Disconnected)
                }
                appLog.info(
                    "Remembered headset $address is paired but its A2DP profile is disconnected; " +
                        "automatic SPP reconnect is waiting",
                )
            },
            onRetryScheduled = { address, attempt, delayMillis ->
                updateState(
                    TransportState.Reconnecting(
                        address = address,
                        attempt = attempt,
                        delaySeconds = delayMillis / 1_000,
                    ),
                )
                appLog.info("Reconnect attempt $attempt in ${delayMillis / 1_000}s")
            },
            onConnected = { afterBluetoothResume ->
                if (afterBluetoothResume) {
                    appLog.info("Automatic reconnect succeeded after Bluetooth was enabled")
                } else {
                    appLog.info("Automatic reconnect succeeded")
                }
            },
            onExhausted = { address ->
                updateState(
                    TransportState.Error(
                        address,
                        "Не удалось восстановить подключение. Включите наушники и повторите попытку.",
                    ),
                )
                appLog.error("Automatic reconnect attempts exhausted")
            },
        ),
    )

    private fun isRememberedHeadsetAudioConnected(): Boolean {
        val address = rememberedAddress() ?: return false
        return connectedAudioAddresses.value.any { it.equals(address, ignoreCase = true) }
    }
}
