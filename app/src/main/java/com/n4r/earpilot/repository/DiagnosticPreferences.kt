package com.n4r.earpilot.repository

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import com.n4r.earpilot.protocol.HearingEar
import com.n4r.earpilot.protocol.HearingProfile
import com.n4r.earpilot.protocol.HearingProfileLibrary
import com.n4r.earpilot.protocol.HearingProfileLibraryCodec
import com.n4r.earpilot.protocol.HardwareDiagnosticResult
import com.n4r.earpilot.protocol.HearingThreshold
import com.n4r.earpilot.protocol.TlCapabilities
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.transport.TransportMode
import com.n4r.earpilot.util.AppLog
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Persistent connection and headset state, kept separate from transport orchestration. */
@Singleton
class DiagnosticPreferences @Inject constructor(
    @ApplicationContext context: Context,
    private val appLog: AppLog,
) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    val rememberedDeviceAddress: String?
        get() = preferences.getString(KEY_DEVICE_ADDRESS, null)

    val rememberedDeviceAddresses: Flow<String?> = callbackFlow {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_DEVICE_ADDRESS) trySend(rememberedDeviceAddress)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(rememberedDeviceAddress)
        awaitClose {
            preferences.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }.distinctUntilChanged()

    val autoReconnect: Boolean
        get() = preferences.getBoolean(KEY_AUTO_RECONNECT, true)

    val showRawLogs: Boolean
        get() = preferences.getBoolean(KEY_SHOW_RAW_LOGS, false)

    val separateFindWearRestorePending: Boolean
        get() = preferences.getBoolean(KEY_SEPARATE_FIND_WEAR_RESTORE_PENDING, false)

    val hardwareFindStopPending: Boolean
        get() = preferences.getBoolean(KEY_HARDWARE_FIND_STOP_PENDING, false)

    fun saveRememberedDevice(address: String) {
        preferences.edit { putString(KEY_DEVICE_ADDRESS, address) }
    }

    fun forgetDevice(address: String?) {
        preferences.edit {
            remove(KEY_DEVICE_ADDRESS)
            remove(KEY_COMPANION_ASSOCIATION_DECLINED)
            if (!address.isNullOrBlank()) {
                remove(protocolFamilyKey(address))
                remove(hearingProfileKey(address))
                remove(hearingProfilesKey(address))
                remove(firstConnectedAtKey(address))
                remove(tlCapabilitiesKey(address))
                remove(hardwareDiagnosticsKey(address))
                remove(hardwareDiagnosticsAtKey(address))
                remove(batchNotificationUnsupportedKey(address))
            }
        }
    }

    /** True when the user dismissed the system companion-pairing prompt for this headset. */
    fun isCompanionAssociationDeclined(address: String): Boolean =
        preferences.getString(KEY_COMPANION_ASSOCIATION_DECLINED, null)
            .equals(address, ignoreCase = true)

    fun saveCompanionAssociationDeclined(address: String) {
        preferences.edit { putString(KEY_COMPANION_ASSOCIATION_DECLINED, address.uppercase()) }
    }

    fun isBatchNotificationRegistrationUnsupported(address: String): Boolean =
        preferences.getBoolean(batchNotificationUnsupportedKey(address), false)

    fun saveBatchNotificationRegistrationUnsupported(address: String) {
        preferences.edit { putBoolean(batchNotificationUnsupportedKey(address), true) }
    }

    fun saveAutoReconnect(enabled: Boolean) {
        preferences.edit { putBoolean(KEY_AUTO_RECONNECT, enabled) }
    }

    fun saveShowRawLogs(enabled: Boolean) {
        preferences.edit { putBoolean(KEY_SHOW_RAW_LOGS, enabled) }
    }

    fun saveSeparateFindWearRestorePending(pending: Boolean) {
        preferences.edit {
            if (pending) {
                putBoolean(KEY_SEPARATE_FIND_WEAR_RESTORE_PENDING, true)
            } else {
                remove(KEY_SEPARATE_FIND_WEAR_RESTORE_PENDING)
            }
        }
    }

    fun saveHardwareFindStopPending(pending: Boolean) {
        preferences.edit {
            if (pending) {
                putBoolean(KEY_HARDWARE_FIND_STOP_PENDING, true)
            } else {
                remove(KEY_HARDWARE_FIND_STOP_PENDING)
            }
        }
    }

    fun saveProtocolFamily(address: String, family: ProtocolFamily) {
        preferences.edit { putString(protocolFamilyKey(address), family.name) }
    }

    fun loadProtocolFamily(address: String?, mode: TransportMode): ProtocolFamily {
        familyForTransport(mode).takeIf { it != ProtocolFamily.UNKNOWN }?.let { return it }
        if (address.isNullOrBlank()) return ProtocolFamily.UNKNOWN
        val saved = preferences.getString(protocolFamilyKey(address), null)
        return runCatching { saved?.let(ProtocolFamily::valueOf) }.getOrNull() ?: ProtocolFamily.UNKNOWN
    }

    fun saveTlCapabilities(address: String, capabilities: TlCapabilities) {
        if (address.isBlank()) return
        preferences.edit {
            putString(tlCapabilitiesKey(address), TlCapabilitiesCacheCodec.encode(capabilities))
        }
    }

    fun loadTlCapabilities(address: String?): TlCapabilities? {
        if (address.isNullOrBlank()) return null
        val encoded = preferences.getString(tlCapabilitiesKey(address), null) ?: return null
        return TlCapabilitiesCacheCodec.decode(encoded).also { decoded ->
            if (decoded == null) {
                appLog.error("Saved TL capability map could not be parsed for $address")
                preferences.edit { remove(tlCapabilitiesKey(address)) }
            }
        }
    }

    fun saveHardwareDiagnosticResults(address: String, results: List<HardwareDiagnosticResult>) {
        if (address.isBlank()) return
        preferences.edit {
            if (results.isEmpty()) {
                remove(hardwareDiagnosticsKey(address))
                remove(hardwareDiagnosticsAtKey(address))
            } else {
                putString(hardwareDiagnosticsKey(address), HardwareDiagnosticResultsCodec.encode(results))
                putLong(hardwareDiagnosticsAtKey(address), System.currentTimeMillis())
            }
        }
    }

    fun loadHardwareDiagnosticsAt(address: String?): Long? {
        if (address.isNullOrBlank()) return null
        return preferences.getLong(hardwareDiagnosticsAtKey(address), 0L).takeIf { it > 0L }
    }

    fun loadHardwareDiagnosticResults(address: String?): List<HardwareDiagnosticResult> {
        if (address.isNullOrBlank()) return emptyList()
        val encoded = preferences.getString(hardwareDiagnosticsKey(address), null) ?: return emptyList()
        return HardwareDiagnosticResultsCodec.decode(encoded)
    }

    fun saveHearingProfileLibrary(address: String, library: HearingProfileLibrary) {
        preferences.edit {
            putString(hearingProfilesKey(address), HearingProfileLibraryCodec.encode(library))
        }
    }

    fun loadHearingProfileLibrary(address: String?): HearingProfileLibrary {
        if (address.isNullOrBlank()) return HearingProfileLibrary()
        preferences.getString(hearingProfilesKey(address), null)?.let { encoded ->
            return runCatching { HearingProfileLibraryCodec.decode(encoded) }.getOrElse {
                appLog.error("Saved hearing profile library could not be parsed: ${it.message}")
                HearingProfileLibrary()
            }
        }
        val legacy = preferences.getString(hearingProfileKey(address), null) ?: return HearingProfileLibrary()
        return runCatching {
            val parts = legacy.split('|', limit = 3)
            val thresholds = parts[2].split(';').map { entry ->
                val fields = entry.split(',')
                HearingThreshold(
                    ear = HearingEar.entries.first { it.rawValue == fields[0].toInt() },
                    frequencyId = fields[1].toInt(),
                    dbValue = fields[2].toInt(),
                )
            }
            val profile = HearingProfile(
                uid = parts[1].toInt(),
                name = parts[0],
                createdAtMillis = loadFirstConnectedAt(address) ?: System.currentTimeMillis(),
                thresholds = thresholds,
            )
            HearingProfileLibrary(listOf(profile), profile.uid).also { migrated ->
                saveHearingProfileLibrary(address, migrated)
            }
        }.getOrElse {
            appLog.error("Legacy hearing profile could not be migrated: ${it.message}")
            HearingProfileLibrary()
        }
    }

    /** Headsets that have a hearing profile library, including the legacy single-profile key. */
    fun hearingProfileAddresses(): Set<String> =
        preferences.all.keys.mapNotNullTo(sortedSetOf()) { key ->
            when {
                key.startsWith(KEY_HEARING_PROFILES_PREFIX) -> key.removePrefix(KEY_HEARING_PROFILES_PREFIX)
                key.startsWith(KEY_HEARING_PROFILE_PREFIX) -> key.removePrefix(KEY_HEARING_PROFILE_PREFIX)
                else -> null
            }?.uppercase()
        }

    fun ensureFirstConnectedAt(address: String): Long {
        loadFirstConnectedAt(address)?.let { return it }
        return System.currentTimeMillis().also { timestamp ->
            preferences.edit { putLong(firstConnectedAtKey(address), timestamp) }
        }
    }

    fun loadFirstConnectedAt(address: String?): Long? {
        if (address.isNullOrBlank()) return null
        return preferences.getLong(firstConnectedAtKey(address), 0L).takeIf { it > 0L }
    }

    private fun familyForTransport(mode: TransportMode): ProtocolFamily = when (mode) {
        TransportMode.STANDARD_SPP -> ProtocolFamily.UNKNOWN
        TransportMode.AIROHA_SPP -> ProtocolFamily.LD_AIROHA_RACE
        TransportMode.BLE_EXPLORER -> ProtocolFamily.BLE_GATT
    }

    private fun protocolFamilyKey(address: String) =
        "$KEY_PROTOCOL_FAMILY_PREFIX${address.uppercase()}"

    private fun hearingProfileKey(address: String) =
        "$KEY_HEARING_PROFILE_PREFIX${address.uppercase()}"

    private fun hearingProfilesKey(address: String) =
        "$KEY_HEARING_PROFILES_PREFIX${address.uppercase()}"

    private fun firstConnectedAtKey(address: String) =
        "$KEY_FIRST_CONNECTED_AT_PREFIX${address.uppercase()}"

    private fun batchNotificationUnsupportedKey(address: String) =
        "$KEY_BATCH_NOTIFICATION_UNSUPPORTED_PREFIX${address.uppercase()}"

    private fun hardwareDiagnosticsKey(address: String) =
        "$KEY_HARDWARE_DIAGNOSTICS_PREFIX${address.uppercase()}"

    private fun hardwareDiagnosticsAtKey(address: String) =
        "$KEY_HARDWARE_DIAGNOSTICS_AT_PREFIX${address.uppercase()}"

    private fun tlCapabilitiesKey(address: String) =
        "$KEY_TL_CAPABILITIES_PREFIX${address.uppercase()}"

    private companion object {
        const val PREFERENCES_NAME = "rlme_connection"
        const val KEY_DEVICE_ADDRESS = "remembered_device_address"
        const val KEY_AUTO_RECONNECT = "auto_reconnect"
        const val KEY_COMPANION_ASSOCIATION_DECLINED = "companion_association_declined"
        const val KEY_SHOW_RAW_LOGS = "show_raw_logs"
        const val KEY_SEPARATE_FIND_WEAR_RESTORE_PENDING =
            "separate_find_wear_restore_pending"
        const val KEY_HARDWARE_FIND_STOP_PENDING = "hardware_find_stop_pending"
        const val KEY_PROTOCOL_FAMILY_PREFIX = "protocol_family."
        const val KEY_HEARING_PROFILE_PREFIX = "hearing_profile."
        const val KEY_HEARING_PROFILES_PREFIX = "hearing_profiles."
        const val KEY_FIRST_CONNECTED_AT_PREFIX = "first_connected_at."
        const val KEY_TL_CAPABILITIES_PREFIX = "tl_capabilities."
        const val KEY_HARDWARE_DIAGNOSTICS_PREFIX = "hardware_diagnostics."
        const val KEY_HARDWARE_DIAGNOSTICS_AT_PREFIX = "hardware_diagnostics_at."
        const val KEY_BATCH_NOTIFICATION_UNSUPPORTED_PREFIX = "batch_notification_unsupported."
    }
}

internal object TlCapabilitiesCacheCodec {
    private const val VERSION = 1
    private const val SEPARATOR = '|'
    private const val MAX_CAPABILITY_BIT = 4095

    fun encode(capabilities: TlCapabilities): String = buildString {
        append(VERSION)
        append(SEPARATOR)
        append(capabilities.enabledBits.sorted().joinToString(","))
    }

    fun decode(encoded: String): TlCapabilities? {
        val separatorIndex = encoded.indexOf(SEPARATOR)
        if (separatorIndex <= 0) return null
        if (encoded.substring(0, separatorIndex).toIntOrNull() != VERSION) return null
        val payload = encoded.substring(separatorIndex + 1)
        if (payload.isBlank()) return TlCapabilities(emptySet())
        val bits = payload.split(',').map { value ->
            value.toIntOrNull()?.takeIf { it in 0..MAX_CAPABILITY_BIT } ?: return null
        }
        if (bits.size != bits.distinct().size) return null
        return TlCapabilities(bits.toSet())
    }
}

/** Stores the last result of every built-in check as `id,value;id,value`; malformed entries are skipped. */
internal object HardwareDiagnosticResultsCodec {
    fun encode(results: List<HardwareDiagnosticResult>): String =
        results.joinToString(";") { "${it.featureId},${it.value}" }

    fun decode(encoded: String): List<HardwareDiagnosticResult> =
        encoded.split(';').mapNotNull { entry ->
            val fields = entry.split(',')
            val id = fields.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
            val value = fields.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
            if (fields.size != 2 || id !in 1..15) null else HardwareDiagnosticResult(id, value)
        }.distinctBy { it.featureId }
}
