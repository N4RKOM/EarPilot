package com.n4r.earpilot.backup

import com.n4r.earpilot.protocol.HearingProfile
import com.n4r.earpilot.protocol.HearingProfileLibrary
import com.n4r.earpilot.protocol.HearingProfileLibraryCodec
import java.util.Base64

/**
 * App data that cannot be read back from the earbuds. Hearing profiles are keyed by
 * the headset MAC address, which stays the same on a new phone.
 */
data class SettingsBackup(
    val settings: Map<String, Boolean> = emptyMap(),
    val hearingLibraries: Map<String, HearingProfileLibrary> = emptyMap(),
    /** The scenario list in its own JSON format, or null when there are none. */
    val scenariosJson: String? = null,
)

/**
 * Versioned line format: `setting.<key>=true|false` and `hearing.<MAC>=<base64url>`,
 * where the hearing value is the existing per-device library encoding.
 */
object SettingsBackupCodec {
    private const val HEADER = "EarPilot backup v1"

    // Backups made before the app was renamed.
    private const val LEGACY_HEADER = "RLME Connect backup v1"
    private const val SETTING_PREFIX = "setting."
    private const val HEARING_PREFIX = "hearing."
    private const val SCENARIOS_KEY = "scenarios"
    private val macAddress = Regex("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$")

    fun encode(backup: SettingsBackup): String = buildString {
        appendLine(HEADER)
        backup.settings.toSortedMap().forEach { (key, value) ->
            appendLine("$SETTING_PREFIX$key=$value")
        }
        backup.hearingLibraries.toSortedMap().forEach { (address, library) ->
            val encoded = HearingProfileLibraryCodec.encode(library).toByteArray(Charsets.UTF_8)
            appendLine("$HEARING_PREFIX${address.uppercase()}=${base64.encodeToString(encoded)}")
        }
        backup.scenariosJson?.let { json ->
            appendLine("$SCENARIOS_KEY=${base64.encodeToString(json.toByteArray(Charsets.UTF_8))}")
        }
    }

    fun decode(text: String): SettingsBackup {
        val lines = text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        require(lines.firstOrNull() in setOf(HEADER, LEGACY_HEADER)) {
            "Файл не является резервной копией EarPilot"
        }
        val settings = linkedMapOf<String, Boolean>()
        val hearing = linkedMapOf<String, HearingProfileLibrary>()
        var scenarios: String? = null
        lines.drop(1).forEach { line ->
            val key = line.substringBefore('=', missingDelimiterValue = "")
            val value = line.substringAfter('=', missingDelimiterValue = "")
            require(key.isNotEmpty()) { "Повреждённая строка резервной копии" }
            when {
                key.startsWith(SETTING_PREFIX) -> {
                    settings[key.removePrefix(SETTING_PREFIX)] = value.toBooleanStrictOrNull()
                        ?: throw IllegalArgumentException("Повреждённое значение настройки")
                }
                key.startsWith(HEARING_PREFIX) -> {
                    val address = key.removePrefix(HEARING_PREFIX).uppercase()
                    require(macAddress.matches(address)) { "Повреждённый адрес наушников" }
                    val decoded = runCatching { base64Decoder.decode(value).toString(Charsets.UTF_8) }
                        .getOrElse { throw IllegalArgumentException("Повреждённый профиль слуха", it) }
                    hearing[address] = HearingProfileLibraryCodec.decode(decoded)
                }
                key == SCENARIOS_KEY -> {
                    scenarios = runCatching { base64Decoder.decode(value).toString(Charsets.UTF_8) }
                        .getOrElse { throw IllegalArgumentException("Повреждённые сценарии", it) }
                }
                // Unknown entries from a newer app version are skipped, not rejected.
                else -> Unit
            }
        }
        return SettingsBackup(settings, hearing, scenarios)
    }

    /**
     * Adds imported profiles without discarding local ones. The local selection wins so
     * an import never silently changes the profile applied to the earbuds.
     */
    fun mergeHearingLibraries(
        existing: HearingProfileLibrary,
        imported: HearingProfileLibrary,
        maxProfiles: Int,
    ): HearingProfileLibrary {
        val localUids = existing.profiles.mapTo(mutableSetOf(), HearingProfile::uid)
        val profiles = (existing.profiles + imported.profiles.filterNot { it.uid in localUids })
            .sortedByDescending(HearingProfile::createdAtMillis)
            .take(maxProfiles)
        val keptUids = profiles.mapTo(mutableSetOf(), HearingProfile::uid)
        val selected = existing.selectedUid?.takeIf { it in keptUids }
            ?: imported.selectedUid?.takeIf { it in keptUids }
        return HearingProfileLibrary(profiles = profiles, selectedUid = selected)
    }

    private val base64 = Base64.getUrlEncoder().withoutPadding()
    private val base64Decoder = Base64.getUrlDecoder()
}
