package com.n4r.earpilot.backup

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import com.n4r.earpilot.artwork.ArtworkDownloadPreferences
import com.n4r.earpilot.companion.HeadsetCompanionService
import com.n4r.earpilot.repository.DiagnosticRepository
import com.n4r.earpilot.scenario.ScenarioCodec
import com.n4r.earpilot.scenario.ScenarioMonitor
import com.n4r.earpilot.scenario.ScenarioStore
import com.n4r.earpilot.ui.UiPreferences
import com.n4r.earpilot.util.runSuspendCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** Exports and restores app settings and hearing profiles through a user-chosen file. */
@Singleton
class SettingsBackupManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: DiagnosticRepository,
    private val artworkDownloadPreferences: ArtworkDownloadPreferences,
) {
    suspend fun export(uri: Uri): Result<Unit> = runSuspendCatching {
        val backup = withContext(Dispatchers.Main) {
            SettingsBackup(
                settings = currentSettings(),
                hearingLibraries = repository.exportHearingLibraries(),
                scenariosJson = ScenarioStore.scenarios.value.takeIf { it.isNotEmpty() }?.let(ScenarioCodec::encode),
            )
        }
        val bytes = SettingsBackupCodec.encode(backup).toByteArray(Charsets.UTF_8)
        withContext(Dispatchers.IO) {
            val output = context.contentResolver.openOutputStream(uri, "wt")
                ?: error("Не удалось открыть файл для записи")
            output.use { it.write(bytes) }
        }
    }

    /** Returns the number of hearing profiles added from the file. */
    suspend fun import(uri: Uri): Result<Int> = runSuspendCatching {
        val text = withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(uri)
                ?: error("Не удалось открыть файл")
            input.use { stream -> stream.readLimited(MAX_BACKUP_BYTES).toString(Charsets.UTF_8) }
        }
        // Decode fully before changing anything, so a damaged file leaves settings intact.
        val backup = SettingsBackupCodec.decode(text)
        val scenarios = backup.scenariosJson?.let(ScenarioCodec::decode).orEmpty()
        withContext(Dispatchers.Main) {
            applySettings(backup.settings)
            if (ScenarioStore.merge(scenarios) > 0) ScenarioMonitor.refreshSensors()
            repository.importHearingLibraries(backup.hearingLibraries)
        }
    }

    private fun currentSettings(): Map<String, Boolean> {
        val ui = UiPreferences.state.value
        return mapOf(
            KEY_ADVANCED_MODE to ui.advancedMode,
            KEY_DYNAMIC_COLOR to ui.dynamicColor,
            KEY_FAST_DISCOVERY to ui.fastDiscovery,
            KEY_LOST_EARBUD_REMINDER to ui.lostEarbudReminder,
            KEY_QUICK_TILE_HOLD_TO_SWITCH to ui.quickTileHoldToSwitch,
            KEY_BACKGROUND_SERVICE to ui.backgroundService,
            KEY_AUTO_RECONNECT to repository.autoReconnect.value,
            KEY_SHOW_RAW_LOGS to repository.showRawLogs.value,
            KEY_ARTWORK_DOWNLOADS to artworkDownloadPreferences.enabled.value,
        )
    }

    private fun applySettings(settings: Map<String, Boolean>) {
        settings[KEY_ADVANCED_MODE]?.let(UiPreferences::setAdvancedMode)
        settings[KEY_DYNAMIC_COLOR]?.let(UiPreferences::setDynamicColor)
        settings[KEY_FAST_DISCOVERY]?.let(UiPreferences::setFastDiscovery)
        settings[KEY_LOST_EARBUD_REMINDER]?.let(UiPreferences::setLostEarbudReminder)
        settings[KEY_QUICK_TILE_HOLD_TO_SWITCH]?.let(UiPreferences::setQuickTileHoldToSwitch)
        settings[KEY_AUTO_RECONNECT]?.let(repository::setAutoReconnect)
        settings[KEY_SHOW_RAW_LOGS]?.let(repository::setShowRawLogs)
        settings[KEY_ARTWORK_DOWNLOADS]?.let(artworkDownloadPreferences::setEnabled)
        settings[KEY_BACKGROUND_SERVICE]?.let { enabled ->
            if (enabled == UiPreferences.state.value.backgroundService) return@let
            UiPreferences.setBackgroundService(enabled)
            if (enabled) HeadsetCompanionService.start(context) else HeadsetCompanionService.stop(context)
        }
    }

    private fun java.io.InputStream.readLimited(maxBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            check(output.size() + read <= maxBytes) { "Файл резервной копии слишком большой" }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private companion object {
        const val MAX_BACKUP_BYTES = 1024 * 1024
        const val KEY_ADVANCED_MODE = "ui.advanced_mode"
        const val KEY_DYNAMIC_COLOR = "ui.dynamic_color"
        const val KEY_FAST_DISCOVERY = "ui.fast_discovery"
        const val KEY_LOST_EARBUD_REMINDER = "ui.lost_earbud_reminder"
        const val KEY_QUICK_TILE_HOLD_TO_SWITCH = "ui.quick_tile_hold_to_switch"
        const val KEY_BACKGROUND_SERVICE = "ui.background_service"
        const val KEY_AUTO_RECONNECT = "connection.auto_reconnect"
        const val KEY_SHOW_RAW_LOGS = "diagnostics.show_raw_logs"
        const val KEY_ARTWORK_DOWNLOADS = "artwork.downloads"
    }
}
