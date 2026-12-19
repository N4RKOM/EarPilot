@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.n4r.earpilot.ui

import com.n4r.earpilot.viewmodel.PageData
import com.n4r.earpilot.artwork.HeadsetImageSource
import com.n4r.earpilot.artwork.HeadsetArtwork
import com.n4r.earpilot.artwork.ArtworkFraming
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.protocol.FeatureSwitch
import com.n4r.earpilot.protocol.MultiConnectAction
import com.n4r.earpilot.protocol.MultiConnectDevice
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.TouchAssignment
import com.n4r.earpilot.protocol.TouchFunction
import com.n4r.earpilot.transport.*
import com.n4r.earpilot.viewmodel.MainViewModel

internal enum class HeadsetSection {
    TOUCH,
    CONNECTIONS,
    FEATURES,
}

@Composable
internal fun HeadsetPage(
    vm: MainViewModel,
    connection: TransportState,
    section: HeadsetSection,
) {
    val state by vm.tlState.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val family by vm.protocolFamily.collectAsStateWithLifecycle()
    val busy by vm.commandBusy.collectAsStateWithLifecycle()
    val ready = connection is TransportState.Ready
    val dialogs = remember { HeadsetPageDialogState() }
    val presentation = headsetPagePresentation(state)
    val artwork = currentHeadsetArtwork(vm)
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (!ready || !state.protocolDetected) {
            inactiveHeadsetItems(
                ready = ready,
                mode = mode,
                family = family,
                busy = busy,
                onRefresh = vm::requestAll,
            )
        } else {
            when (section) {
                HeadsetSection.FEATURES -> featureSectionItems(vm, state, busy, presentation, dialogs)
                HeadsetSection.CONNECTIONS -> connectionSectionItems(vm, state, busy, presentation, dialogs)
                HeadsetSection.TOUCH -> touchSectionItems(vm, busy, presentation, dialogs, artwork)
            }
        }
    }

    HeadsetPageDialogs(vm, dialogs)
}

internal data class HeadsetPagePresentation(
    val visibleTouchAssignments: List<TouchAssignment>,
    val showTouchControls: Boolean,
    val showDualConnection: Boolean,
    val visibleFeatures: List<Pair<FeatureSwitch, Boolean>>,
)

internal fun headsetPagePresentation(state: TlHeadsetState): HeadsetPagePresentation {
    val visibleTouchAssignments = state.touchAssignments.filterNot { it.action == 1 }
    val visibleFeatures = FeatureSwitch.queryOrder
        .filterNot { it in overviewFeatureSwitches }
        .mapNotNull { feature -> state.featureSwitches[feature.id]?.let { feature to it } }
    return HeadsetPagePresentation(
        visibleTouchAssignments = visibleTouchAssignments,
        showTouchControls = state.capabilities?.touchControls == true || visibleTouchAssignments.isNotEmpty(),
        showDualConnection = state.featureSwitches.containsKey(FeatureSwitch.DUAL_CONNECTION.id),
        visibleFeatures = visibleFeatures,
    )
}

private val overviewFeatureSwitches = setOf(
    FeatureSwitch.DYNAMIC_BASS,
    FeatureSwitch.SPATIAL_AUDIO,
    FeatureSwitch.HI_RES_AUDIO,
    FeatureSwitch.ENHANCE_VOICE,
    FeatureSwitch.DUAL_CONNECTION,
    FeatureSwitch.ANTI_WIND_NOISE,
    FeatureSwitch.PERSONALIZED_HEARING,
    FeatureSwitch.PERSONALIZED_NOISE,
)

@Stable
private class HeadsetPageDialogState {
    var editingTouch by mutableStateOf<TouchAssignment?>(null)
    var pendingFeatureChange by mutableStateOf<Pair<FeatureSwitch, Boolean>?>(null)
    var pendingMultiAction by mutableStateOf<Pair<MultiConnectDevice, MultiConnectAction>?>(null)
}

private fun LazyListScope.inactiveHeadsetItems(
    ready: Boolean,
    mode: TransportMode,
    family: ProtocolFamily,
    busy: Boolean,
    onRefresh: () -> Unit,
) {
    item {
        EmptyState(
            stringResource(R.string.controls_inactive_title),
            when {
                ready && mode == TransportMode.STANDARD_SPP && family == ProtocolFamily.TL_OPPO_V1 ->
                    stringResource(R.string.controls_inactive_refresh)
                ready && mode == TransportMode.STANDARD_SPP ->
                    stringResource(R.string.controls_inactive_protocol)
                else ->
                    stringResource(R.string.controls_inactive_connection)
            },
        )
    }
    if (ready && mode == TransportMode.STANDARD_SPP && family == ProtocolFamily.TL_OPPO_V1) {
        item {
            FilledTonalButton(
                onClick = onRefresh,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shapes = ButtonDefaults.shapes(),
            ) {
                if (busy) LoadingIndicator(Modifier.size(24.dp))
                else Icon(Symbols.Search, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.controls_detect))
            }
        }
    }
}

private fun LazyListScope.featureSectionItems(
    vm: MainViewModel,
    state: TlHeadsetState,
    busy: Boolean,
    presentation: HeadsetPagePresentation,
    dialogs: HeadsetPageDialogState,
) {
    item {
        val loading = rememberPageLoad(vm, PageData.FEATURE_SWITCHES, state.featureSwitches.isEmpty())
        when {
            loading -> RlmeCard { LoadingRow(Modifier.padding(horizontal = 16.dp)) }
            presentation.visibleFeatures.isEmpty() -> EmptyState(
                stringResource(R.string.controls_features_empty_title),
                stringResource(R.string.controls_features_empty_text),
            )
            else -> RlmeCard {
                DeviceFeaturesContent(
                    features = presentation.visibleFeatures,
                    busy = busy,
                    onChange = { feature, enabled -> dialogs.pendingFeatureChange = feature to enabled },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceFeaturesBottomSheet(
    features: List<Pair<FeatureSwitch, Boolean>>,
    busy: Boolean,
    loading: Boolean,
    onDismiss: () -> Unit,
    onChange: (FeatureSwitch, Boolean) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 720.dp)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.page_device_features), style = MaterialTheme.typography.titleLarge)
            when {
                loading -> LoadingRow()
                features.isEmpty() -> Text(
                    stringResource(R.string.controls_features_empty_text),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> DeviceFeaturesContent(features, busy, onChange)
            }
        }
    }
}

@Composable
private fun DeviceFeaturesContent(
    features: List<Pair<FeatureSwitch, Boolean>>,
    busy: Boolean,
    onChange: (FeatureSwitch, Boolean) -> Unit,
) {
    // Segments on the sheet use the segmented-list default container, surface.
    RlmeSegmentedGroup(containerColor = MaterialTheme.colorScheme.surface) {
        features.forEach { (feature, value) -> item { FeatureSwitchRow(feature, value, busy, onChange) } }
    }
}

@Composable
private fun FeatureSwitchRow(
    feature: FeatureSwitch,
    value: Boolean,
    busy: Boolean,
    onChange: (FeatureSwitch, Boolean) -> Unit,
) {
    RlmeToggleRow(
        title = stringResource(feature.titleRes),
        description = if (feature.writable) {
            stringResource(feature.descriptionRes)
        } else {
            stringResource(R.string.controls_read_only, stringResource(feature.descriptionRes))
        },
        checked = value,
        enabled = !busy && feature.writable,
        onCheckedChange = { enabled -> onChange(feature, enabled) },
    )
}

private fun LazyListScope.connectionSectionItems(
    vm: MainViewModel,
    state: TlHeadsetState,
    busy: Boolean,
    presentation: HeadsetPagePresentation,
    dialogs: HeadsetPageDialogState,
) {
    if (presentation.showDualConnection) {
        item {
            val dualConnection = state.featureSwitches[FeatureSwitch.DUAL_CONNECTION.id] == true
            DualConnectionCard(
                state = state,
                busy = busy,
                loading = rememberPageLoad(vm, PageData.MULTI_CONNECT, dualConnection && !state.multiConnectQueried),
                onToggle = { enabled ->
                    dialogs.pendingFeatureChange = FeatureSwitch.DUAL_CONNECTION to enabled
                },
                onAction = { device, action -> dialogs.pendingMultiAction = device to action },
            )
        }
    } else {
        item {
            EmptyState(
                stringResource(R.string.controls_connections_empty_title),
                stringResource(R.string.controls_connections_empty_text),
            )
        }
    }
}

private fun LazyListScope.touchSectionItems(
    vm: MainViewModel,
    busy: Boolean,
    presentation: HeadsetPagePresentation,
    dialogs: HeadsetPageDialogState,
    artwork: HeadsetArtwork?,
) {
    if (!presentation.showTouchControls) {
        item {
            EmptyState(
                stringResource(R.string.controls_touch_empty_title),
                stringResource(R.string.controls_touch_empty_text),
            )
        }
        return
    }
    item {
        val assignments = presentation.visibleTouchAssignments
        val loading = rememberPageLoad(vm, PageData.TOUCH_CONTROLS, assignments.isEmpty())
        when {
            loading -> RlmeCard { LoadingRow(Modifier.padding(horizontal = 16.dp)) }
            assignments.isEmpty() -> EmptyState(
                stringResource(R.string.controls_touch_empty_title),
                stringResource(R.string.controls_touch_empty_text),
            )
            // One card per earbud: the side is in the header, rows only name the gesture.
            else -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                assignments.groupBy { it.deviceType }.forEach { (deviceType, sideAssignments) ->
                    TouchSideCard(
                        title = localizedTouchSide(sideAssignments.first()),
                        artwork = when (deviceType) {
                            1 -> artwork?.leftEarbud
                            2 -> artwork?.rightEarbud
                            else -> null
                        },
                        assignments = sideAssignments,
                        busy = busy,
                        onEdit = { dialogs.editingTouch = it },
                    )
                }
            }
        }
    }
}

@Composable
private fun TouchSideCard(
    title: String,
    artwork: HeadsetImageSource?,
    assignments: List<TouchAssignment>,
    busy: Boolean,
    onEdit: (TouchAssignment) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (artwork != null) {
                        HeadsetArtworkImage(
                            source = artwork,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(48.dp),
                            framing = ArtworkFraming.RING,
                        )
                    } else {
                        Icon(Symbols.Earbuds, null)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Text(title, style = MaterialTheme.typography.titleLargeEmphasized)
        }
        RlmeSegmentedGroup {
            assignments.forEach { assignment -> item { TouchAssignmentRow(assignment, busy, onEdit) } }
        }
    }
}

@Composable
private fun TouchAssignmentRow(
    assignment: TouchAssignment,
    busy: Boolean,
    onEdit: (TouchAssignment) -> Unit,
) {
    val editable = assignment.editableFunctions.isNotEmpty()
    ListItem(
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        leadingContent = { Icon(touchGestureIcon(assignment), null, tint = MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(localizedTouchGesture(assignment), style = MaterialTheme.typography.bodyLargeEmphasized) },
        supportingContent = { Text(localizedTouchFunction(assignment.function)) },
        trailingContent = if (editable) {
            { Icon(Symbols.ChevronRight, contentDescription = null) }
        } else {
            null
        },
        modifier = Modifier.clickable(enabled = editable && !busy) { onEdit(assignment) },
    )
}

@Composable
private fun touchGestureIcon(assignment: TouchAssignment) = when (assignment.action) {
    4 -> Symbols.PanTool
    5 -> Symbols.SwipeUp
    6 -> Symbols.SwipeDown
    else -> Symbols.TouchApp
}

@Composable
private fun HeadsetPageDialogs(
    vm: MainViewModel,
    dialogs: HeadsetPageDialogState,
) {
    dialogs.editingTouch?.let { assignment ->
        TouchFunctionDialog(
            assignment = assignment,
            onDismiss = { dialogs.editingTouch = null },
            onSelect = { function ->
                dialogs.editingTouch = null
                vm.setTouchFunction(assignment, function)
            },
        )
    }
    dialogs.pendingFeatureChange?.let { (feature, enabled) ->
        FeatureChangeDialog(
            feature = feature,
            enabled = enabled,
            onDismiss = { dialogs.pendingFeatureChange = null },
            onConfirm = {
                dialogs.pendingFeatureChange = null
                vm.setFeatureSwitch(feature, enabled)
            },
        )
    }
    dialogs.pendingMultiAction?.let { (device, action) ->
        val fallbackDeviceName = stringResource(R.string.controls_device_fallback)
        AlertDialog(
            onDismissRequest = { dialogs.pendingMultiAction = null },
            icon = { Icon(if (action == MultiConnectAction.CONNECT) Symbols.Link else Symbols.LinkOff, null) },
            title = {
                Text(
                    stringResource(
                        R.string.controls_device_action_title,
                        localizedMultiConnectAction(action),
                        device.name.ifBlank { fallbackDeviceName },
                    ),
                )
            },
            text = {
                Text(
                    when (action) {
                        MultiConnectAction.CONNECT -> stringResource(R.string.controls_device_connect_text)
                        MultiConnectAction.DISCONNECT -> stringResource(R.string.controls_device_disconnect_text)
                        MultiConnectAction.FORGET -> stringResource(R.string.controls_device_forget_text)
                    },
                )
            },
            confirmButton = {
                Button(onClick = {
                    dialogs.pendingMultiAction = null
                    vm.setMultiConnect(device, action)
                },
                    shapes = ButtonDefaults.shapes(),) { Text(localizedMultiConnectAction(action)) }
            },
            dismissButton = {
                TextButton(onClick = { dialogs.pendingMultiAction = null }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun DualConnectionCard(
    state: TlHeadsetState,
    busy: Boolean,
    loading: Boolean,
    onToggle: (Boolean) -> Unit,
    onAction: (MultiConnectDevice, MultiConnectAction) -> Unit,
) {
    val enabled = state.featureSwitches[FeatureSwitch.DUAL_CONNECTION.id]
    val devices = state.multiConnectDevices
    val listDevices = enabled == true && !loading && state.multiConnectQueried && devices.isNotEmpty()
    RlmeSegmentedGroup {
        item { DualConnectionHeader(enabled, busy, onToggle) }
        when {
            listDevices -> devices.forEach { device -> item { DualConnectionDeviceRow(device, busy, onAction) } }
            enabled == true -> item { DualConnectionDevices(state, loading, busy, onAction) }
        }
    }
}

@Composable
private fun DualConnectionHeader(
    enabled: Boolean?,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    if (enabled != null) {
        RlmeToggleRow(
            title = stringResource(R.string.controls_connections_title),
            description = stringResource(R.string.controls_connections_description),
            checked = enabled,
            enabled = !busy,
            onCheckedChange = onToggle,
        )
    } else {
        Column {
            Text(stringResource(R.string.controls_connections_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.controls_state_not_read), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DualConnectionDevices(
    state: TlHeadsetState,
    loading: Boolean,
    busy: Boolean,
    onAction: (MultiConnectDevice, MultiConnectAction) -> Unit,
) {
    when {
        loading -> LoadingRow(Modifier.padding(horizontal = 16.dp))
        // Not read (the load failed): the top bar refresh retries.
        !state.multiConnectQueried || state.multiConnectDevices.isEmpty() -> Text(
            stringResource(R.string.controls_connections_no_devices),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
        else -> state.multiConnectDevices.forEach { device -> DualConnectionDeviceRow(device, busy, onAction) }
    }
}

@Composable
private fun DualConnectionDeviceRow(
    device: MultiConnectDevice,
    busy: Boolean,
    onAction: (MultiConnectDevice, MultiConnectAction) -> Unit,
) {
    val unknownDeviceName = stringResource(R.string.controls_unknown_device)
    ListItem(
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        leadingContent = {
            Icon(
                if (device.connected) Symbols.PhoneAndroid else Symbols.Devices,
                null,
                tint = if (device.connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        headlineContent = { Text(device.name.ifBlank { unknownDeviceName }, style = MaterialTheme.typography.bodyLargeEmphasized) },
        supportingContent = {
            Text(
                localizedMultiConnectState(device) + if (device.isThisPhone) {
                    stringResource(R.string.controls_this_phone_suffix)
                } else {
                    ""
                },
            )
        },
        trailingContent = if (device.isThisPhone) null else {
            { DualConnectionDeviceActions(device, busy, onAction) }
        },
    )
}

/** The main action stays in the row; forgetting a source is rare and goes to the menu. */
@Composable
private fun DualConnectionDeviceActions(
    device: MultiConnectDevice,
    busy: Boolean,
    onAction: (MultiConnectDevice, MultiConnectAction) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (device.connected || device.connecting) {
            TextButton(onClick = { onAction(device, MultiConnectAction.DISCONNECT) }, enabled = !busy, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.action_disconnect))
            }
        } else {
            FilledTonalButton(onClick = { onAction(device, MultiConnectAction.CONNECT) }, enabled = !busy, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.action_connect))
            }
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menu = true }, enabled = !busy, shapes = IconButtonDefaults.shapes()) {
                    Icon(Symbols.MoreVert, stringResource(R.string.devices_actions))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_forget)) },
                        leadingIcon = { Icon(Symbols.Delete, null) },
                        onClick = {
                            menu = false
                            onAction(device, MultiConnectAction.FORGET)
                        },
                    )
                }
            }
        }
    }
}


@Composable
private fun TouchFunctionDialog(
    assignment: TouchAssignment,
    onDismiss: () -> Unit,
    onSelect: (TouchFunction) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    R.string.controls_touch_assignment,
                    localizedTouchSide(assignment),
                    localizedTouchGesture(assignment),
                ),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                assignment.editableFunctions.forEach { function ->
                    RlmeRadioRow(
                        title = localizedTouchFunction(function.rawValue),
                        selected = function.rawValue == assignment.function,
                        onClick = { onSelect(function) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun localizedMultiConnectAction(action: MultiConnectAction): String = stringResource(
    when (action) {
        MultiConnectAction.DISCONNECT -> R.string.action_disconnect
        MultiConnectAction.CONNECT -> R.string.action_connect
        MultiConnectAction.FORGET -> R.string.action_forget
    },
)

@Composable
private fun localizedMultiConnectState(device: MultiConnectDevice): String = stringResource(
    when {
        device.connected -> R.string.devices_status_connected
        device.connecting -> R.string.devices_status_connecting
        else -> R.string.devices_status_disconnected
    },
)

@Composable
private fun localizedTouchSide(assignment: TouchAssignment): String = when (assignment.deviceType) {
    1 -> stringResource(R.string.earbud_left)
    2 -> stringResource(R.string.earbud_right)
    4 -> stringResource(R.string.controls_touch_both)
    else -> stringResource(R.string.controls_touch_device, assignment.deviceType)
}

@Composable
private fun localizedTouchGesture(assignment: TouchAssignment): String = when (assignment.action) {
    1 -> stringResource(R.string.controls_gesture_single)
    2 -> stringResource(R.string.controls_gesture_double)
    3 -> stringResource(R.string.controls_gesture_triple)
    4 -> stringResource(R.string.controls_gesture_hold)
    5 -> stringResource(R.string.controls_gesture_swipe_up)
    6 -> stringResource(R.string.controls_gesture_swipe_down)
    else -> stringResource(R.string.controls_gesture_unknown, assignment.action)
}

@Composable
private fun localizedTouchFunction(rawValue: Int): String = stringResource(
    when (TouchFunction.fromRaw(rawValue)) {
        TouchFunction.NONE -> R.string.controls_function_none
        TouchFunction.PLAY_PAUSE -> R.string.controls_function_play_pause
        TouchFunction.VOICE_ASSISTANT,
        TouchFunction.VOICE_ASSISTANT_ALT,
        -> R.string.controls_function_voice_assistant
        TouchFunction.PREVIOUS_TRACK -> R.string.controls_function_previous
        TouchFunction.NEXT_TRACK -> R.string.controls_function_next
        TouchFunction.NOISE_CONTROL -> R.string.controls_function_noise_control
        TouchFunction.VOLUME_UP -> R.string.controls_function_volume_up
        TouchFunction.VOLUME_DOWN -> R.string.controls_function_volume_down
        TouchFunction.SWITCH_DEVICES -> R.string.controls_function_switch_devices
        TouchFunction.GAME_MODE -> R.string.controls_function_game_mode
        TouchFunction.FACE_TRANSLATION -> R.string.controls_function_conversation_translation
        TouchFunction.SIMULTANEOUS_TRANSLATION -> R.string.controls_function_simultaneous_translation
        TouchFunction.AI_ASSISTANT -> R.string.controls_function_ai_assistant
        null -> R.string.controls_function_unknown
    },
)
