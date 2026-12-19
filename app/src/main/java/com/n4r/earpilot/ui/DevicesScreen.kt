package com.n4r.earpilot.ui

import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.platform.LocalContext
import com.n4r.earpilot.companion.HeadsetCompanionStore
import com.n4r.earpilot.companion.forDevice
import com.n4r.earpilot.protocol.BatteryState
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.ui.semantics.contentDescription
import com.n4r.earpilot.protocol.TlHeadsetState
import android.bluetooth.BluetoothDevice
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.artwork.HeadsetArtwork
import com.n4r.earpilot.transport.BondedDeviceInfo
import com.n4r.earpilot.transport.FastPairScanResult
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.viewmodel.MainViewModel
import com.n4r.earpilot.viewmodel.userErrorMessage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevicesPage(
    vm: MainViewModel,
    state: TransportState,
    requestPermissions: () -> Unit,
    onSetupComplete: () -> Unit = {},
    onOpenDevice: () -> Unit = {},
    onOpenPage: (Page) -> Unit = {},
) {
    val devices by vm.devices.collectAsStateWithLifecycle()
    val fastPairDevices by vm.fastPairDevices.collectAsStateWithLifecycle()
    val fastPairScanning by vm.fastPairScanning.collectAsStateWithLifecycle()
    val fastPairScanFailure by vm.fastPairScanFailure.collectAsStateWithLifecycle()
    val rememberedAddress by vm.rememberedDeviceAddress.collectAsStateWithLifecycle()
    val protocolFamily by vm.protocolFamily.collectAsStateWithLifecycle()
    val protocolSetup by vm.protocolSetup.collectAsStateWithLifecycle()
    var showPairedDevices by remember { mutableStateOf(false) }
    var setupPending by rememberSaveable { mutableStateOf(false) }
    val presentation = devicesPagePresentation(
        devices = devices,
        rememberedAddress = rememberedAddress,
        state = state,
    )
    val artwork = rememberHeadsetArtwork(presentation.rememberedDevice?.name)

    val headsetState by vm.tlState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The case stops reporting while its lid is closed; keep the last known level.
    val cachedCaseBattery = remember(context, rememberedAddress) {
        HeadsetCompanionStore.read(context)
            .forDevice(rememberedAddress)
            .caseBattery
            ?.let { BatteryState(level = it.level, charging = it.charging) }
    }
    fun openPicker() {
        if (vm.repository.hasFastPairPermissions()) {
            vm.refreshDevices()
            vm.startFastPairScan()
            showPairedDevices = true
        } else {
            requestPermissions()
        }
    }
    // Finishing onboarding goes straight to choosing the headset.
    LaunchedEffect(Unit) {
        if (DevicePickerRequest.pending.value) {
            DevicePickerRequest.pending.value = false
            openPicker()
        }
    }
    DevicesPageContent(
        presentation = presentation,
        state = state,
        headsetState = headsetState,
        cachedCaseBattery = cachedCaseBattery,
        artwork = artwork,
        protocolFamily = protocolFamily,
        protocolSetup = protocolSetup,
        onAddDevice = ::openPicker,
        onOpenDevice = onOpenDevice,
        onOpenPage = onOpenPage,
        onDisconnect = vm::disconnect,
        otherHeadsets = devices.filter { device ->
            !device.address.equals(rememberedAddress, ignoreCase = true) &&
                vm.repository.isKnownHeadset(device.address)
        },
        onSwitch = { address ->
            setupPending = true
            vm.connect(address)
        },
        onReconnect = vm::reconnectNow,
        onRetryProtocolSetup = vm::retryProtocolSetup,
        onForget = {
            setupPending = false
            vm.forgetRememberedDevice()
        },
    )
    PairedDevicesSheet(
        visible = showPairedDevices,
        devices = devices,
        fastPairDevices = fastPairDevices,
        fastPairScanning = fastPairScanning,
        fastPairScanFailure = fastPairScanFailure,
        rememberedAddress = rememberedAddress,
        selectionEnabled = presentation.pairedSelectionEnabled,
        onDismiss = {
            vm.stopFastPairScan()
            showPairedDevices = false
        },
        onConnect = { address ->
            vm.stopFastPairScan()
            showPairedDevices = false
            when (pairedDeviceSelectionAction(state, address)) {
                PairedDeviceSelectionAction.OPEN_CONTROLS -> {
                    setupPending = false
                    onOpenDevice()
                }
                PairedDeviceSelectionAction.CONNECT -> {
                    setupPending = true
                    vm.connect(address)
                }
            }
        },
    )
    LaunchedEffect(setupPending, state, protocolFamily) {
        if (
            setupPending &&
            state is TransportState.Ready &&
            protocolFamily != ProtocolFamily.UNKNOWN
        ) {
            setupPending = false
            onSetupComplete()
        }
    }
    DisposableEffect(vm) {
        onDispose(vm::stopFastPairScan)
    }
}

internal enum class DevicesConnectionStatus {
    NONE,
    BLUETOOTH_OFF,
    RECONNECTING,
    ERROR,
}

internal enum class RememberedDeviceAction {
    NONE,
    OPEN_CONTROLS,
    RECONNECT,
}

internal enum class PairedDeviceSelectionAction {
    OPEN_CONTROLS,
    CONNECT,
}

internal data class DevicesPagePresentation(
    val rememberedDevice: BondedDeviceInfo?,
    val rememberedAddress: String?,
    val rememberedDeviceAction: RememberedDeviceAction,
    val reconnectEnabled: Boolean,
    val pairedSelectionEnabled: Boolean,
    val connectionStatus: DevicesConnectionStatus,
)

internal fun devicesPagePresentation(
    devices: List<BondedDeviceInfo>,
    rememberedAddress: String?,
    state: TransportState,
): DevicesPagePresentation {
    val rememberedDevice = devices.firstOrNull {
        it.address.equals(rememberedAddress, ignoreCase = true)
    }
    val rememberedDeviceAction = when {
        rememberedAddress == null -> RememberedDeviceAction.NONE
        state is TransportState.Ready -> RememberedDeviceAction.OPEN_CONTROLS
        state is TransportState.Disconnected ||
            state is TransportState.Error ||
            state is TransportState.Reconnecting -> RememberedDeviceAction.RECONNECT
        else -> RememberedDeviceAction.NONE
    }
    val reconnectEnabled = rememberedDeviceAction == RememberedDeviceAction.RECONNECT
    val pairedSelectionEnabled = state is TransportState.Disconnected ||
        state is TransportState.Error ||
        state is TransportState.Ready
    val connectionStatus = when (state) {
        is TransportState.BluetoothOff -> DevicesConnectionStatus.BLUETOOTH_OFF
        is TransportState.Reconnecting -> DevicesConnectionStatus.RECONNECTING
        is TransportState.Error -> DevicesConnectionStatus.ERROR
        else -> DevicesConnectionStatus.NONE
    }
    return DevicesPagePresentation(
        rememberedDevice = rememberedDevice,
        rememberedAddress = rememberedAddress,
        rememberedDeviceAction = rememberedDeviceAction,
        reconnectEnabled = reconnectEnabled,
        pairedSelectionEnabled = pairedSelectionEnabled,
        connectionStatus = connectionStatus,
    )
}

internal fun pairedDeviceSelectionAction(
    state: TransportState,
    address: String,
): PairedDeviceSelectionAction = if (
    state is TransportState.Ready && state.address.equals(address, ignoreCase = true)
) {
    PairedDeviceSelectionAction.OPEN_CONTROLS
} else {
    PairedDeviceSelectionAction.CONNECT
}

@Composable
private fun DevicesPageContent(
    presentation: DevicesPagePresentation,
    state: TransportState,
    headsetState: TlHeadsetState,
    cachedCaseBattery: BatteryState?,
    artwork: HeadsetArtwork?,
    protocolFamily: ProtocolFamily,
    protocolSetup: com.n4r.earpilot.viewmodel.ProtocolSetupState,
    onAddDevice: () -> Unit,
    onOpenDevice: () -> Unit,
    onOpenPage: (Page) -> Unit,
    onDisconnect: () -> Unit,
    otherHeadsets: List<BondedDeviceInfo>,
    onSwitch: (String) -> Unit,
    onReconnect: () -> Unit,
    onRetryProtocolSetup: () -> Unit,
    onForget: () -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            if (presentation.rememberedAddress != null) {
                RememberedDeviceCard(
                    device = presentation.rememberedDevice,
                    address = presentation.rememberedAddress,
                    state = state,
                    headsetState = headsetState.takeIf { state is TransportState.Ready },
                    cachedCaseBattery = cachedCaseBattery,
                    artwork = artwork,
                    action = presentation.rememberedDeviceAction,
                    onOpenDevice = onOpenDevice,
                    onReconnect = onReconnect,
                    onForget = onForget,
                    onOpenPage = onOpenPage,
                    onDisconnect = onDisconnect,
                )
            } else {
                FirstDeviceSetupCard(onAddDevice)
            }
        }
        // Switching and adding live under the card; the empty state has its own button.
        if (presentation.rememberedAddress != null) {
            item {
                OtherHeadsetsCard(
                    headsets = otherHeadsets,
                    enabled = presentation.pairedSelectionEnabled,
                    onSwitch = onSwitch,
                    onAdd = onAddDevice,
                )
            }
        }

        if (state is TransportState.Ready && protocolFamily == ProtocolFamily.UNKNOWN) {
            item {
                ProtocolSetupCard(
                    state = protocolSetup,
                    onRetry = onRetryProtocolSetup,
                )
            }
        }

        when (presentation.connectionStatus) {
            DevicesConnectionStatus.BLUETOOTH_OFF -> item {
                BluetoothOffBanner()
            }
            DevicesConnectionStatus.RECONNECTING,
            DevicesConnectionStatus.ERROR,
            -> item {
                ReconnectStatusCard(
                    state = state,
                    retryEnabled = presentation.rememberedAddress != null,
                    onReconnect = onReconnect,
                )
            }
            DevicesConnectionStatus.NONE -> Unit
        }
    }
}

@Composable
private fun FirstDeviceSetupCard(onAddDevice: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Symbols.Headphones,
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                stringResource(R.string.devices_first_setup_title),
                style = MaterialTheme.typography.titleLargeEmphasized,
            )
            Text(
                stringResource(R.string.devices_first_setup_detail),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Button(
                onClick = onAddDevice,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shapes = ButtonDefaults.shapes(),
            ) {
                Icon(Symbols.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.devices_first_setup_action))
            }
        }
    }
}

@Composable
internal fun RememberedDeviceCard(
    device: BondedDeviceInfo?,
    address: String,
    state: TransportState,
    /** Live headset state while connected; its batteries are shown on the card. */
    headsetState: TlHeadsetState?,
    artwork: HeadsetArtwork?,
    action: RememberedDeviceAction,
    onOpenDevice: () -> Unit,
    onReconnect: () -> Unit,
    onForget: () -> Unit,
    cachedCaseBattery: BatteryState? = null,
    onOpenPage: (Page) -> Unit = {},
    onDisconnect: () -> Unit = {},
) {
    val connected = state is TransportState.Ready
    val primaryAction: (() -> Unit)? = when (action) {
        RememberedDeviceAction.OPEN_CONTROLS -> onOpenDevice
        RememberedDeviceAction.RECONNECT -> onReconnect
        RememberedDeviceAction.NONE -> null
    }
    var menuExpanded by remember { mutableStateOf(false) }
    Card(
        onClick = { primaryAction?.invoke() },
        enabled = primaryAction != null,
        modifier = Modifier.fillMaxWidth().testTag("remembered_device_card"),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            disabledContentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            DeviceModelArtwork(
                artwork = artwork,
                contentDescription = device?.name,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    device?.name ?: stringResource(R.string.devices_default_name),
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    modifier = Modifier.weight(1f),
                )
                ConnectionChip(state)
            }
            headsetState?.let { DeviceBatteryBars(it, cachedCaseBattery) }
            primaryAction?.let { onClick ->
                Button(onClick = onClick, modifier = Modifier.fillMaxWidth().testTag("remembered_device_action"), shapes = ButtonDefaults.shapes()) {
                    Text(
                        stringResource(
                            if (action == RememberedDeviceAction.OPEN_CONTROLS) R.string.devices_open_controls
                            else R.string.devices_reconnect,
                        ),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                if (connected) {
                    DeviceQuickLink(Symbols.LocationSearching, stringResource(R.string.devices_quick_find)) {
                        onOpenPage(Page.FIND_EARBUDS)
                    }
                }
                DeviceQuickLink(Symbols.ShowChart, stringResource(R.string.devices_quick_history)) {
                    onOpenPage(Page.BATTERY_HISTORY)
                }
                Box {
                    DeviceQuickLink(Symbols.MoreVert, stringResource(R.string.devices_quick_more)) { menuExpanded = true }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        if (connected) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_disconnect)) },
                                leadingIcon = { Icon(Symbols.LinkOff, null) },
                                onClick = {
                                    menuExpanded = false
                                    onDisconnect()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.devices_forget)) },
                            leadingIcon = { Icon(Symbols.DeleteOutline, null) },
                            onClick = {
                                menuExpanded = false
                                onForget()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionChip(state: TransportState) {
    val connected = state is TransportState.Ready
    Surface(
        shape = CircleShape,
        color = if (connected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = if (connected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(
            deviceConnectionLabel(state),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun DeviceQuickLink(icon: ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, shapes = ButtonDefaults.shapes()) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

/** Left, case and right as bars with the ring colours; the case keeps its last known level. */
@Composable
private fun DeviceBatteryBars(state: TlHeadsetState, cachedCaseBattery: BatteryState?) =
    DeviceBatteryBars(
        left = state.leftBatteryShown,
        case = displayCaseBattery(state.caseBattery, cachedCaseBattery),
        right = state.rightBatteryShown,
    )

/**
 * With [statuses] (the main screen card) each bar also gets its placement or lid state underneath.
 */
@Composable
internal fun DeviceBatteryBars(
    left: BatteryState?,
    case: BatteryState?,
    right: BatteryState?,
    statuses: List<String?>? = null,
    /** Last known levels without a connection: grey bars and muted numbers, like the rings. */
    stale: Boolean = false,
    /** Keeps a line for the status while there is none, so its arrival moves nothing. */
    reserveStatusLine: Boolean = false,
) {
    val items = listOf(
        stringResource(R.string.battery_left) to left,
        stringResource(R.string.battery_case) to case,
        stringResource(R.string.battery_right) to right,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEachIndexed { index, (label, battery) ->
            val status = statuses?.getOrNull(index)
            val level = battery?.let {
                stringResource(
                    if (it.charging) R.string.battery_level_charging_description else R.string.battery_level_description,
                    label,
                    it.level,
                )
            } ?: stringResource(R.string.battery_unknown_description, label)
            val description = listOfNotNull(level, status).joinToString(", ")
            Column(
                Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = description },
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Name on the left, percentage at the right end of the bar, both above it.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    Text(
                        battery?.let { "${it.level}%" } ?: "—",
                        style = MaterialTheme.typography.labelLargeEmphasized,
                        color = if (stale) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                    )
                    if (battery?.charging == true) Icon(Symbols.Bolt, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                }
                val barColor by animateColorAsState(
                    if (stale) MaterialTheme.colorScheme.outline else batteryToneColor(battery),
                    label = "$label bar colour",
                )
                LinearProgressIndicator(
                    progress = { (battery?.level ?: 0) / 100f },
                    color = barColor,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    drawStopIndicator = {},
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                )
                if (status != null || reserveStatusLine) {
                    Text(
                        status.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                    )
                }
            }
        }
    }
}

/** Headsets set up before, one tap to switch, and adding a new one. */
@Composable
private fun OtherHeadsetsCard(
    headsets: List<BondedDeviceInfo>,
    enabled: Boolean,
    onSwitch: (String) -> Unit,
    onAdd: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (headsets.isNotEmpty()) {
            Text(
                stringResource(R.string.devices_other_headsets),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        RlmeSegmentedGroup {
            headsets.forEach { headset -> item {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    leadingContent = { Icon(Symbols.Headphones, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    headlineContent = { Text(headset.name ?: stringResource(R.string.devices_default_name)) },
                    trailingContent = {
                        TextButton(onClick = { onSwitch(headset.address) }, enabled = enabled, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(R.string.devices_switch))
                        }
                    },
                )
            } }
            item {
            ListItem(
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                leadingContent = { Icon(Symbols.Add, null, tint = MaterialTheme.colorScheme.primary) },
                headlineContent = { Text(stringResource(R.string.devices_add_headset), color = MaterialTheme.colorScheme.primary) },
                modifier = Modifier.clickable(onClick = onAdd).testTag("devices_add_headset"),
            )
            }
        }
    }
}

@Composable
private fun BluetoothOffBanner() {
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Symbols.BluetoothDisabled,
                null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.devices_bluetooth_off),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    stringResource(R.string.devices_bluetooth_off_detail),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                OpenBluetoothSettingsButton()
            }
        }
    }
}

@Composable
private fun ReconnectStatusCard(
    state: TransportState,
    retryEnabled: Boolean,
    onReconnect: () -> Unit,
) {
    val reconnecting = state as? TransportState.Reconnecting
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(
                    if (reconnecting != null) {
                        R.string.devices_reconnecting
                    } else {
                        R.string.devices_connection_lost
                    },
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                if (reconnecting != null) {
                    stringResource(
                        R.string.devices_reconnect_attempt,
                        reconnecting.attempt,
                        reconnecting.delaySeconds,
                    )
                } else {
                    stringResource(R.string.devices_connection_error_detail)
                },
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            FilledTonalButton(onClick = onReconnect, enabled = retryEnabled, shapes = ButtonDefaults.shapes()) {
                Icon(Symbols.Refresh, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.devices_retry_now))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PairedDevicesSheet(
    visible: Boolean,
    devices: List<BondedDeviceInfo>,
    fastPairDevices: List<FastPairScanResult>,
    fastPairScanning: Boolean,
    fastPairScanFailure: Throwable?,
    rememberedAddress: String?,
    selectionEnabled: Boolean,
    onDismiss: () -> Unit,
    onConnect: (String) -> Unit,
) {
    if (!visible) return
    val likelyHeadsets = remember(devices, rememberedAddress) {
        devices.filter { it.isLikelyHeadset(rememberedAddress) }
    }
    val otherDevices = remember(devices, rememberedAddress) {
        devices.filterNot { it.isLikelyHeadset(rememberedAddress) }
    }
    var showOtherDevices by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            modifier = Modifier.navigationBarsPadding(),
        ) {
            item {
                Text(
                    stringResource(R.string.devices_nearby),
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            if (fastPairScanning) {
                item {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    )
                }
            }
            if (fastPairDevices.isEmpty()) {
                item {
                    Text(
                        fastPairScanFailure?.let {
                            stringResource(userErrorMessage(it).stringRes)
                        } ?: if (fastPairScanning) {
                            stringResource(R.string.devices_fast_pair_searching)
                        } else {
                            stringResource(R.string.devices_fast_pair_empty)
                        },
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (fastPairScanFailure != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
            itemsIndexed(
                fastPairDevices,
                key = { _, result -> "${result.address}:${result.advertisement.productId}" },
            ) { index, result ->
                val pairedDevice = devices.firstOrNull {
                    it.address.equals(result.address, ignoreCase = true)
                }
                RlmeSegment(index, fastPairDevices.size, containerColor = MaterialTheme.colorScheme.surface) {
                    FastPairDeviceRow(
                        result = result,
                        paired = pairedDevice != null,
                        enabled = selectionEnabled && pairedDevice != null,
                        onClick = { pairedDevice?.let { onConnect(it.address) } },
                    )
                }
            }
            item {
                Text(
                    stringResource(R.string.devices_paired_title),
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                )
            }
            if (devices.isEmpty()) {
                item {
                    EmptyState(
                        stringResource(R.string.devices_empty),
                        stringResource(R.string.devices_empty_detail),
                    )
                }
            }
            itemsIndexed(likelyHeadsets, key = { _, device -> device.address }) { index, device ->
                RlmeSegment(index, likelyHeadsets.size, containerColor = MaterialTheme.colorScheme.surface) {
                    PairedDeviceRow(
                        device = device,
                        selected = device.address.equals(rememberedAddress, ignoreCase = true),
                        enabled = selectionEnabled,
                        onClick = { onConnect(device.address) },
                    )
                }
            }
            if (otherDevices.isNotEmpty()) {
                item {
                    TextButton(
                        onClick = { showOtherDevices = !showOtherDevices },
                        modifier = Modifier.fillMaxWidth(),
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(
                            if (showOtherDevices) {
                                stringResource(R.string.devices_hide_other)
                            } else {
                                stringResource(R.string.devices_show_other, otherDevices.size)
                            },
                        )
                    }
                }
            }
            if (showOtherDevices) {
                itemsIndexed(otherDevices, key = { _, device -> device.address }) { index, device ->
                    RlmeSegment(index, otherDevices.size, containerColor = MaterialTheme.colorScheme.surface) {
                        PairedDeviceRow(
                            device = device,
                            selected = device.address.equals(rememberedAddress, ignoreCase = true),
                            enabled = selectionEnabled,
                            onClick = { onConnect(device.address) },
                        )
                    }
                }
            }
        }
    }
}

internal fun BondedDeviceInfo.isLikelyHeadset(rememberedAddress: String?): Boolean {
    if (address.equals(rememberedAddress, ignoreCase = true)) return true
    val normalizedName = name?.lowercase().orEmpty()
    return listOf("realme", "buds", "earbud", "headset", "headphone", "oppo", "oneplus")
        .any(normalizedName::contains)
}

@Composable
private fun FastPairDeviceRow(
    result: FastPairScanResult,
    paired: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val advertisement = result.advertisement
    val title = advertisement.modelName ?: result.advertisedName
        ?: stringResource(R.string.devices_fast_pair_default_name)
    val details = localizedFastPairDeviceDetails(result)
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(title, style = MaterialTheme.typography.bodyLargeEmphasized) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                details.forEach { detail ->
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!paired) {
                    Text(
                        stringResource(R.string.devices_pair_first),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        leadingContent = {
            Icon(
                Symbols.BluetoothSearching,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        trailingContent = {
            if (paired) {
                Icon(
                    Symbols.CheckCircle,
                    contentDescription = stringResource(R.string.devices_paired),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        },
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
    )
}

@Composable
private fun localizedFastPairDeviceDetails(result: FastPairScanResult): List<String> {
    val advertisement = result.advertisement
    val caseClosed = stringResource(R.string.devices_fast_pair_case_closed)
    val caseOpen = stringResource(R.string.devices_fast_pair_case_open)
    val ready = stringResource(R.string.devices_fast_pair_ready)
    val pairing = stringResource(R.string.devices_fast_pair_pairing)
    val paired = stringResource(R.string.devices_fast_pair_already_paired)
    val stateTemplate = stringResource(R.string.devices_fast_pair_state)
    val colorTemplate = stringResource(R.string.devices_fast_pair_color)
    val batteryTemplate = stringResource(R.string.devices_fast_pair_raw_battery)
    return buildList {
        add("Product ID ${advertisement.productId} • ${result.rssi} dBm")
        advertisement.caseCoverClosed(result.advertisedName ?: advertisement.modelName)?.let { closed ->
            add(if (closed) caseClosed else caseOpen)
        }
        advertisement.deviceState?.let { state ->
            add(
                when (state) {
                    0 -> ready
                    1 -> pairing
                    2 -> paired
                    else -> stateTemplate.format(state)
                },
            )
        }
        advertisement.colorId?.let { add(colorTemplate.format(it)) }
        advertisement.rawBatteryStatus?.let { bytes ->
            add(batteryTemplate.format(bytes.joinToString(" ") { "%02X".format(it) }))
        }
    }
}

@Composable
internal fun DeviceModelArtwork(
    artwork: HeadsetArtwork?,
    contentDescription: String?,
    /** The closed case alone, for a headset that is not connected; falls back to the full photo. */
    closedCase: Boolean = false,
) {
    val combinedArtwork = artwork?.closedCase?.takeIf { closedCase } ?: artwork?.device ?: artwork?.compactDevice
    Box(
        modifier = Modifier.fillMaxWidth().height(124.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            combinedArtwork != null -> HeadsetArtworkImage(
                source = combinedArtwork,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxWidth().height(120.dp),
                contentScale = ContentScale.Fit,
            )
            artwork?.leftEarbud != null || artwork?.rightEarbud != null -> Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                artwork.leftEarbud?.let { source ->
                    HeadsetArtworkImage(source, contentDescription, Modifier.size(92.dp), ContentScale.Fit)
                }
                artwork.closedCase?.let { source ->
                    HeadsetArtworkImage(source, contentDescription, Modifier.size(106.dp), ContentScale.Fit)
                }
                artwork.rightEarbud?.let { source ->
                    HeadsetArtworkImage(source, contentDescription, Modifier.size(92.dp), ContentScale.Fit)
                }
            }
            else -> Icon(
                Symbols.Headphones,
                contentDescription,
                modifier = Modifier.size(72.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
internal fun PairedDeviceRow(
    device: BondedDeviceInfo,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = {
            Text(device.name ?: stringResource(R.string.devices_unnamed), style = MaterialTheme.typography.bodyLargeEmphasized)
        },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(device.address, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeviceMetadataLabel(localizedBondState(device.bondState))
                }
            }
        },
        leadingContent = {
            Icon(
                if (device.type == BluetoothDevice.DEVICE_TYPE_LE) Symbols.BluetoothSearching
                else Symbols.Headphones,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        trailingContent = {
            if (selected) {
                Icon(
                    Symbols.CheckCircle,
                    stringResource(R.string.devices_selected),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("paired_device_${device.address}")
            .clickable(enabled = enabled, onClick = onClick),
    )
}

@Composable
private fun DeviceMetadataLabel(text: String) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(text, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun deviceConnectionLabel(state: TransportState): String = stringResource(
    when (state) {
        is TransportState.Ready -> R.string.devices_status_connected
        is TransportState.Connected -> R.string.devices_status_preparing
        is TransportState.Connecting -> R.string.devices_status_connecting
        is TransportState.Reconnecting -> R.string.devices_status_reconnecting
        is TransportState.BluetoothOff -> R.string.devices_bluetooth_off
        is TransportState.Error -> R.string.devices_status_disconnected
        TransportState.Disconnected -> R.string.devices_status_disconnected
    },
)

/** Asks the Devices page to open the headset list once, e.g. right after onboarding. */
internal object DevicePickerRequest {
    val pending = MutableStateFlow(false)
}

@Composable
private fun localizedBondState(bondState: Int): String = stringResource(
    when (bondState) {
        BluetoothDevice.BOND_BONDED -> R.string.devices_paired
        BluetoothDevice.BOND_BONDING -> R.string.devices_pairing
        else -> R.string.devices_not_paired
    },
)
