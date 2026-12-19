@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.n4r.earpilot.ui

import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ButtonDefaults
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.scenario.KnownWifiStore
import com.n4r.earpilot.scenario.NearbyWifi
import com.n4r.earpilot.scenario.ScenarioPermissions
import com.n4r.earpilot.scenario.currentWifiSsid
import com.n4r.earpilot.scenario.nearbyWifiFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Picks networks for a Wi-Fi scenario: ones this phone has used (remembered by the app,
 * since Android hides its own saved list) and ones in range now. Ticks start from
 * [selected]; [onConfirm] gets the new list, previously chosen names first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WifiPickerSheet(
    selected: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val current = remember { currentWifiSsid(context)?.also(KnownWifiStore::remember) }
    val known by KnownWifiStore.networks.collectAsStateWithLifecycle()
    var checked by remember { mutableStateOf(selected.map { it.lowercase() }.toSet()) }
    var scanRequest by remember { mutableIntStateOf(0) }
    val locationOn = remember { ScenarioPermissions.locationServicesEnabled(context) }
    val nearby by produceState<List<NearbyWifi>?>(initialValue = null, scanRequest) {
        value = null
        // Cached results may be empty while a fresh scan runs; stop the spinner after a while.
        launch {
            delay(SCAN_SPINNER_MS)
            if (value == null) value = emptyList()
        }
        nearbyWifiFlow(context).collect { list -> if (list.isNotEmpty() || value != null) value = list }
    }
    val recent = known.filterNot { it.ssid.equals(current, ignoreCase = true) }
    val nearbyOnly = nearby.orEmpty().filterNot { network ->
        network.ssid.equals(current, ignoreCase = true) ||
            known.any { it.ssid.equals(network.ssid, ignoreCase = true) }
    }
    val signals = nearby.orEmpty().associate { it.ssid.lowercase() to it.signalLevel }

    fun toggle(ssid: String) {
        val key = ssid.lowercase()
        checked = if (key in checked) checked - key else checked + key
    }

    fun confirm() {
        val shown = listOfNotNull(current) + known.map { it.ssid } + nearby.orEmpty().map { it.ssid }
        val kept = selected.filter { it.lowercase() in checked }
        val added = shown.filter { it.lowercase() in checked && selected.none { s -> s.equals(it, ignoreCase = true) } }
        onConfirm((kept + added).distinctBy { it.lowercase() })
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            // The buttons stay below the list, so a long list of nearby networks never hides them.
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                item {
                    Text(
                        stringResource(R.string.wifi_picker_title),
                        style = MaterialTheme.typography.titleLargeEmphasized,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
                if (current != null) {
                    item { PickerHeader(stringResource(R.string.wifi_picker_current)) }
                    item {
                        WifiPickRow(
                            ssid = current,
                            detail = stringResource(R.string.wifi_picker_connected_now),
                            icon = signalIcon(signals[current.lowercase()] ?: 4),
                            checked = current.lowercase() in checked,
                            onToggle = { toggle(current) },
                        )
                    }
                }
                item {
                    PickerHeader(
                        text = stringResource(R.string.wifi_picker_recent),
                        action = if (recent.isNotEmpty()) {
                            { TextButton(onClick = KnownWifiStore::clear, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.wifi_picker_clear)) } }
                        } else {
                            null
                        },
                    )
                }
                if (recent.isEmpty()) {
                    item { PickerNote(stringResource(R.string.wifi_picker_recent_empty)) }
                }
                items(recent, key = { "recent:" + it.ssid }) { network ->
                    WifiPickRow(
                        ssid = network.ssid,
                        detail = signals[network.ssid.lowercase()]?.let { stringResource(R.string.wifi_picker_in_range) }
                            ?: stringResource(R.string.wifi_picker_last_seen, relativeTime(network.lastSeenMs)),
                        icon = signals[network.ssid.lowercase()]?.let { signalIcon(it) } ?: Symbols.History,
                        checked = network.ssid.lowercase() in checked,
                        onToggle = { toggle(network.ssid) },
                    )
                }
                item {
                    PickerHeader(
                        text = stringResource(R.string.wifi_picker_nearby),
                        action = {
                            if (nearby == null) {
                                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                    LoadingIndicator(Modifier.size(24.dp))
                                }
                            } else {
                                IconButton(onClick = { scanRequest++ }, shapes = IconButtonDefaults.shapes()) {
                                    Icon(Symbols.Refresh, stringResource(R.string.wifi_picker_rescan))
                                }
                            }
                        },
                    )
                }
                if (nearby != null && nearbyOnly.isEmpty()) {
                    item {
                        PickerNote(
                            stringResource(
                                when {
                                    !locationOn -> R.string.wifi_picker_nearby_location_off
                                    nearby.orEmpty().isEmpty() -> R.string.wifi_picker_nearby_empty
                                    else -> R.string.wifi_picker_nearby_all_listed
                                },
                            ),
                        )
                    }
                }
                items(nearbyOnly, key = { "nearby:" + it.ssid }) { network ->
                    WifiPickRow(
                        ssid = network.ssid,
                        detail = null,
                        icon = signalIcon(network.signalLevel),
                        checked = network.ssid.lowercase() in checked,
                        onToggle = { toggle(network.ssid) },
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
                Button(onClick = ::confirm, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.scenario_done)) }
            }
        }
    }
}

@Composable
private fun PickerHeader(text: String, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (action != null) action() else Spacer(Modifier.size(48.dp))
    }
}

@Composable
private fun PickerNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
}

@Composable
private fun WifiPickRow(
    ssid: String,
    detail: String?,
    icon: ImageVector,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(ssid) },
        supportingContent = detail?.let { { Text(it) } },
        trailingContent = { Checkbox(checked = checked, onCheckedChange = null) },
        modifier = Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() }),
    )
}

@Composable
private fun signalIcon(level: Int): ImageVector = when (level) {
    4 -> Symbols.SignalWifi4Bar
    3 -> Symbols.NetworkWifi3Bar
    2 -> Symbols.NetworkWifi2Bar
    1 -> Symbols.NetworkWifi1Bar
    else -> Symbols.SignalWifi0Bar
}

/** "Just now" under a minute; DateUtils would say "0 minutes ago". */
@Composable
internal fun relativeTime(timeMs: Long): String {
    val now = System.currentTimeMillis()
    return if (now - timeMs < DateUtils.MINUTE_IN_MILLIS) {
        stringResource(R.string.time_just_now)
    } else {
        DateUtils.getRelativeTimeSpanString(timeMs, now, DateUtils.MINUTE_IN_MILLIS).toString()
    }
}

private const val SCAN_SPINNER_MS = 5_000L
