package com.n4r.earpilot.scenario

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** A setting a scenario with "put back as it was" changed, and its value before. */
data class RestoreStep(val applied: ScenarioAction, val previous: ScenarioAction)

/**
 * What each running scenario will put back, kept on disk: after the app restarts the
 * scenario finds its settings already applied, and must still know the values from before.
 */
object ScenarioRestoreStore {
    private const val PREFERENCES = "scenario_restore"
    private const val KEY_PLANS = "plans_json"

    private var appContext: Context? = null
    private val plans = mutableMapOf<String, List<RestoreStep>>()

    @Synchronized
    fun initialize(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        val stored = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY_PLANS, null)
        plans += stored?.let(::decode).orEmpty()
    }

    @Synchronized
    operator fun get(id: String): List<RestoreStep> = plans[id].orEmpty()

    @Synchronized
    fun put(id: String, steps: List<RestoreStep>) {
        if (steps.isEmpty()) plans.remove(id) else plans[id] = steps
        save()
    }

    @Synchronized
    fun remove(id: String): List<RestoreStep> = plans.remove(id).orEmpty().also { save() }

    /** Forgets plans of deleted scenarios. */
    @Synchronized
    fun retain(ids: Set<String>) {
        if (plans.keys.retainAll(ids)) save()
    }

    private fun save() {
        val context = appContext ?: return
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit { putString(KEY_PLANS, encode(plans)) }
    }

    internal fun encode(plans: Map<String, List<RestoreStep>>): String = JSONObject().apply {
        plans.forEach { (id, steps) ->
            put(
                id,
                JSONArray().apply {
                    steps.forEach { step ->
                        put(
                            JSONObject()
                                .put("applied", ScenarioCodec.encodeAction(step.applied))
                                .put("previous", ScenarioCodec.encodeAction(step.previous)),
                        )
                    }
                },
            )
        }
    }.toString()

    internal fun decode(text: String): Map<String, List<RestoreStep>> = runCatching {
        val json = JSONObject(text)
        json.keys().asSequence().associateWith { id ->
            val array = json.getJSONArray(id)
            (0 until array.length()).mapNotNull { index ->
                val item = array.getJSONObject(index)
                val applied = ScenarioCodec.decodeAction(item.getJSONObject("applied")) ?: return@mapNotNull null
                val previous = ScenarioCodec.decodeAction(item.getJSONObject("previous")) ?: return@mapNotNull null
                RestoreStep(applied, previous)
            }
        }.filterValues { it.isNotEmpty() }
    }.getOrDefault(emptyMap())
}
