package com.n4r.earpilot.scenario

import android.content.Context
import androidx.core.content.edit
import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.AncStrength
import com.n4r.earpilot.protocol.EqPreset
import com.n4r.earpilot.protocol.FeatureSwitch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.time.DayOfWeek
import java.util.UUID

/** Process-wide list of the user's scenarios, kept in its own preferences file. */
object ScenarioStore {
    private const val PREFERENCES = "scenarios"
    private const val KEY_SCENARIOS = "scenarios_json"
    private const val KEY_PAUSED = "paused"

    private val _scenarios = MutableStateFlow<List<Scenario>>(emptyList())
    val scenarios: StateFlow<List<Scenario>> = _scenarios.asStateFlow()

    private val _paused = MutableStateFlow(false)

    /** All scenarios switched off at once (the list, the quick settings tile). */
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    private var appContext: Context? = null

    fun initialize(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        _scenarios.value = preferences.getString(KEY_SCENARIOS, null)?.let(ScenarioCodec::decode).orEmpty()
        _paused.value = preferences.getBoolean(KEY_PAUSED, false)
    }

    fun setPaused(paused: Boolean) {
        val context = checkNotNull(appContext) { "ScenarioStore is not initialized" }
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { putBoolean(KEY_PAUSED, paused) }
        _paused.value = paused
    }

    /** Moves a scenario to [to]; the order is the priority, the top one wins. */
    fun move(from: Int, to: Int) {
        val list = _scenarios.value.toMutableList()
        if (from !in list.indices || to !in list.indices || from == to) return
        list.add(to, list.removeAt(from))
        save(list)
    }

    fun upsert(scenario: Scenario) = save(
        _scenarios.value.let { list ->
            if (list.any { it.id == scenario.id }) {
                list.map { if (it.id == scenario.id) scenario else it }
            } else {
                list + scenario
            }
        },
    )

    fun setEnabled(id: String, enabled: Boolean) =
        save(_scenarios.value.map { if (it.id == id) it.copy(enabled = enabled) else it })

    fun delete(id: String) = save(_scenarios.value.filterNot { it.id == id })

    /** Adds scenarios from a backup; one with the same id replaces the local copy. */
    fun merge(imported: List<Scenario>): Int {
        if (imported.isEmpty()) return 0
        val importedIds = imported.map { it.id }.toSet()
        save(_scenarios.value.filterNot { it.id in importedIds } + imported)
        return imported.size
    }

    fun newId(): String = UUID.randomUUID().toString()

    private fun save(list: List<Scenario>) {
        val context = checkNotNull(appContext) { "ScenarioStore is not initialized" }
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putString(KEY_SCENARIOS, ScenarioCodec.encode(list))
        }
        _scenarios.value = list
    }
}

const val MAX_DELAY_MINUTES = 60

internal object ScenarioCodec {
    private const val VERSION = 1

    fun encode(list: List<Scenario>): String = JSONObject()
        .put("version", VERSION)
        .put("scenarios", JSONArray().apply { list.forEach { put(encode(it)) } })
        .toString()

    /** A scenario that cannot be read (a newer format, a damaged entry) is skipped alone. */
    fun decode(text: String): List<Scenario> = runCatching {
        val array = JSONObject(text).getJSONArray("scenarios")
        (0 until array.length()).mapNotNull { index ->
            runCatching { decode(array.getJSONObject(index)) }
                .onFailure { Timber.w(it, "Skipping unreadable scenario") }
                .getOrNull()
        }
    }.onFailure { Timber.w(it, "Scenario list is unreadable") }.getOrDefault(emptyList())

    private fun encode(scenario: Scenario): JSONObject = JSONObject()
        .put("id", scenario.id)
        .put("name", scenario.name)
        .put("enabled", scenario.enabled)
        .put("applyOnConnect", scenario.applyOnConnect)
        .put("notify", scenario.notify)
        .put("revertOnEnd", scenario.revertOnEnd)
        .put("delayMinutes", scenario.delayMinutes)
        .put("trigger", encode(scenario.trigger))
        .apply {
            if (scenario.conditions.isNotEmpty()) {
                put("conditions", JSONArray().apply { scenario.conditions.forEach { put(encode(it)) } })
            }
        }
        .apply { scenario.timeWindow?.let { put("timeWindow", encode(it)) } }
        .put("actions", JSONArray().apply { scenario.actions.forEach { put(encodeAction(it)) } })

    private fun decode(json: JSONObject): Scenario = Scenario(
        id = json.getString("id"),
        name = json.optString("name"),
        enabled = json.optBoolean("enabled", true),
        applyOnConnect = json.optBoolean("applyOnConnect", true),
        notify = json.optBoolean("notify", true),
        revertOnEnd = json.optBoolean("revertOnEnd", false),
        delayMinutes = json.optInt("delayMinutes", 0).coerceIn(0, MAX_DELAY_MINUTES),
        trigger = decodeTrigger(json.getJSONObject("trigger")),
        // An unreadable condition drops the scenario: running it without one would be wrong.
        conditions = json.optJSONArray("conditions")?.let { array ->
            (0 until array.length()).map { decodeTrigger(array.getJSONObject(it)) }
        }.orEmpty(),
        timeWindow = json.optJSONObject("timeWindow")?.let(::decodeTimeWindow),
        actions = json.getJSONArray("actions").let { array ->
            (0 until array.length()).mapNotNull { decodeAction(array.getJSONObject(it)) }
        },
    )

    private fun encode(trigger: ScenarioTrigger): JSONObject = when (trigger) {
        is ScenarioTrigger.WifiConnected -> encodeSsids(trigger.ssids).put("type", "wifi_connected")
        is ScenarioTrigger.WifiDisconnected -> encodeSsids(trigger.ssids).put("type", "wifi_disconnected")
        is ScenarioTrigger.EnterArea -> encode(trigger.area).put("type", "enter_area")
        is ScenarioTrigger.ExitArea -> encode(trigger.area).put("type", "exit_area")
        ScenarioTrigger.HeadsetConnected -> JSONObject().put("type", "headset_connected")
        is ScenarioTrigger.BluetoothConnected -> encodeDevices(trigger.devices).put("type", "bluetooth_connected")
        is ScenarioTrigger.BluetoothDisconnected -> encodeDevices(trigger.devices).put("type", "bluetooth_disconnected")
        is ScenarioTrigger.AtTime -> JSONObject().put("type", "at_time").put("minutes", trigger.minutes)
            .put("days", JSONArray().apply { trigger.days.sorted().forEach { put(it.value) } })
        is ScenarioTrigger.EarbudsWorn -> JSONObject().put("type", "earbuds_worn").put("wear", trigger.wear.name)
        is ScenarioTrigger.BatteryBelow -> JSONObject().put("type", "battery_below").put("percent", trigger.percent)
        is ScenarioTrigger.DoNotDisturb -> JSONObject().put("type", "dnd").put("on", trigger.on)
        is ScenarioTrigger.PhoneCall -> JSONObject().put("type", "call").put("started", trigger.started)
    }

    private fun decodeTrigger(json: JSONObject): ScenarioTrigger = when (val type = json.getString("type")) {
        "wifi_connected" -> ScenarioTrigger.WifiConnected(decodeSsids(json))
        "wifi_disconnected" -> ScenarioTrigger.WifiDisconnected(decodeSsids(json))
        "enter_area" -> ScenarioTrigger.EnterArea(decodeArea(json))
        "exit_area" -> ScenarioTrigger.ExitArea(decodeArea(json))
        "headset_connected" -> ScenarioTrigger.HeadsetConnected
        "bluetooth_connected" -> ScenarioTrigger.BluetoothConnected(decodeDevices(json))
        "bluetooth_disconnected" -> ScenarioTrigger.BluetoothDisconnected(decodeDevices(json))
        "at_time" -> ScenarioTrigger.AtTime(
            minutes = json.getInt("minutes").coerceIn(0, 24 * 60 - 1),
            days = json.optJSONArray("days")?.let { array ->
                (0 until array.length()).map { DayOfWeek.of(array.getInt(it)) }.toSet()
            }?.takeIf { it.isNotEmpty() } ?: DayOfWeek.entries.toSet(),
        )
        "earbuds_worn" -> ScenarioTrigger.EarbudsWorn(WearCondition.valueOf(json.getString("wear")))
        "battery_below" -> ScenarioTrigger.BatteryBelow(json.getInt("percent").coerceIn(5, 95))
        "dnd" -> ScenarioTrigger.DoNotDisturb(json.getBoolean("on"))
        "call" -> ScenarioTrigger.PhoneCall(json.getBoolean("started"))
        else -> error("Unknown trigger $type")
    }

    private fun encodeSsids(ssids: List<String>): JSONObject =
        JSONObject().put("ssids", JSONArray().apply { ssids.forEach { put(it) } })

    /** Scenarios saved before several networks were supported kept a single "ssid". */
    private fun decodeSsids(json: JSONObject): List<String> {
        val list = json.optJSONArray("ssids")?.let { array ->
            (0 until array.length()).map { array.getString(it) }
        } ?: listOfNotNull(json.optString("ssid").takeIf { it.isNotEmpty() })
        return cleanSsids(list).also { require(it.isNotEmpty()) { "Wi-Fi trigger has no networks" } }
    }

    private fun encodeDevices(devices: List<BluetoothTarget>): JSONObject = JSONObject().put(
        "devices",
        JSONArray().apply {
            devices.forEach { put(JSONObject().put("address", it.address).put("name", it.name)) }
        },
    )

    private fun decodeDevices(json: JSONObject): List<BluetoothTarget> {
        val array = json.getJSONArray("devices")
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            BluetoothTarget(item.getString("address").uppercase(), item.optString("name"))
        }.distinctBy { it.address }.also { require(it.isNotEmpty()) { "Bluetooth trigger has no devices" } }
    }

    private fun encode(area: GeoArea): JSONObject = JSONObject()
        .put("lat", area.latitude)
        .put("lon", area.longitude)
        .put("radius", area.radiusMeters)
        .put("label", area.label)

    private fun decodeArea(json: JSONObject) = GeoArea(
        latitude = json.getDouble("lat"),
        longitude = json.getDouble("lon"),
        radiusMeters = json.getInt("radius"),
        label = json.optString("label"),
    )

    private fun encode(window: TimeWindow): JSONObject = JSONObject()
        .put("start", window.startMinutes)
        .put("end", window.endMinutes)
        .put("days", JSONArray().apply { window.days.sorted().forEach { put(it.value) } })

    private fun decodeTimeWindow(json: JSONObject): TimeWindow = TimeWindow(
        startMinutes = json.getInt("start"),
        endMinutes = json.getInt("end"),
        days = json.optJSONArray("days")?.let { array ->
            (0 until array.length()).map { DayOfWeek.of(array.getInt(it)) }.toSet()
        } ?: DayOfWeek.entries.toSet(),
    )

    fun encodeAction(action: ScenarioAction): JSONObject = when (action) {
        is ScenarioAction.SetAnc -> JSONObject().put("type", "anc").put("mode", action.mode.name)
        is ScenarioAction.SetGameMode -> JSONObject().put("type", "game_mode").put("enabled", action.enabled)
        is ScenarioAction.SetEqPreset -> JSONObject().put("type", "eq").put("preset", action.preset.name)
        is ScenarioAction.SetMediaVolume -> JSONObject().put("type", "volume").put("percent", action.percent)
        is ScenarioAction.SetAncStrength -> JSONObject().put("type", "anc_strength").put("strength", action.strength.name)
        is ScenarioAction.SetFeature -> JSONObject().put("type", "feature")
            .put("feature", action.feature.name).put("enabled", action.enabled)
        is ScenarioAction.SetDoNotDisturb -> JSONObject().put("type", "dnd").put("on", action.on)
        ScenarioAction.ResumePlayback -> JSONObject().put("type", "resume")
    }

    /** Unknown actions from a newer version are dropped; the rest of the scenario still works. */
    fun decodeAction(json: JSONObject): ScenarioAction? = when (json.optString("type")) {
        "anc" -> AncMode.entries.firstOrNull { it.name == json.optString("mode") }?.let(ScenarioAction::SetAnc)
        "game_mode" -> ScenarioAction.SetGameMode(json.getBoolean("enabled"))
        "eq" -> EqPreset.entries.firstOrNull { it.name == json.optString("preset") }?.let(ScenarioAction::SetEqPreset)
        "volume" -> ScenarioAction.SetMediaVolume(json.getInt("percent").coerceIn(0, 100))
        "anc_strength" -> AncStrength.entries.firstOrNull { it.name == json.optString("strength") }
            ?.let(ScenarioAction::SetAncStrength)
        "feature" -> SCENARIO_FEATURES.firstOrNull { it.name == json.optString("feature") }
            ?.let { ScenarioAction.SetFeature(it, json.getBoolean("enabled")) }
        "dnd" -> ScenarioAction.SetDoNotDisturb(json.getBoolean("on"))
        "resume" -> ScenarioAction.ResumePlayback
        else -> null
    }
}
