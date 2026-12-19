package com.n4r.earpilot.scenario

import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.AncStrength
import com.n4r.earpilot.protocol.EqPreset
import com.n4r.earpilot.protocol.FeatureSwitch
import java.time.DayOfWeek
import java.time.LocalDateTime
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * An automation the companion service runs on its own: when [trigger] happens while every
 * one of [conditions] holds (and inside the optional [timeWindow]) the headset receives
 * [actions], in order. Higher scenarios in the list win when two set the same thing.
 */
data class Scenario(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val trigger: ScenarioTrigger,
    val timeWindow: TimeWindow? = null,
    val actions: List<ScenarioAction>,
    /**
     * Also apply when the headset connects while the trigger's condition already holds,
     * for example the earbuds are taken out of the case at home on the home Wi-Fi.
     */
    val applyOnConnect: Boolean = true,
    val notify: Boolean = true,
    /**
     * When the condition stops holding (left home, left the car), put back the settings
     * that were there before this scenario ran, unless something changed them since.
     */
    val revertOnEnd: Boolean = false,
    /** More states that must hold at the same time as [trigger] ("and"). */
    val conditions: List<ScenarioTrigger> = emptyList(),
    /**
     * Run only after the whole condition held this long, and put back only after it was
     * lost this long, so a short Wi-Fi drop changes nothing. Moments ignore it.
     */
    val delayMinutes: Int = 0,
) {
    val allConditions: List<ScenarioTrigger> get() = listOf(trigger) + conditions
}

sealed interface ScenarioTrigger {
    /** Connected to any of [ssids]; switching between them is not a new connection. */
    data class WifiConnected(val ssids: List<String>) : ScenarioTrigger

    /** Left all of [ssids]: connected elsewhere or no Wi-Fi at all. */
    data class WifiDisconnected(val ssids: List<String>) : ScenarioTrigger
    data class EnterArea(val area: GeoArea) : ScenarioTrigger
    data class ExitArea(val area: GeoArea) : ScenarioTrigger
    data object HeadsetConnected : ScenarioTrigger

    /** Any of [devices] (a car, a speaker) connected over Bluetooth. */
    data class BluetoothConnected(val devices: List<BluetoothTarget>) : ScenarioTrigger

    /** None of [devices] is connected any more. */
    data class BluetoothDisconnected(val devices: List<BluetoothTarget>) : ScenarioTrigger

    /** Once at [minutes] past midnight on [days]; an event, not a state. */
    data class AtTime(
        val minutes: Int,
        val days: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
    ) : ScenarioTrigger

    /** The earbuds reached [wear]: both in the ears, one, or none. */
    data class EarbudsWorn(val wear: WearCondition) : ScenarioTrigger

    /** The lower earbud charge dropped under [percent] (earbuds in the case do not count). */
    data class BatteryBelow(val percent: Int) : ScenarioTrigger

    /** Do Not Disturb (or a focus mode that silences notifications) turned [on] or off. */
    data class DoNotDisturb(val on: Boolean) : ScenarioTrigger

    /** A phone or messenger call [started] (true) or ended (false). */
    data class PhoneCall(val started: Boolean) : ScenarioTrigger

    val needsWifi: Boolean get() = this is WifiConnected || this is WifiDisconnected
    val needsLocation: Boolean get() = this is EnterArea || this is ExitArea
    val needsBluetooth: Boolean get() = this is BluetoothConnected || this is BluetoothDisconnected
    val needsClock: Boolean get() = this is AtTime
    val needsDnd: Boolean get() = this is DoNotDisturb
    val needsCall: Boolean get() = this is PhoneCall

    /** A condition that can stop holding, so "put back as it was" makes sense. */
    val hasEnd: Boolean get() = this != HeadsetConnected && this !is AtTime

    /**
     * Whether the condition can be applied as a state when the earbuds connect. A set time
     * and the end of a call are moments: "no call" holds almost always, so it would fire
     * on every connection.
     */
    val appliesOnConnect: Boolean get() = this !is AtTime && this != PhoneCall(started = false)
}

enum class WearCondition { BOTH_IN_EAR, ONE_IN_EAR, NONE_IN_EAR }

/** What the earbuds report about themselves; null fields are unknown. */
data class HeadsetSignals(
    /** Earbuds in the ears, 0..2. */
    val earbudsInEar: Int? = null,
    /** Lowest charge of the earbuds outside the case. */
    val earbudBattery: Int? = null,
    /** Earbuds outside the case, in the ears or not, 0..2. */
    val earbudsOutOfCase: Int? = null,
)

/** A paired Bluetooth device; the name is kept for display when it is out of range. */
data class BluetoothTarget(val address: String, val name: String)

data class GeoArea(
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int,
    val label: String = "",
)

/** Minutes from midnight; a window ending before it starts runs across midnight. */
data class TimeWindow(
    val startMinutes: Int,
    val endMinutes: Int,
    val days: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
) {
    fun contains(time: LocalDateTime): Boolean {
        val minutes = time.hour * 60 + time.minute
        return if (startMinutes <= endMinutes) {
            time.dayOfWeek in days && minutes in startMinutes until endMinutes.coerceAtLeast(startMinutes + 1)
        } else if (minutes >= startMinutes) {
            time.dayOfWeek in days
        } else {
            // The early-morning part belongs to the window that started the day before.
            minutes < endMinutes && time.dayOfWeek.minus(1) in days
        }
    }
}

sealed interface ScenarioAction {
    data class SetAnc(val mode: AncMode) : ScenarioAction

    /** Noise cancellation at this strength; it also turns noise cancellation on. */
    data class SetAncStrength(val strength: AncStrength) : ScenarioAction
    data class SetGameMode(val enabled: Boolean) : ScenarioAction
    data class SetEqPreset(val preset: EqPreset) : ScenarioAction
    data class SetMediaVolume(val percent: Int) : ScenarioAction

    /** One of [SCENARIO_FEATURES] of the earbuds on or off. */
    data class SetFeature(val feature: FeatureSwitch, val enabled: Boolean) : ScenarioAction

    /** The phone's Do Not Disturb; needs the user's permission for notification policy. */
    data class SetDoNotDisturb(val on: Boolean) : ScenarioAction

    /** Press "play" for whatever app played last, unless something is playing already. */
    data object ResumePlayback : ScenarioAction
}

/** Earbud switches a scenario may change. */
val SCENARIO_FEATURES = listOf(
    FeatureSwitch.SPATIAL_AUDIO,
    FeatureSwitch.DYNAMIC_BASS,
    FeatureSwitch.DUAL_CONNECTION,
    FeatureSwitch.WEAR_DETECTION,
)

/** Stable name of the setting an action changes, for merging, the log and the backup format. */
val ScenarioAction.code: String
    get() = when (this) {
        is ScenarioAction.SetAnc -> "anc"
        is ScenarioAction.SetAncStrength -> "anc_strength"
        is ScenarioAction.SetGameMode -> "game_mode"
        is ScenarioAction.SetEqPreset -> "eq"
        is ScenarioAction.SetMediaVolume -> "volume"
        is ScenarioAction.SetFeature -> "feature_" + feature.name.lowercase()
        is ScenarioAction.SetDoNotDisturb -> "dnd"
        ScenarioAction.ResumePlayback -> "resume"
    }

data class GeoPoint(val latitude: Double, val longitude: Double, val accuracyMeters: Float = 0f)

/** What the phone currently knows; null means unknown, not "absent". */
data class ScenarioEnvironment(
    /** SSID of the current Wi-Fi network, or "" when no Wi-Fi is connected. */
    val ssid: String? = null,
    val location: GeoPoint? = null,
    val headsetReady: Boolean = false,
    /** Upper-case addresses of connected Bluetooth devices, or null while unknown. */
    val bluetooth: Set<String>? = null,
    val headset: HeadsetSignals = HeadsetSignals(),
    val dndOn: Boolean? = null,
    val callActive: Boolean? = null,
    /** Changes every minute while a time scenario exists, so time is evaluated. */
    val clockTick: Long = 0,
)

/** What changed: scenarios to run and scenarios whose condition ended (to put back). */
data class ScenarioUpdate(
    val fired: List<Scenario> = emptyList(),
    val ended: List<Scenario> = emptyList(),
    /** Those of [fired] that run again after a refusal, with only the refused actions left. */
    val retried: Set<String> = emptySet(),
)

internal fun normalizeSsid(ssid: String?): String? =
    ssid?.trim()?.removeSurrounding("\"")?.takeUnless { it == "<unknown ssid>" }

internal fun matchesAnySsid(current: String, ssids: List<String>): Boolean =
    current.isNotEmpty() && ssids.any { normalizeSsid(it).equals(current, ignoreCase = true) }

/** Trimmed, unquoted, without blanks and case-insensitive duplicates, in the user's order. */
internal fun cleanSsids(ssids: List<String>): List<String> =
    ssids.mapNotNull { normalizeSsid(it)?.takeIf(String::isNotEmpty) }.distinctBy { it.lowercase() }

internal fun distanceMeters(a: GeoPoint, latitude: Double, longitude: Double): Double {
    val earthRadius = 6_371_000.0
    val dLat = Math.toRadians(latitude - a.latitude)
    val dLon = Math.toRadians(longitude - a.longitude)
    val h = sin(dLat / 2).pow(2) +
        cos(Math.toRadians(a.latitude)) * cos(Math.toRadians(latitude)) * sin(dLon / 2).pow(2)
    return 2 * earthRadius * asin(sqrt(h))
}

/**
 * Turns environment updates into the scenarios that must run. It remembers the previous
 * state, so a scenario fires once when its whole condition starts to hold, not on every update.
 */
class ScenarioEvaluator(
    private val exitHysteresisMeters: Double = DEFAULT_EXIT_HYSTERESIS_METERS,
) {
    private var previous: ScenarioEnvironment? = null
    private val insideArea = mutableMapOf<GeoArea, Boolean>()

    /** Scenarios still waiting for Wi-Fi or location data after the headset connected. */
    private val pendingConnect = mutableSetOf<String>()

    /** Scenarios with "put back as it was" that ran and whose condition still holds. */
    private val active = mutableSetOf<String>()

    /** Low-battery state per threshold, with hysteresis like the areas. */
    private val batteryLow = mutableMapOf<Int, Boolean>()
    private var lastEvaluatedAt: LocalDateTime? = null

    /** Condition reached; waiting for it to hold for the scenario's delay. */
    private val holdingSince = mutableMapOf<String, LocalDateTime>()

    /** Condition of an active scenario lost; waiting for the delay before putting back. */
    private val endingSince = mutableMapOf<String, LocalDateTime>()

    /** [ScenarioAction.code] refused in the case, and how many earbuds were out of it then. */
    private class Refusal(val codes: Set<String>, val earbudsOut: Int)

    private val refused = mutableMapOf<String, Refusal>()

    /**
     * The earbuds refused [codes] of these scenarios because they were in the case. They run
     * again once more earbuds are out than [earbudsOut], if their condition still holds then.
     */
    fun waitForEarbuds(scenarioIds: Collection<String>, codes: Set<String>, earbudsOut: Int) {
        scenarioIds.forEach { refused[it] = Refusal(codes, earbudsOut) }
    }

    /** One moment as the evaluator saw it. */
    private class Snapshot(
        val environment: ScenarioEnvironment,
        val time: LocalDateTime,
        val areas: Map<GeoArea, Boolean>,
        val battery: Map<Int, Boolean>,
    )

    fun update(
        scenarios: List<Scenario>,
        environment: ScenarioEnvironment,
        now: LocalDateTime,
    ): ScenarioUpdate {
        val before = previous ?: ScenarioEnvironment()
        val conditions = scenarios.flatMap { it.allConditions }
        val areaBefore = HashMap(insideArea)
        val areas = conditions.mapNotNull { it.areaOrNull() }.toSet()
        areas.forEach { area ->
            insideNow(area, environment.location, insideArea[area])?.let { insideArea[area] = it }
        }
        insideArea.keys.retainAll(areas)
        val thresholds = conditions.mapNotNull { (it as? ScenarioTrigger.BatteryBelow)?.percent }.toSet()
        val batteryBefore = HashMap(batteryLow)
        thresholds.forEach { threshold ->
            lowNow(threshold, environment.headset.earbudBattery, batteryLow[threshold])?.let { batteryLow[threshold] = it }
        }
        batteryLow.keys.retainAll(thresholds)
        val clockFrom = lastEvaluatedAt
        lastEvaluatedAt = now
        // Android may hide the network name for a moment after connecting, or while the app is
        // closed. Keep the last known one, so "no Wi-Fi, unknown, Home" still counts as a change.
        previous = environment.copy(ssid = environment.ssid ?: before.ssid)
        // Nothing can be applied to a headset that is not connected; the connect check catches up.
        if (!environment.headsetReady) {
            pendingConnect.clear()
            // Nothing can be put back on a disconnected headset; the next connection starts fresh.
            active.clear()
            holdingSince.clear()
            endingSince.clear()
            refused.clear()
            return ScenarioUpdate()
        }
        if (!before.headsetReady) {
            pendingConnect.clear()
            scenarios.filter {
                (it.applyOnConnect || it.trigger == ScenarioTrigger.HeadsetConnected) && it.trigger.appliesOnConnect
            }.mapTo(pendingConnect) { it.id }
        }
        val ids = scenarios.map { it.id }.toSet()
        pendingConnect.retainAll(ids)
        val runnable = scenarios.filter { it.enabled && it.actions.isNotEmpty() }
        holdingSince.keys.retainAll(runnable.map { it.id }.toSet())
        // A deleted or switched-off scenario forgets what it would have put back.
        active.retainAll(runnable.filter { it.revertOnEnd }.map { it.id }.toSet())
        endingSince.keys.retainAll(active)

        val current = Snapshot(environment, now, insideArea, batteryLow)
        val earlier = Snapshot(before, clockFrom ?: now, areaBefore, batteryBefore)

        val ended = mutableListOf<Scenario>()
        scenarios.filter { it.id in active }.forEach { scenario ->
            when (holds(scenario, current)) {
                false -> {
                    val since = endingSince.getOrPut(scenario.id) { now }
                    if (waited(since, now, scenario.delayMinutes)) {
                        ended += scenario
                        active -= scenario.id
                        endingSince -= scenario.id
                    }
                }
                true -> endingSince -= scenario.id
                null -> Unit
            }
        }

        refused.keys.retainAll(runnable.map { it.id }.toSet())
        val fired = mutableListOf<Scenario>()
        val retried = mutableSetOf<String>()
        scenarios.forEach { scenario ->
            if (!scenario.enabled || scenario.actions.isEmpty()) return@forEach
            val onConnect = scenario.id in pendingConnect
            if (reached(scenario, earlier, current, clockFrom, before.headsetReady)) {
                // The state found on connection is not a blip: it applies at once.
                if (scenario.delayMinutes > 0 && scenario.trigger.hasEnd && !onConnect) {
                    holdingSince.putIfAbsent(scenario.id, now)
                } else {
                    fired += scenario
                }
            }
            holdingSince[scenario.id]?.let { since ->
                if (holds(scenario, current) != true) {
                    holdingSince -= scenario.id
                } else if (waited(since, now, scenario.delayMinutes)) {
                    holdingSince -= scenario.id
                    fired += scenario
                }
            }
            refused[scenario.id]?.let { refusal ->
                if (holds(scenario, current) == false || fired.lastOrNull()?.id == scenario.id) {
                    refused -= scenario.id
                } else if ((environment.headset.earbudsOutOfCase ?: 0) > refusal.earbudsOut) {
                    refused -= scenario.id
                    val left = scenario.actions.filter { it.code in refusal.codes }
                    if (left.isNotEmpty()) {
                        fired += scenario.copy(actions = left)
                        retried += scenario.id
                    }
                }
            }
        }
        fired.filter { it.revertOnEnd && it.trigger.hasEnd }.forEach {
            active += it.id
            endingSince -= it.id
        }
        return ScenarioUpdate(fired = fired, ended = ended, retried = retried)
    }

    private fun reached(
        scenario: Scenario,
        before: Snapshot,
        now: Snapshot,
        clockFrom: LocalDateTime?,
        wasReady: Boolean,
    ): Boolean {
        val trigger = scenario.trigger
        if (trigger is ScenarioTrigger.AtTime) {
            return timeReached(trigger, clockFrom, now.time) && holds(scenario, now) == true
        }
        val holdsNow = holds(scenario, now)
        if (scenario.id in pendingConnect) {
            // Unknown yet: keep waiting instead of judging on missing data.
            holdsNow ?: return false
            pendingConnect.remove(scenario.id)
            return holdsNow
        }
        if (trigger == ScenarioTrigger.HeadsetConnected) return false
        val heldBefore = holds(scenario, before)
        // A change from "unknown" is the first reading, not something that happened.
        return holdsNow == true && heldBefore == false && wasReady
    }

    /**
     * The whole condition: the trigger (when it is a state), every extra condition and the
     * time window. False wins over unknown, so one known "no" is enough.
     */
    private fun holds(scenario: Scenario, at: Snapshot): Boolean? {
        val parts = buildList {
            if (scenario.trigger.hasEnd) add(conditionHolds(scenario.trigger, at))
            scenario.conditions.forEach { add(conditionHolds(it, at)) }
            scenario.timeWindow?.let { add(it.contains(at.time)) }
        }
        return when {
            false in parts -> false
            null in parts -> null
            else -> true
        }
    }

    private fun conditionHolds(trigger: ScenarioTrigger, at: Snapshot): Boolean? {
        val environment = at.environment
        val ssid = environment.ssid
        val bluetooth = environment.bluetooth
        return when (trigger) {
            ScenarioTrigger.HeadsetConnected -> true
            is ScenarioTrigger.WifiConnected -> ssid?.let { matchesAnySsid(it, trigger.ssids) }
            is ScenarioTrigger.WifiDisconnected -> ssid?.let { !matchesAnySsid(it, trigger.ssids) }
            is ScenarioTrigger.EnterArea -> at.areas[trigger.area]
            is ScenarioTrigger.ExitArea -> at.areas[trigger.area]?.not()
            is ScenarioTrigger.BluetoothConnected -> bluetooth?.let { anyConnected(it, trigger.devices) }
            is ScenarioTrigger.BluetoothDisconnected -> bluetooth?.let { !anyConnected(it, trigger.devices) }
            // An event has no lasting state; it is handled by [timeReached].
            is ScenarioTrigger.AtTime -> null
            is ScenarioTrigger.EarbudsWorn -> environment.headset.earbudsInEar?.let { count ->
                when (trigger.wear) {
                    WearCondition.BOTH_IN_EAR -> count == 2
                    WearCondition.ONE_IN_EAR -> count == 1
                    WearCondition.NONE_IN_EAR -> count == 0
                }
            }
            is ScenarioTrigger.BatteryBelow -> at.battery[trigger.percent]
            is ScenarioTrigger.DoNotDisturb -> environment.dndOn?.let { it == trigger.on }
            is ScenarioTrigger.PhoneCall -> environment.callActive?.let { it == trigger.started }
        }
    }

    private fun waited(since: LocalDateTime, now: LocalDateTime, minutes: Int): Boolean =
        !now.isBefore(since.plusMinutes(minutes.toLong()))

    /**
     * The set minute passed since the previous evaluation. A run delayed by sleep still
     * counts if it is at most [MAX_TIME_LATENESS_MINUTES] late; the first evaluation only
     * sets the starting point, so opening the app at 23:02 does not replay 23:00.
     */
    private fun timeReached(trigger: ScenarioTrigger.AtTime, from: LocalDateTime?, now: LocalDateTime): Boolean {
        from ?: return false
        return listOf(now.toLocalDate(), now.toLocalDate().minusDays(1)).any { day ->
            val at = day.atTime(trigger.minutes / 60, trigger.minutes % 60)
            at.dayOfWeek in trigger.days && at.isAfter(from) && !at.isAfter(now) &&
                java.time.Duration.between(at, now).toMinutes() <= MAX_TIME_LATENESS_MINUTES
        }
    }

    private fun lowNow(threshold: Int, level: Int?, previous: Boolean?): Boolean? {
        level ?: return previous
        return when {
            level < threshold -> true
            level >= threshold + BATTERY_HYSTERESIS_PERCENT -> false
            else -> previous
        }
    }

    private fun anyConnected(connected: Set<String>, devices: List<BluetoothTarget>): Boolean =
        devices.any { it.address.uppercase() in connected }

    /** A fix near the border keeps the previous answer, so GPS noise cannot toggle modes. */
    private fun insideNow(area: GeoArea, location: GeoPoint?, previous: Boolean?): Boolean? {
        location ?: return previous
        val distance = distanceMeters(location, area.latitude, area.longitude)
        val margin = maxOf(exitHysteresisMeters, location.accuracyMeters.toDouble())
        return when {
            distance <= area.radiusMeters -> true
            distance > area.radiusMeters + margin -> false
            else -> previous
        }
    }

    companion object {
        const val DEFAULT_EXIT_HYSTERESIS_METERS = 50.0
        const val BATTERY_HYSTERESIS_PERCENT = 5
        const val MAX_TIME_LATENESS_MINUTES = 5L
    }
}

internal fun ScenarioTrigger.areaOrNull(): GeoArea? = when (this) {
    is ScenarioTrigger.EnterArea -> area
    is ScenarioTrigger.ExitArea -> area
    else -> null
}

/**
 * Scenarios higher in the list win: each setting is sent once, with the value of the first
 * scenario that sets it. A strength turns noise cancellation on, so it and a different noise
 * mode cannot both be sent; the higher scenario decides. The mode goes before the strength.
 */
internal fun mergedActions(scenarios: List<Scenario>): List<ScenarioAction> {
    val chosen = LinkedHashMap<String, ScenarioAction>()
    val rank = HashMap<String, Int>()
    scenarios.forEachIndexed { index, scenario ->
        scenario.actions.forEach { action ->
            if (chosen.putIfAbsent(action.code, action) == null) rank[action.code] = index
        }
    }
    val anc = chosen["anc"] as? ScenarioAction.SetAnc
    if (anc != null && anc.mode != AncMode.NOISE_CANCELLATION && "anc_strength" in chosen) {
        if (rank.getValue("anc_strength") < rank.getValue("anc")) chosen.remove("anc") else chosen.remove("anc_strength")
    }
    return chosen.values.sortedBy { if (it is ScenarioAction.SetAncStrength) 1 else 0 }
}
