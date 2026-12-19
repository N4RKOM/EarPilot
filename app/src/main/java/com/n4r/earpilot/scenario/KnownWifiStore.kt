package com.n4r.earpilot.scenario

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class KnownWifi(val ssid: String, val lastSeenMs: Long)

/**
 * Wi-Fi networks the phone has been connected to, remembered by this app. Android 10+ hides
 * the system list of saved networks, so this is what the scenario editor offers instead.
 * Names stay on the phone.
 */
object KnownWifiStore {
    private const val PREFERENCES = "known_wifi"
    private const val KEY_NETWORKS = "networks_json"
    const val MAX_NETWORKS = 30

    private val _networks = MutableStateFlow<List<KnownWifi>>(emptyList())

    /** Most recently seen first. */
    val networks: StateFlow<List<KnownWifi>> = _networks.asStateFlow()

    private var appContext: Context? = null

    fun initialize(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        val stored = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getString(KEY_NETWORKS, null)
        _networks.value = stored?.let(::decode).orEmpty()
    }

    /** Remembers [ssid] as seen now; ignores blanks. */
    fun remember(ssid: String?, nowMs: Long = System.currentTimeMillis()) {
        val name = normalizeSsid(ssid)?.takeIf { it.isNotEmpty() } ?: return
        val updated = rememberedList(_networks.value, name, nowMs)
        if (updated == _networks.value) return
        save(updated)
    }

    fun forget(ssid: String) = save(_networks.value.filterNot { it.ssid.equals(ssid, ignoreCase = true) })

    fun clear() = save(emptyList())

    private fun save(list: List<KnownWifi>) {
        val context = appContext ?: return
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putString(KEY_NETWORKS, encode(list))
        }
        _networks.value = list
    }

    private fun encode(list: List<KnownWifi>): String = JSONArray().apply {
        list.forEach { put(JSONObject().put("ssid", it.ssid).put("seen", it.lastSeenMs)) }
    }.toString()

    private fun decode(text: String): List<KnownWifi> = runCatching {
        val array = JSONArray(text)
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            KnownWifi(item.getString("ssid"), item.optLong("seen"))
        }
    }.getOrDefault(emptyList())
}

/**
 * Moves [ssid] to the top with a fresh time. A network seen within the last minute keeps its
 * entry untouched, so repeated callbacks do not rewrite the preferences.
 */
internal fun rememberedList(list: List<KnownWifi>, ssid: String, nowMs: Long): List<KnownWifi> {
    val existing = list.firstOrNull { it.ssid.equals(ssid, ignoreCase = true) }
    if (existing != null && list.first() === existing && nowMs - existing.lastSeenMs < 60_000L) return list
    return (listOf(KnownWifi(existing?.ssid ?: ssid, nowMs)) + list.filterNot { it === existing })
        .take(KnownWifiStore.MAX_NETWORKS)
}
