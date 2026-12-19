package com.n4r.earpilot.scenario

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class ScenarioRunKind { TRIGGERED, MANUAL, RESTORED }

enum class ScenarioRunOutcome {
    /** Every action was sent. */
    APPLIED,

    /** Some actions are not supported by these earbuds or failed. */
    PARTIAL,

    /** Nothing was sent: no connection, or every action failed. */
    FAILED,

    /** Restoring found every setting changed since, so nothing was put back. */
    NOTHING_TO_RESTORE,

    /** The earbuds refuse the change in the case; it is sent when they are taken out. */
    WAITING_FOR_EARBUDS,
}

data class ScenarioLogEntry(
    val timeMs: Long,
    val kind: ScenarioRunKind,
    val scenarioIds: List<String>,
    val scenarioNames: List<String>,
    val outcome: ScenarioRunOutcome,
    /** [ScenarioAction.code] of actions the earbuds do not support. */
    val unsupported: List<String> = emptyList(),
    /** Technical reason of a failure, shown in small print. */
    val error: String? = null,
)

/** The last runs of scenarios, so the user can see what ran, when and why it did not work. */
object ScenarioLog {
    private const val PREFERENCES = "scenario_log"
    private const val KEY_ENTRIES = "entries_json"
    const val MAX_ENTRIES = 100

    private val _entries = MutableStateFlow<List<ScenarioLogEntry>>(emptyList())

    /** Newest first. */
    val entries: StateFlow<List<ScenarioLogEntry>> = _entries.asStateFlow()

    private var appContext: Context? = null

    fun initialize(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        val stored = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY_ENTRIES, null)
        _entries.value = stored?.let(::decode).orEmpty()
    }

    fun add(entry: ScenarioLogEntry) = save((listOf(entry) + _entries.value).take(MAX_ENTRIES))

    fun clear() = save(emptyList())

    private fun save(list: List<ScenarioLogEntry>) {
        val context = appContext ?: return
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { putString(KEY_ENTRIES, encode(list)) }
        _entries.value = list
    }

    private fun encode(list: List<ScenarioLogEntry>): String = JSONArray().apply {
        list.forEach { entry ->
            put(
                JSONObject()
                    .put("time", entry.timeMs)
                    .put("kind", entry.kind.name)
                    .put("ids", JSONArray(entry.scenarioIds))
                    .put("names", JSONArray(entry.scenarioNames))
                    .put("outcome", entry.outcome.name)
                    .put("unsupported", JSONArray(entry.unsupported))
                    .apply { entry.error?.let { put("error", it) } },
            )
        }
    }.toString()

    private fun decode(text: String): List<ScenarioLogEntry> = runCatching {
        val array = JSONArray(text)
        (0 until array.length()).mapNotNull { index ->
            runCatching {
                val item = array.getJSONObject(index)
                ScenarioLogEntry(
                    timeMs = item.getLong("time"),
                    kind = ScenarioRunKind.valueOf(item.getString("kind")),
                    scenarioIds = item.getJSONArray("ids").strings(),
                    scenarioNames = item.getJSONArray("names").strings(),
                    outcome = ScenarioRunOutcome.valueOf(item.getString("outcome")),
                    unsupported = item.optJSONArray("unsupported")?.strings().orEmpty(),
                    error = item.optString("error").takeIf { it.isNotEmpty() },
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    private fun JSONArray.strings(): List<String> = (0 until length()).map(::getString)
}
