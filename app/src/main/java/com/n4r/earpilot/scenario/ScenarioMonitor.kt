package com.n4r.earpilot.scenario

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/**
 * Watches Wi-Fi, location, Bluetooth devices, the phone (calls, Do Not Disturb, the clock)
 * and the earbuds inside the companion service, and reports the scenarios to run or to put
 * back. Every sensor except Wi-Fi runs only while a scenario needs it.
 */
class ScenarioMonitor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val headsetReady: Flow<Boolean>,
    private val headsetSignals: Flow<HeadsetSignals>,
    private val onUpdate: (ScenarioUpdate) -> Unit,
) {
    private val evaluator = ScenarioEvaluator()
    private var job: Job? = null

    /** Makes the evaluator look again: the earbuds may be out of the case already. */
    private val recheck = MutableStateFlow(0)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        if (job != null) return
        val active = combine(ScenarioStore.scenarios, ScenarioStore.paused) { list, paused ->
            if (paused) emptyList() else list.filter { it.enabled }
        }

        /** Runs [sensor] while any enabled scenario matches [needed]; null otherwise. */
        fun <T> whenNeeded(needed: (Scenario) -> Boolean, sensor: () -> Flow<T?>): Flow<T?> =
            combine(active, sensorRevision) { list, revision -> revision to list.any(needed) }
                .distinctUntilChanged()
                .flatMapLatest { (_, on) -> if (on) sensor() else flowOf(null) }

        fun uses(check: (ScenarioTrigger) -> Boolean): (Scenario) -> Boolean = { it.allConditions.any(check) }

        // Wi-Fi is always watched (a system callback, not a scan) so the editor can offer
        // the networks this phone has used; Android hides its own saved list.
        val ssid = sensorRevision.flatMapLatest { wifiSsidFlow(context) }
            .onEach(KnownWifiStore::remember)
        val location = whenNeeded(uses { it.needsLocation }) {
            // Without a first fix nothing would be emitted, and combine would hold back every scenario.
            locationFlow(context).onStart { emit(null) }
        }
        val bluetooth = whenNeeded(uses { it.needsBluetooth }) { connectedBluetoothFlow(context) }
        val dnd = whenNeeded(uses { it.needsDnd }) { doNotDisturbFlow(context) }
        val call = whenNeeded(uses { it.needsCall }) { callActiveFlow(context) }
        // Time windows and delays are conditions on the clock too.
        val clock = whenNeeded({ scenario ->
            uses { it.needsClock }(scenario) || scenario.timeWindow != null || scenario.delayMinutes > 0
        }) { minuteTickFlow(context) }
        val places = combine(ssid, location, bluetooth) { wifi, position, devices -> Triple(wifi, position, devices) }
        val phone = combine(dnd, call, clock) { dndOn, inCall, tick -> Triple(dndOn, inCall, tick) }
        val headset = combine(headsetReady.distinctUntilChanged(), headsetSignals.distinctUntilChanged()) { ready, signals ->
            ready to signals
        }
        val environment = combine(places, phone, headset) { (wifi, position, devices), (dndOn, inCall, tick), (ready, signals) ->
            ScenarioEnvironment(
                ssid = wifi,
                location = position,
                headsetReady = ready,
                bluetooth = devices,
                headset = signals,
                dndOn = dndOn,
                callActive = inCall,
                clockTick = tick ?: 0L,
            )
        }
        job = scope.launch {
            combine(active, environment, recheck) { list, env, _ -> list to env }.collect { (list, env) ->
                val update = evaluator.update(list, env, LocalDateTime.now())
                if (update.fired.isNotEmpty() || update.ended.isNotEmpty()) onUpdate(update)
            }
        }
    }

    /** See [ScenarioEvaluator.waitForEarbuds]; call on the thread of [scope]. */
    fun waitForEarbuds(scenarioIds: Collection<String>, codes: Set<String>, earbudsOut: Int) {
        evaluator.waitForEarbuds(scenarioIds, codes, earbudsOut)
        recheck.value += 1
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    companion object {
        private val _sensorRevision = MutableStateFlow(0)
        private val sensorRevision = _sensorRevision.asStateFlow()

        /** Restarts the sensors after the user granted location access. */
        fun refreshSensors() {
            _sensorRevision.value += 1
        }
    }
}
