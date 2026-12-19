package com.n4r.earpilot.ui

import androidx.compose.material3.ButtonDefaults
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.companion.HeadsetCompanionStore
import com.n4r.earpilot.companion.NO_HEADSET_PLACEHOLDER
import com.n4r.earpilot.companion.REMEMBERED_HEADSET_PLACEHOLDER
import com.n4r.earpilot.companion.forDevice
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.viewmodel.MainViewModel

/**
 * The headset name in the top bar; it opens the headset switcher, which spells the status out.
 * [connection] adds a status dot after the name; null when no headset is set up.
 */
@Composable
internal fun HeadsetSwitcherTitle(name: String, connection: TransportState?, onClick: () -> Unit) {
    val statusLabel = connection?.let { deviceConnectionLabel(it) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .semantics { statusLabel?.let { stateDescription = it } }
            .clickable(
                onClickLabel = stringResource(R.string.headset_switcher_open),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        Text(
            name,
            style = MaterialTheme.typography.titleLargeEmphasized,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (connection != null) {
            Spacer(Modifier.width(6.dp))
            ConnectionStatusDot(connection)
        }
        Icon(Symbols.ExpandMore, contentDescription = null)
    }
}

/** Green when connected, a slowly blinking amber while connecting, grey otherwise. */
@Composable
private fun ConnectionStatusDot(connection: TransportState) {
    val connecting = connection is TransportState.Connecting ||
        connection is TransportState.Reconnecting ||
        connection is TransportState.Connected
    val color by animateColorAsState(
        when {
            // Scheme roles, so the dot follows wallpaper colours and dark theme.
            connection is TransportState.Ready -> MaterialTheme.colorScheme.primary
            connecting -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.outline
        },
        label = "connection dot color",
    )
    val blink = if (connecting) {
        rememberInfiniteTransition(label = "connection dot").animateFloat(
            initialValue = 1f,
            targetValue = 0.25f,
            animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
            label = "connection dot alpha",
        ).value
    } else {
        1f
    }
    Box(
        Modifier
            .size(8.dp)
            .alpha(blink)
            .background(color, CircleShape),
    )
}

// Fixed hues: the dot carries meaning, so a wallpaper palette must not turn it another colour.
/** Name shown for the selected headset, or a prompt when none is set up yet. */
@Composable
internal fun headsetTitle(vm: MainViewModel): String {
    val devices by vm.devices.collectAsStateWithLifecycle()
    val rememberedAddress by vm.rememberedDeviceAddress.collectAsStateWithLifecycle()
    return devices.firstOrNull { it.address.equals(rememberedAddress, ignoreCase = true) }?.name
        ?: lastKnownHeadsetName(rememberedAddress)
        ?: rememberedAddress?.let { stringResource(R.string.devices_default_name) }
        ?: stringResource(R.string.headset_not_selected)
}

/**
 * The name saved with the last battery snapshot. With Bluetooth off the system lists no
 * bonded devices, so without it the screen would lose the name and the headset photo.
 */
@Composable
internal fun lastKnownHeadsetName(address: String?): String? {
    val context = LocalContext.current
    return remember(context, address) {
        address?.let {
            HeadsetCompanionStore.read(context).forDevice(it).deviceName.takeUnless { name ->
                name.isBlank() || name == NO_HEADSET_PLACEHOLDER || name == REMEMBERED_HEADSET_PLACEHOLDER
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HeadsetSwitcherSheet(
    vm: MainViewModel,
    state: TransportState,
    onDismiss: () -> Unit,
    onAddHeadset: () -> Unit,
    onManageDevices: () -> Unit,
) {
    val devices by vm.devices.collectAsStateWithLifecycle()
    val rememberedAddress by vm.rememberedDeviceAddress.collectAsStateWithLifecycle()
    val presentation = devicesPagePresentation(devices, rememberedAddress, state)
    val others = devices.filter { device ->
        !device.address.equals(rememberedAddress, ignoreCase = true) &&
            vm.repository.isKnownHeadset(device.address)
    }
    val rowColors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column {
            Text(
                stringResource(R.string.headset_switcher_title),
                style = MaterialTheme.typography.titleLargeEmphasized,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )
            if (rememberedAddress != null) {
                ListItem(
                    colors = rowColors,
                    leadingContent = { Icon(Symbols.Headphones, null, tint = MaterialTheme.colorScheme.primary) },
                    headlineContent = {
                        Text(
                            presentation.rememberedDevice?.name ?: stringResource(R.string.devices_default_name),
                            style = MaterialTheme.typography.bodyLargeEmphasized,
                        )
                    },
                    supportingContent = { Text(deviceConnectionLabel(state)) },
                    trailingContent = {
                        Icon(
                            Symbols.CheckCircle,
                            stringResource(R.string.devices_selected),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                )
            }
            others.forEach { headset ->
                ListItem(
                    colors = rowColors,
                    leadingContent = {
                        Icon(Symbols.Headphones, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    headlineContent = { Text(headset.name ?: stringResource(R.string.devices_default_name)) },
                    trailingContent = {
                        TextButton(
                            onClick = {
                                vm.connect(headset.address)
                                onDismiss()
                            },
                            enabled = presentation.pairedSelectionEnabled,
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(stringResource(R.string.devices_switch))
                        }
                    },
                )
            }
            HorizontalDivider(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            ListItem(
                colors = rowColors,
                leadingContent = { Icon(Symbols.Add, null, tint = MaterialTheme.colorScheme.primary) },
                headlineContent = {
                    Text(stringResource(R.string.devices_add_headset), color = MaterialTheme.colorScheme.primary)
                },
                modifier = Modifier.clickable(onClick = onAddHeadset),
            )
            ListItem(
                colors = rowColors,
                leadingContent = { Icon(Symbols.Devices, null) },
                headlineContent = { Text(stringResource(R.string.headset_switcher_manage)) },
                supportingContent = { Text(stringResource(R.string.headset_switcher_manage_detail)) },
                modifier = Modifier.clickable(onClick = onManageDevices),
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}
