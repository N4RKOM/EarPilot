package com.n4r.earpilot.artwork

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Colour variant of each known headset, by Bluetooth address. The headset reports it over TL (0x010B) and
 * in its Fast Pair advertisement; the picture download uses it to fetch the matching colour.
 */
@Singleton
class HeadsetColorStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val _colors = MutableStateFlow(
        preferences.all.mapNotNull { (address, value) -> (value as? Int)?.let { address to it } }.toMap(),
    )
    val colors: StateFlow<Map<String, Int>> = _colors.asStateFlow()

    fun colorFor(address: String?): Int? = address?.let { _colors.value[key(it)] }

    /** The headset's own report always wins over an earlier advertisement. */
    fun put(address: String, colorId: Int) {
        if (colorId <= 0 || _colors.value[key(address)] == colorId) return
        preferences.edit { putInt(key(address), colorId) }
        _colors.update { it + (key(address) to colorId) }
    }

    fun putIfAbsent(address: String, colorId: Int) {
        if (_colors.value.containsKey(key(address))) return
        put(address, colorId)
    }

    private fun key(address: String) = address.uppercase()

    private companion object {
        const val PREFERENCES_NAME = "headset_colors"
    }
}
