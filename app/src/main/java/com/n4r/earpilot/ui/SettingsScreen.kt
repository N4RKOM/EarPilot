package com.n4r.earpilot.ui

import androidx.compose.material3.ButtonDefaults
import com.n4r.earpilot.protocol.byComponent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import com.n4r.earpilot.AppLocales
import com.n4r.earpilot.AppLanguage
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.companion.AncQuickTileService
import com.n4r.earpilot.companion.HeadsetCompanionService
import com.n4r.earpilot.companion.HeadsetWidgetProvider
import com.n4r.earpilot.companion.wmAncCycle
import com.n4r.earpilot.protocol.AncCycle
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.transport.TransportMode
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.viewmodel.MainViewModel
@Composable
internal fun SettingsPage(
    vm: MainViewModel,
    state: TransportState,
    openBle: () -> Unit,
    openLogs: () -> Unit,
    openAbout: () -> Unit,
    requestNotificationAccess: () -> Unit,
) {
    val context = LocalContext.current
    val uiPreferences by UiPreferences.state.collectAsStateWithLifecycle()
    val quickTileLabel = stringResource(R.string.quick_tile_label)
    val widgetManualMessage = stringResource(R.string.settings_widget_manual)
    val tileAddedMessage = stringResource(R.string.settings_tile_added)
    val tileManualMessage = stringResource(R.string.settings_tile_manual)
    val tileManualNamedMessage = stringResource(R.string.settings_tile_manual_named)
    val mode by vm.mode.collectAsStateWithLifecycle()
    val autoReconnect by vm.autoReconnect.collectAsStateWithLifecycle()
    val artworkDownloadsEnabled by vm.artworkDownloadsEnabled.collectAsStateWithLifecycle()
    val headsetState by vm.tlState.collectAsStateWithLifecycle()
    val wmState by vm.wmState.collectAsStateWithLifecycle()
    val protocolFamily by vm.protocolFamily.collectAsStateWithLifecycle()
    val quickTileAncCycle = when (protocolFamily) {
        ProtocolFamily.TL_OPPO_V1 -> headsetState.ancCycle
        ProtocolFamily.WM_SIMPLE_SPP -> wmAncCycle(wmState.ancCycleMask)
        else -> null
    }
    val quickTileHoldAvailable = quickTileAncCycle == AncCycle.ALL
    val exportBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BACKUP_MIME_TYPE),
    ) { uri -> uri?.let(vm::exportSettings) }
    val importBackup = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(vm::importSettings) }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            SettingsSectionTitle(stringResource(R.string.settings_connection))
        }
        item {
            RlmeSegmentedGroup {
                item {
                    RlmeToggleRow(
                        title = stringResource(R.string.settings_auto_reconnect),
                        description = stringResource(R.string.settings_auto_reconnect_detail),
                        checked = autoReconnect,
                        onCheckedChange = vm::setAutoReconnect,
                        leadingContent = { Icon(Symbols.Sync, null) },
                    )
                }
                if (state !is TransportState.Disconnected) {
                    item {
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            headlineContent = { Text(stringResource(R.string.settings_disconnect)) },
                            supportingContent = { Text(state.label()) },
                            leadingContent = { Icon(Symbols.LinkOff, null) },
                            modifier = Modifier.clickable { vm.disconnect() },
                        )
                    }
                }
            }
        }
        val firmware = headsetState.firmwareVersions.byComponent().filter { it.firmware != null }
        if (firmware.isNotEmpty()) {
            item { SettingsSectionTitle(stringResource(R.string.settings_device)) }
            item {
                RlmeCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        firmware.forEach { component ->
                            InfoRow(localizedComponentName(component.deviceType), component.firmware.orEmpty())
                        }
                    }
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.settings_companion_section)) }
        item {
            RlmeSegmentedGroup {
                item {
                    RlmeToggleRow(
                        title = stringResource(R.string.settings_background_service),
                        description = stringResource(
                            if (uiPreferences.backgroundService) {
                                R.string.settings_background_service_enabled
                            } else {
                                R.string.settings_background_service_disabled
                            },
                        ),
                        checked = uiPreferences.backgroundService,
                        onCheckedChange = { enabled ->
                            UiPreferences.setBackgroundService(enabled)
                            if (enabled) {
                                HeadsetCompanionService.start(context)
                            } else {
                                HeadsetCompanionService.stop(context)
                            }
                        },
                        leadingContent = { Icon(Symbols.PowerSettingsNew, null) },
                    )
                }
                if (uiPreferences.backgroundService) {
                    item {
                        SettingsNavigationRow(
                            icon = Symbols.NotificationsActive,
                            title = stringResource(R.string.settings_notification),
                            description = stringResource(R.string.settings_notification_detail),
                            onClick = {
                                HeadsetCompanionService.start(context)
                                requestNotificationAccess()
                            },
                        )
                    }
                }
                if (uiPreferences.backgroundService) {
                    item {
                        RlmeToggleRow(
                            title = stringResource(R.string.settings_fast_discovery),
                            description = stringResource(R.string.settings_fast_discovery_detail),
                            checked = uiPreferences.fastDiscovery,
                            onCheckedChange = UiPreferences::setFastDiscovery,
                            leadingContent = { Icon(Symbols.BluetoothConnected, null) },
                        )
                    }
                    item {
                        RlmeToggleRow(
                            title = stringResource(R.string.settings_lost_earbud_reminder),
                            description = stringResource(R.string.settings_lost_earbud_reminder_detail),
                            checked = uiPreferences.lostEarbudReminder,
                            onCheckedChange = { enabled ->
                                UiPreferences.setLostEarbudReminder(enabled)
                                if (!enabled) HeadsetCompanionService.dismissLostEarbudAlert(context)
                            },
                            leadingContent = { Icon(Symbols.WarningAmber, null) },
                        )
                    }
                }
                item {
                    SettingsNavigationRow(
                        icon = Symbols.Widgets,
                        title = stringResource(R.string.settings_add_widget),
                        description = stringResource(R.string.settings_add_widget_detail),
                        onClick = {
                            val manager = AppWidgetManager.getInstance(context)
                            if (manager.isRequestPinAppWidgetSupported) {
                                manager.requestPinAppWidget(
                                    ComponentName(context, HeadsetWidgetProvider::class.java),
                                    null,
                                    null,
                                )
                            } else {
                                Toast.makeText(context, widgetManualMessage, Toast.LENGTH_LONG).show()
                            }
                        },
                    )
                }
                item {
                    SettingsNavigationRow(
                        icon = Symbols.Dashboard,
                        title = stringResource(R.string.settings_add_tile),
                        description = stringResource(R.string.settings_add_tile_detail),
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                context.getSystemService(StatusBarManager::class.java)?.requestAddTileService(
                                    ComponentName(context, AncQuickTileService::class.java),
                                    quickTileLabel,
                                    Icon.createWithResource(context, R.drawable.ic_companion_anc),
                                    context.mainExecutor,
                                ) { result ->
                                    val message = if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                                        result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
                                    ) tileAddedMessage else tileManualMessage
                                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                }
                            } else {
                                Toast.makeText(context, tileManualNamedMessage, Toast.LENGTH_LONG).show()
                            }
                        },
                    )
                }
                item {
                    RlmeToggleRow(
                        title = stringResource(R.string.settings_tile_hold_to_switch),
                        description = stringResource(
                            when {
                                !quickTileHoldAvailable -> R.string.settings_tile_hold_unavailable
                                uiPreferences.quickTileHoldToSwitch -> R.string.settings_tile_hold_enabled
                                else -> R.string.settings_tile_hold_disabled
                            },
                        ),
                        checked = quickTileHoldAvailable && uiPreferences.quickTileHoldToSwitch,
                        enabled = quickTileHoldAvailable,
                        onCheckedChange = UiPreferences::setQuickTileHoldToSwitch,
                        leadingContent = { Icon(Symbols.TouchApp, null) },
                    )
                }
            }
        }
        if (uiPreferences.advancedMode) {
            item { SettingsSectionTitle(stringResource(R.string.settings_diagnostics)) }
            item {
                RlmeSegmentedGroup {
                    item {
                        TransportSettingRow(
                            mode = TransportMode.STANDARD_SPP,
                            selected = mode == TransportMode.STANDARD_SPP,
                            title = stringResource(R.string.settings_standard_spp_title),
                            description = stringResource(R.string.settings_standard_spp_detail),
                            onClick = { vm.selectMode(TransportMode.STANDARD_SPP) },
                        )
                    }
                    item {
                        TransportSettingRow(
                            mode = TransportMode.AIROHA_SPP,
                            selected = mode == TransportMode.AIROHA_SPP,
                            title = stringResource(R.string.settings_airoha_title),
                            description = stringResource(R.string.settings_airoha_detail),
                            onClick = { vm.selectMode(TransportMode.AIROHA_SPP) },
                        )
                    }
                    item {
                        SettingsNavigationRow(
                            icon = Symbols.BluetoothSearching,
                            title = "BLE Explorer",
                            description = stringResource(R.string.settings_ble_detail),
                            onClick = openBle,
                        )
                    }
                    item {
                        SettingsNavigationRow(
                            icon = Symbols.ReceiptLong,
                            title = stringResource(R.string.settings_logs),
                            description = stringResource(R.string.settings_logs_detail),
                            onClick = openLogs,
                        )
                    }
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.settings_appearance)) }
        item {
            RlmeSegmentedGroup {
                item {
                    LanguageSettingsRow()
                }
                item {
                    RlmeToggleRow(
                        title = stringResource(R.string.settings_brand_colors),
                        description = stringResource(R.string.settings_brand_colors_detail),
                        checked = !uiPreferences.dynamicColor,
                        onCheckedChange = { UiPreferences.setDynamicColor(!it) },
                        leadingContent = { Icon(Symbols.Palette, null) },
                    )
                }
                item {
                    RlmeToggleRow(
                        title = stringResource(R.string.settings_headset_card_style),
                        description = stringResource(R.string.settings_headset_card_style_detail),
                        checked = uiPreferences.headsetCardStyle,
                        onCheckedChange = UiPreferences::setHeadsetCardStyle,
                        leadingContent = { Icon(Symbols.ViewAgenda, null) },
                    )
                }
                item {
                    NotificationStyleSettingsRow(uiPreferences.notificationCardStyle)
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.settings_data)) }
        item {
            RlmeSegmentedGroup {
                item {
                    RlmeToggleRow(
                        title = stringResource(R.string.settings_artwork_downloads),
                        description = stringResource(R.string.settings_artwork_downloads_detail),
                        checked = artworkDownloadsEnabled,
                        onCheckedChange = vm::setArtworkDownloadsEnabled,
                        leadingContent = { Icon(Symbols.CloudDownload, null) },
                    )
                }
                item {
                    SettingsNavigationRow(
                        icon = Symbols.Backup,
                        title = stringResource(R.string.settings_backup_export),
                        description = stringResource(R.string.settings_backup_export_detail),
                        onClick = { exportBackup.launch(backupFileName()) },
                    )
                }
                item {
                    SettingsNavigationRow(
                        icon = Symbols.Restore,
                        title = stringResource(R.string.settings_backup_import),
                        description = stringResource(R.string.settings_backup_import_detail),
                        onClick = { importBackup.launch(arrayOf(BACKUP_MIME_TYPE, "application/octet-stream")) },
                    )
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.settings_app)) }
        item {
            RlmeSegmentedGroup {
                item {
                    RlmeToggleRow(
                        title = stringResource(R.string.settings_advanced),
                        description = stringResource(R.string.settings_advanced_detail),
                        checked = uiPreferences.advancedMode,
                        onCheckedChange = { enabled ->
                            UiPreferences.setAdvancedMode(enabled)
                            if (!enabled && mode != TransportMode.STANDARD_SPP) {
                                vm.selectMode(TransportMode.STANDARD_SPP)
                            }
                        },
                        leadingContent = { Icon(Symbols.DeveloperMode, null) },
                    )
                }
                item {
                    SettingsNavigationRow(
                        icon = Symbols.Info,
                        title = stringResource(R.string.settings_about),
                        description = stringResource(R.string.settings_about_detail),
                        onClick = openAbout,
                    )
                }
            }
        }
    }

}
private const val BACKUP_MIME_TYPE = "text/plain"

private fun backupFileName(): String =
    "rlme-connect-backup-${java.time.LocalDate.now()}.txt"

@Composable
internal fun TransportSettingRow(
    mode: TransportMode,
    selected: Boolean,
    title: String,
    description: String,
    onClick: () -> Unit,
) {
    RlmeRadioRow(
        title = title,
        description = description,
        selected = selected,
        onClick = onClick,
        status = if (mode == TransportMode.STANDARD_SPP) stringResource(R.string.settings_default) else null,
    )
}

@Composable
internal fun SettingsSectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLargeEmphasized)
}

@Composable
private fun LanguageSettingsRow() {
    val context = LocalContext.current
    // Changing the language restarts the activity, so the value read here is always current.
    val current = remember { AppLocales.current(context) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    SettingsNavigationRow(
        icon = Symbols.Language,
        title = stringResource(R.string.settings_language),
        description = languageName(current),
        onClick = { choosing = true },
    )
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            icon = { Icon(Symbols.Language, null) },
            title = { Text(stringResource(R.string.settings_language)) },
            text = {
                Column(Modifier.selectableGroup()) {
                    AppLanguage.entries.forEach { language ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(
                                    selected = language == current,
                                    role = Role.RadioButton,
                                    onClick = {
                                        choosing = false
                                        context.findActivity()?.let { AppLocales.set(it, language) }
                                    },
                                ),
                        ) {
                            RadioButton(selected = language == current, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(languageName(language), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosing = false }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/** Languages are named in themselves, so a user who picked the wrong one can find theirs. */
@Composable
private fun languageName(language: AppLanguage): String = when (language) {
    AppLanguage.SYSTEM -> stringResource(R.string.settings_language_system)
    AppLanguage.RUSSIAN -> "Русский"
    AppLanguage.ENGLISH -> "English"
}

@Composable
internal fun SettingsNavigationRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    description: String,
    onClick: () -> Unit,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        leadingContent = { Icon(icon, null) },
        trailingContent = { Icon(Symbols.ChevronRight, null) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
