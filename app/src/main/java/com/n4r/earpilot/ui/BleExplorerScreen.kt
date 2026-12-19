package com.n4r.earpilot.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.transport.*
import com.n4r.earpilot.viewmodel.MainViewModel

@Composable
internal fun BlePage(vm: MainViewModel, state: TransportState) {
    val mode by vm.mode.collectAsStateWithLifecycle()
    val ready = state as? TransportState.Ready
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(stringResource(R.string.ble_services_title), style = MaterialTheme.typography.headlineSmall) }
        if (mode != TransportMode.BLE_EXPLORER) {
            item {
                EmptyState(
                    stringResource(R.string.ble_not_selected),
                    stringResource(R.string.ble_not_selected_detail),
                )
            }
        } else if (ready == null) {
            item {
                EmptyState(
                    stringResource(R.string.ble_gatt_empty),
                    stringResource(R.string.ble_gatt_empty_detail),
                )
            }
        }
        ready?.services?.forEach { service ->
            item { Text(service.uuid.toString(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleSmall) }
            items(service.characteristics, key = { "${it.serviceUuid}/${it.uuid}" }) { characteristic ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(characteristic.uuid.toString(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (characteristic.canRead) PropertyChip("READ")
                            if (characteristic.canWrite) PropertyChip("WRITE")
                            if (characteristic.canNotify) PropertyChip("NOTIFY")
                            if (characteristic.canIndicate) PropertyChip("INDICATE")
                        }
                        if (characteristic.canNotify || characteristic.canIndicate) {
                            FilledTonalButton(onClick = { vm.enableNotifications(characteristic.serviceUuid, characteristic.uuid) }, modifier = Modifier.fillMaxWidth(), shapes = ButtonDefaults.shapes()) { Icon(Symbols.NotificationsActive, null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.ble_enable_notifications)) }
                        }
                        if (characteristic.canWrite) Text(stringResource(R.string.ble_write_disabled_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun PropertyChip(text: String) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
