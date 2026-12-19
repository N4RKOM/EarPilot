package com.n4r.earpilot.ui

import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ButtonDefaults
import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.companion.HeadsetCompanionService
import com.n4r.earpilot.companion.localizedAncModeTitle
import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.EqPreset
import com.n4r.earpilot.scenario.GeoArea
import com.n4r.earpilot.scenario.KnownWifiStore
import com.n4r.earpilot.scenario.Scenario
import com.n4r.earpilot.scenario.ScenarioAction
import com.n4r.earpilot.scenario.ScenarioMonitor
import com.n4r.earpilot.scenario.ScenarioPermissions
import com.n4r.earpilot.scenario.ScenarioStore
import com.n4r.earpilot.scenario.ScenarioTrigger
import com.n4r.earpilot.scenario.TimeWindow
import com.n4r.earpilot.scenario.cleanSsids
import com.n4r.earpilot.scenario.currentWifiSsid
import com.n4r.earpilot.scenario.requestCurrentLocation
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import com.n4r.earpilot.companion.HeadsetCompanionStore
import com.n4r.earpilot.scenario.BluetoothTarget
import com.n4r.earpilot.scenario.ScenarioLog
import com.n4r.earpilot.scenario.bondedBluetoothDevices
import java.time.DayOfWeek
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import com.n4r.earpilot.companion.ScenariosTileService
import com.n4r.earpilot.companion.hasDndAccess
import com.n4r.earpilot.protocol.AncStrength
import com.n4r.earpilot.scenario.SCENARIO_FEATURES
import kotlin.math.roundToInt
import com.n4r.earpilot.scenario.WearCondition
import java.time.format.TextStyle
import java.util.Locale

@Composable
internal fun ScenariosPage() {
    val scenarios by ScenarioStore.scenarios.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Scenario?>(null) }
    var showingLog by remember { mutableStateOf(false) }
    val current = editing
    if (showingLog) {
        BackHandler { showingLog = false }
        ScenarioLogView(scenarios)
    } else if (current != null) {
        BackHandler { editing = null }
        ScenarioEditor(
            initial = current,
            isNew = scenarios.none { it.id == current.id },
            onSave = { scenario ->
                // Typed names join the picker's list for the next scenario.
                scenario.allConditions.forEach { condition ->
                    when (condition) {
                        is ScenarioTrigger.WifiConnected -> condition.ssids.forEach(KnownWifiStore::remember)
                        is ScenarioTrigger.WifiDisconnected -> condition.ssids.forEach(KnownWifiStore::remember)
                        else -> Unit
                    }
                }
                ScenarioStore.upsert(scenario)
                ScenarioMonitor.refreshSensors()
                editing = null
            },
            onDelete = {
                ScenarioStore.delete(current.id)
                editing = null
            },
            onCancel = { editing = null },
        )
    } else {
        ScenarioList(
            scenarios = scenarios,
            onEdit = { editing = it },
            onCreate = { editing = it },
            onOpenLog = { showingLog = true },
        )
    }
}

@Composable
private fun ScenarioList(
    scenarios: List<Scenario>,
    onEdit: (Scenario) -> Unit,
    onCreate: (Scenario) -> Unit,
    onOpenLog: () -> Unit,
) {
    val context = LocalContext.current
    val paused by ScenarioStore.paused.collectAsStateWithLifecycle()
    val lastRun = ScenarioLog.entries.collectAsStateWithLifecycle().value.firstOrNull()
    val carName = stringResource(R.string.scenario_template_car)
    val homeName = stringResource(R.string.scenario_template_home)
    val outsideName = stringResource(R.string.scenario_template_outside)
    val connectName = stringResource(R.string.scenario_template_connect)
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { ScenarioRequirementsCard(scenarios) }
        item {
            Text(
                stringResource(R.string.scenarios_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (scenarios.isNotEmpty()) {
            item {
                RlmeCard(Modifier.fillMaxWidth()) {
                    RlmeToggleRow(
                        title = stringResource(R.string.scenarios_master),
                        description = stringResource(
                            if (paused) R.string.scenarios_master_paused else R.string.scenarios_master_on,
                        ),
                        checked = !paused,
                        onCheckedChange = { on ->
                            ScenarioStore.setPaused(!on)
                            ScenariosTileService.requestRefresh(context)
                        },
                        leadingContent = { Icon(Symbols.AutoMode, null) },
                    )
                }
            }
            item { ReorderableScenarioList(scenarios, enabled = !paused, onEdit = onEdit) }
            if (scenarios.size > 1) {
                item { ParamHint(R.string.scenario_priority_hint) }
            }
        }
        item {
            Button(
                onClick = { onCreate(newScenario("")) },
                modifier = Modifier.fillMaxWidth(),
                shapes = ButtonDefaults.shapes(),
            ) {
                Icon(Symbols.Add, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.scenario_add))
            }
        }
        item {
            RlmeCard(Modifier.fillMaxWidth()) {
                SettingsNavigationRow(
                    icon = Symbols.History,
                    title = stringResource(R.string.scenario_log),
                    description = lastRun?.let {
                        stringResource(R.string.scenario_log_last, relativeTime(it.timeMs), it.namesText())
                    } ?: stringResource(R.string.scenario_log_empty_short),
                    onClick = onOpenLog,
                )
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.scenario_templates)) }
        item {
            RlmeSegmentedGroup {
                item {
                    SettingsNavigationRow(
                        icon = Symbols.Wifi,
                        title = homeName,
                        description = stringResource(R.string.scenario_template_home_detail),
                        onClick = {
                            onCreate(
                                newScenario(homeName).copy(
                                    trigger = ScenarioTrigger.WifiConnected(emptyList()),
                                    actions = listOf(ScenarioAction.SetAnc(AncMode.TRANSPARENCY)),
                                ),
                            )
                        },
                    )
                }
                item {
                    SettingsNavigationRow(
                        icon = Symbols.WifiOff,
                        title = outsideName,
                        description = stringResource(R.string.scenario_template_outside_detail),
                        onClick = {
                            onCreate(
                                newScenario(outsideName).copy(
                                    trigger = ScenarioTrigger.WifiDisconnected(emptyList()),
                                    actions = listOf(ScenarioAction.SetAnc(AncMode.NOISE_CANCELLATION)),
                                ),
                            )
                        },
                    )
                }
                item {
                    SettingsNavigationRow(
                        icon = Symbols.LocationOn,
                        title = stringResource(R.string.scenario_template_place),
                        description = stringResource(R.string.scenario_template_place_detail),
                        onClick = {
                            onCreate(
                                newScenario("").copy(
                                    trigger = ScenarioTrigger.EnterArea(GeoArea(0.0, 0.0, DEFAULT_RADIUS_M)),
                                    actions = listOf(ScenarioAction.SetAnc(AncMode.NOISE_CANCELLATION)),
                                ),
                            )
                        },
                    )
                }
                item {
                    SettingsNavigationRow(
                        icon = Symbols.DirectionsCar,
                        title = carName,
                        description = stringResource(R.string.scenario_template_car_detail),
                        onClick = {
                            onCreate(
                                newScenario(carName).copy(
                                    trigger = ScenarioTrigger.BluetoothConnected(emptyList()),
                                    actions = listOf(
                                        ScenarioAction.SetAnc(AncMode.TRANSPARENCY),
                                        ScenarioAction.SetMediaVolume(30),
                                    ),
                                    revertOnEnd = true,
                                ),
                            )
                        },
                    )
                }
                item {
                    SettingsNavigationRow(
                        icon = Symbols.Bluetooth,
                        title = connectName,
                        description = stringResource(R.string.scenario_template_connect_detail),
                        onClick = {
                            onCreate(
                                newScenario(connectName).copy(
                                    trigger = ScenarioTrigger.HeadsetConnected,
                                    actions = listOf(ScenarioAction.SetMediaVolume(40)),
                                ),
                            )
                        },
                    )
                }
            }
        }
    }
}

private fun newScenario(name: String) = Scenario(
    id = ScenarioStore.newId(),
    name = name,
    trigger = ScenarioTrigger.WifiConnected(emptyList()),
    actions = listOf(ScenarioAction.SetAnc(AncMode.NOISE_CANCELLATION)),
)

/**
 * The scenarios in priority order. A long press on the handle picks a row up; moving it past
 * half of a neighbour swaps them, so the order is saved while dragging.
 */
@Composable
private fun ReorderableScenarioList(scenarios: List<Scenario>, enabled: Boolean, onEdit: (Scenario) -> Unit) {
    val current by rememberUpdatedState(scenarios)
    var draggedId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<String, Int>() }
    // Expressive segmented list; a picked-up row takes the dragged (fully rounded) shape.
    Column(Modifier.fillMaxWidth()) {
        scenarios.forEachIndexed { index, scenario ->
            key(scenario.id) {
                val dragged = draggedId == scenario.id
                val shapes = ListItemDefaults.segmentedShapes(index, scenarios.size)
                val shape = if (dragged) shapes.draggedShape else shapes.shape
                Column(
                    Modifier
                        // The gap is padding, not spacing, so a row's measured height covers it.
                        .padding(top = if (index > 0) ListItemDefaults.SegmentedGap else 0.dp)
                        .onSizeChanged { heights[scenario.id] = it.height }
                        .zIndex(if (dragged) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (dragged) dragOffset else 0f
                            shadowElevation = if (dragged) 8f else 0f
                            this.shape = shape
                        },
                ) {
                    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    ScenarioRow(
                        scenario = scenario,
                        dimmed = !enabled,
                        onClick = { onEdit(scenario) },
                        dragHandle = {
                            DragHandle(Modifier.pointerInput(scenario.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    draggedId = scenario.id
                                    dragOffset = 0f
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    dragOffset += amount.y
                                    val list = current
                                    val at = list.indexOfFirst { it.id == scenario.id }
                                    val height = heights[scenario.id]?.toFloat() ?: return@detectDragGesturesAfterLongPress
                                    if (dragOffset > height / 2 && at < list.lastIndex) {
                                        ScenarioStore.move(at, at + 1)
                                        dragOffset -= heights[list[at + 1].id]?.toFloat() ?: height
                                    } else if (dragOffset < -height / 2 && at > 0) {
                                        ScenarioStore.move(at, at - 1)
                                        dragOffset += heights[list[at - 1].id]?.toFloat() ?: height
                                    }
                                },
                                onDragEnd = {
                                    draggedId = null
                                    dragOffset = 0f
                                },
                                onDragCancel = {
                                    draggedId = null
                                    dragOffset = 0f
                                },
                            )
                            })
                        },
                    )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScenarioRow(scenario: Scenario, dimmed: Boolean, onClick: () -> Unit, dragHandle: @Composable () -> Unit) {
    ListItem(
        colors = if (dimmed) {
            inactiveListItemColors(MaterialTheme.colorScheme.surfaceContainerLow)
        } else {
            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        },
        leadingContent = { Icon(scenario.trigger.icon(), null) },
        headlineContent = { Text(scenario.name.ifBlank { stringResource(R.string.scenario_untitled) }) },
        supportingContent = {
            Column {
                Text(triggerSummary(scenario.trigger))
                scenario.conditions.forEach { Text(stringResource(R.string.scenario_and_condition, conditionSummary(it))) }
                scenario.timeWindow?.let { Text(timeWindowSummary(it)) }
                if (scenario.delayMinutes > 0 && scenario.trigger.hasEnd) {
                    Text(stringResource(R.string.scenario_delay_value, scenario.delayMinutes))
                }
                Text(
                    scenario.actions.map { actionSummary(it) }.joinToString(" · "),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = scenario.enabled,
                    onCheckedChange = { enabled ->
                        ScenarioStore.setEnabled(scenario.id, enabled)
                        ScenarioMonitor.refreshSensors()
                    },
                )
                dragHandle()
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun DragHandle(modifier: Modifier = Modifier) {
    Icon(
        Symbols.DragHandle,
        contentDescription = stringResource(R.string.scenario_reorder),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 8.dp).size(32.dp).padding(4.dp),
    )
}

/** Extra "and" conditions of a scenario, each editable and removable. */
@Composable
private fun ConditionsCard(
    conditions: List<ScenarioTrigger>,
    onEdit: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onAdd: () -> Unit,
) {
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
            Text(stringResource(R.string.scenario_conditions), style = MaterialTheme.typography.bodyLargeEmphasized)
            ParamHint(R.string.scenario_conditions_hint)
        }
        conditions.forEachIndexed { index, condition ->
            ListItem(
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                leadingContent = { Icon(condition.icon(), null) },
                headlineContent = { Text(conditionSummary(condition)) },
                trailingContent = {
                    IconButton(onClick = { onRemove(index) }, shapes = IconButtonDefaults.shapes()) {
                        Icon(Symbols.Close, stringResource(R.string.scenario_condition_remove))
                    }
                },
                modifier = Modifier.clickable { onEdit(index) },
            )
        }
        TextButton(onClick = onAdd, modifier = Modifier.padding(8.dp), shapes = ButtonDefaults.shapes()) {
            Icon(Symbols.Add, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.scenario_condition_add))
        }
    }
}

/** A full-screen editor for one "and" condition, with the same fields as the trigger. */
@Composable
private fun ConditionDialog(
    initial: ScenarioTrigger?,
    onDismiss: () -> Unit,
    onSave: (ScenarioTrigger) -> Unit,
) {
    val draft = rememberTriggerDraft(initial ?: ScenarioTrigger.WifiConnected(emptyList()))
    val condition = draft.build()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
                Text(
                    stringResource(if (initial == null) R.string.scenario_condition_add else R.string.scenario_condition_edit),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(16.dp),
                )
                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                ) {
                    RlmeCard(Modifier.fillMaxWidth()) {
                        TriggerFields(draft, CONDITION_KINDS, asCondition = true)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
                    Button(enabled = condition != null, onClick = { condition?.let(onSave) }, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.scenario_done))
                    }
                }
            }
        }
    }
}

/** Everything that must be on for the scenarios to run, with a button for each gap. */
@Composable
private fun ScenarioRequirementsCard(scenarios: List<Scenario>) {
    val context = LocalContext.current
    val uiPreferences by UiPreferences.state.collectAsStateWithLifecycle()
    var revision by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        revision++
        onPauseOrDispose { }
    }
    val active = scenarios.filter { it.enabled }
    val needsLocation = active.any { scenario -> scenario.allConditions.any { it.needsWifi || it.needsLocation } }
    val needsDnd = active.any { scenario -> scenario.actions.any { it is ScenarioAction.SetDoNotDisturb } }
    val dndAllowed = remember(revision) { hasDndAccess(context) }
    val foreground = remember(revision) { ScenarioPermissions.hasForegroundLocation(context) }
    val background = remember(revision) { ScenarioPermissions.hasBackgroundLocation(context) }
    val servicesOn = remember(revision) { ScenarioPermissions.locationServicesEnabled(context) }
    val backgroundPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        revision++
        ScenarioMonitor.refreshSensors()
    }
    val foregroundPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        revision++
        ScenarioMonitor.refreshSensors()
    }
    val items = buildList {
        if (active.isNotEmpty() && !uiPreferences.backgroundService) {
            add(
                Requirement(
                    text = R.string.scenario_need_background_service,
                    button = R.string.scenario_enable,
                ) {
                    UiPreferences.setBackgroundService(true)
                    HeadsetCompanionService.start(context)
                },
            )
        }
        if (needsLocation && !foreground) {
            add(Requirement(R.string.scenario_need_location, R.string.scenario_allow) {
                foregroundPermission.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            })
        } else if (needsLocation && !background && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            add(Requirement(R.string.scenario_need_background_location, R.string.scenario_allow) {
                backgroundPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            })
        }
        if (needsDnd && !dndAllowed) {
            add(Requirement(R.string.scenario_need_dnd_access, R.string.scenario_open_settings) {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                }
            })
        }
        if (needsLocation && !servicesOn) {
            add(Requirement(R.string.scenario_need_location_services, R.string.scenario_open_settings) {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }
            })
        }
    }
    if (items.isEmpty()) return
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items.forEach { requirement ->
                Text(stringResource(requirement.text), style = MaterialTheme.typography.bodyMedium)
                FilledTonalButton(onClick = requirement.onClick, shapes = ButtonDefaults.shapes()) { Text(stringResource(requirement.button)) }
            }
        }
    }
}

private class Requirement(val text: Int, val button: Int, val onClick: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ScenarioEditor(
    initial: Scenario,
    isNew: Boolean,
    onSave: (Scenario) -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(initial.name) }
    val draft = rememberTriggerDraft(initial.trigger)
    val kind = draft.kind
    var conditions by remember { mutableStateOf(initial.conditions) }
    // Index of the condition being edited; the list size means a new one.
    var editingCondition by remember { mutableStateOf<Int?>(null) }
    var delayMinutes by remember { mutableIntStateOf(initial.delayMinutes) }
    var timeWindow by remember { mutableStateOf(initial.timeWindow) }
    fun <T> action(pick: (ScenarioAction) -> T?): T? = initial.actions.firstNotNullOfOrNull(pick)
    var anc by remember { mutableStateOf(action { (it as? ScenarioAction.SetAnc)?.mode }) }
    var ancStrength by remember { mutableStateOf(action { (it as? ScenarioAction.SetAncStrength)?.strength }) }
    var gameMode by remember { mutableStateOf(action { (it as? ScenarioAction.SetGameMode)?.enabled }) }
    var eqPreset by remember { mutableStateOf(action { (it as? ScenarioAction.SetEqPreset)?.preset }) }
    var volume by remember { mutableStateOf(action { (it as? ScenarioAction.SetMediaVolume)?.percent }) }
    var features by remember {
        mutableStateOf(initial.actions.filterIsInstance<ScenarioAction.SetFeature>().associate { it.feature to it.enabled })
    }
    var phoneDnd by remember { mutableStateOf(action { (it as? ScenarioAction.SetDoNotDisturb)?.on }) }
    var resume by remember { mutableStateOf(ScenarioAction.ResumePlayback in initial.actions) }
    var applyOnConnect by remember { mutableStateOf(initial.applyOnConnect) }
    var notify by remember { mutableStateOf(initial.notify) }
    var revertOnEnd by remember { mutableStateOf(initial.revertOnEnd) }
    val ranMessage = stringResource(R.string.scenario_run_started)
    var editingTime by remember { mutableStateOf<Boolean?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val trigger = draft.build()
    // A strength means noise cancellation; with another mode it would be contradictory.
    val strength = ancStrength?.takeIf { anc == null || anc == AncMode.NOISE_CANCELLATION }
    val actions = listOfNotNull(
        anc?.let { ScenarioAction.SetAnc(it) },
        strength?.let { ScenarioAction.SetAncStrength(it) },
        gameMode?.let { ScenarioAction.SetGameMode(it) },
        eqPreset?.let { ScenarioAction.SetEqPreset(it) },
        volume?.let { ScenarioAction.SetMediaVolume(it) },
    ) + SCENARIO_FEATURES.mapNotNull { feature -> features[feature]?.let { ScenarioAction.SetFeature(feature, it) } } +
        listOfNotNull(
            phoneDnd?.let { ScenarioAction.SetDoNotDisturb(it) },
            ScenarioAction.ResumePlayback.takeIf { resume },
        )
    val canSave = trigger != null && actions.isNotEmpty()
    fun edited(): Scenario? = trigger?.let { ready ->
        initial.copy(
            name = name.trim(),
            trigger = ready,
            // The time itself is the condition; a window on top would only hide it.
            timeWindow = timeWindow.takeIf { kind != TriggerKind.AT_TIME },
            actions = actions,
            applyOnConnect = applyOnConnect,
            notify = notify,
            revertOnEnd = revertOnEnd && !kind.isMoment,
            conditions = conditions,
            delayMinutes = if (kind.isMoment) 0 else delayMinutes,
        )
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(60) },
                label = { Text(stringResource(R.string.scenario_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item { SettingsSectionTitle(stringResource(R.string.scenario_when)) }
        item {
            RlmeCard(Modifier.fillMaxWidth()) {
                TriggerFields(draft, TriggerKind.entries, asCondition = false)
            }
        }
        item {
            ConditionsCard(
                conditions = conditions,
                onEdit = { editingCondition = it },
                onRemove = { index -> conditions = conditions.filterIndexed { i, _ -> i != index } },
                onAdd = { editingCondition = conditions.size },
            )
        }
        if (kind != TriggerKind.AT_TIME) item {
            RlmeCard(Modifier.fillMaxWidth()) {
                RlmeToggleRow(
                    title = stringResource(R.string.scenario_time_window),
                    description = timeWindow?.let { timeWindowSummary(it) }
                        ?: stringResource(R.string.scenario_time_window_any),
                    checked = timeWindow != null,
                    onCheckedChange = { on ->
                        timeWindow = if (on) TimeWindow(8 * 60, 20 * 60) else null
                    },
                    leadingContent = { Icon(Symbols.Schedule, null) },
                )
                timeWindow?.let { window ->
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { editingTime = true }, shapes = ButtonDefaults.shapes()) {
                                Text(stringResource(R.string.scenario_time_from, formatMinutes(window.startMinutes)))
                            }
                            OutlinedButton(onClick = { editingTime = false }, shapes = ButtonDefaults.shapes()) {
                                Text(stringResource(R.string.scenario_time_to, formatMinutes(window.endMinutes)))
                            }
                        }
                        DayChips(days = window.days, onChange = { timeWindow = window.copy(days = it) })
                    }
                }
            }
        }
        item { SettingsSectionTitle(stringResource(R.string.scenario_then)) }
        item {
            RlmeCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.scenario_action_anc), style = MaterialTheme.typography.bodyLargeEmphasized)
                    ChoiceRow(
                        options = listOf(null, AncMode.NOISE_CANCELLATION, AncMode.TRANSPARENCY, AncMode.OFF),
                        selected = anc,
                        label = { mode -> mode?.let { ancTitle(it) } ?: stringResource(R.string.scenario_no_change) },
                        onSelect = { anc = it },
                    )
                    if (anc == null || anc == AncMode.NOISE_CANCELLATION) {
                        Text(stringResource(R.string.scenario_action_anc_strength), style = MaterialTheme.typography.bodyLargeEmphasized)
                        ChoiceRow(
                            options = listOf<AncStrength?>(null) + AncStrength.entries,
                            selected = ancStrength,
                            label = { it?.let { value -> localizedAncStrengthTitle(value) } ?: stringResource(R.string.scenario_no_change) },
                            onSelect = { ancStrength = it },
                        )
                    }
                    Text(stringResource(R.string.scenario_action_game_mode), style = MaterialTheme.typography.bodyLargeEmphasized)
                    ChoiceRow(
                        options = listOf(null, true, false),
                        selected = gameMode,
                        label = { value -> onOffLabel(value) },
                        onSelect = { gameMode = it },
                    )
                    Text(stringResource(R.string.scenario_action_eq), style = MaterialTheme.typography.bodyLargeEmphasized)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (listOf<EqPreset?>(null) + EqPreset.entries).forEach { preset ->
                            FilterChip(
                                selected = eqPreset == preset,
                                onClick = { eqPreset = preset },
                                label = {
                                    Text(preset?.localizedTitle() ?: stringResource(R.string.scenario_no_change))
                                },
                            )
                        }
                    }
                }
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SCENARIO_FEATURES.forEach { feature ->
                        Text(stringResource(feature.titleRes), style = MaterialTheme.typography.bodyLargeEmphasized)
                        ChoiceRow(
                            options = listOf(null, true, false),
                            selected = features[feature],
                            label = { value -> onOffLabel(value) },
                            onSelect = { value ->
                                features = if (value == null) features - feature else features + (feature to value)
                            },
                        )
                    }
                }
                Text(
                    stringResource(R.string.scenario_group_phone),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp),
                )
                RlmeToggleRow(
                    title = stringResource(R.string.scenario_action_volume),
                    description = volume?.let { stringResource(R.string.scenario_volume_value, it) }
                        ?: stringResource(R.string.scenario_no_change),
                    checked = volume != null,
                    onCheckedChange = { on -> volume = if (on) 50 else null },
                )
                volume?.let { value ->
                    Slider(
                        value = value.toFloat(),
                        onValueChange = { volume = (it / 5).toInt() * 5 },
                        valueRange = 0f..100f,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.scenario_action_phone_dnd), style = MaterialTheme.typography.bodyLargeEmphasized)
                    ChoiceRow(
                        options = listOf(null, true, false),
                        selected = phoneDnd,
                        label = { value -> onOffLabel(value) },
                        onSelect = { phoneDnd = it },
                    )
                    if (phoneDnd != null && !hasDndAccess(context)) ParamHint(R.string.scenario_dnd_access_hint)
                }
                RlmeToggleRow(
                    title = stringResource(R.string.scenario_action_resume),
                    description = stringResource(R.string.scenario_action_resume_detail),
                    checked = resume,
                    onCheckedChange = { resume = it },
                )
                Text(
                    stringResource(R.string.scenario_actions_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        item {
            RlmeCard(Modifier.fillMaxWidth()) {
                if (!kind.isMoment) {
                    RlmeToggleRow(
                        title = stringResource(R.string.scenario_revert),
                        description = stringResource(R.string.scenario_revert_detail),
                        checked = revertOnEnd,
                        onCheckedChange = { revertOnEnd = it },
                        leadingContent = { Icon(Symbols.Undo, null) },
                    )
                    RlmeToggleRow(
                        title = stringResource(R.string.scenario_delay),
                        description = if (delayMinutes > 0) {
                            stringResource(R.string.scenario_delay_value, delayMinutes)
                        } else {
                            stringResource(R.string.scenario_delay_off)
                        },
                        checked = delayMinutes > 0,
                        onCheckedChange = { on -> delayMinutes = if (on) 2 else 0 },
                        leadingContent = { Icon(Symbols.HourglassTop, null) },
                    )
                    if (delayMinutes > 0) {
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            ChoiceRow(
                                options = DELAY_CHOICES,
                                selected = delayMinutes,
                                label = { stringResource(R.string.scenario_minutes_short, it) },
                                onSelect = { delayMinutes = it },
                            )
                        }
                    }
                    if (trigger?.appliesOnConnect != false) RlmeToggleRow(
                        title = stringResource(R.string.scenario_apply_on_connect),
                        description = stringResource(R.string.scenario_apply_on_connect_detail),
                        checked = applyOnConnect,
                        onCheckedChange = { applyOnConnect = it },
                        leadingContent = { Icon(Symbols.AutoMode, null) },
                    )
                }
                RlmeToggleRow(
                    title = stringResource(R.string.scenario_notify),
                    description = stringResource(R.string.scenario_notify_detail),
                    checked = notify,
                    onCheckedChange = { notify = it },
                    leadingContent = { Icon(Symbols.Notifications, null) },
                )
            }
        }
        if (!canSave) item {
            Text(
                stringResource(
                    if (trigger == null) R.string.scenario_incomplete_trigger else R.string.scenario_incomplete_actions,
                ),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!isNew) {
                    TextButton(onClick = { confirmDelete = true }, shapes = ButtonDefaults.shapes()) {
                        Icon(Symbols.Delete, null)
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.scenario_delete))
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onCancel, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
                Button(
                    enabled = canSave,
                    onClick = { edited()?.let(onSave) },
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.scenario_save)) }
            }
        }
        item {
            // Actions only: runs without waiting for the condition, so it can be tried at once.
            OutlinedButton(
                enabled = actions.isNotEmpty(),
                onClick = {
                    val scenario = edited() ?: initial.copy(name = name.trim(), actions = actions)
                    HeadsetCompanionService.runScenario(context, scenario)
                    Toast.makeText(context, ranMessage, Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth(),
                shapes = ButtonDefaults.shapes(),
            ) {
                Icon(Symbols.PlayArrow, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.scenario_run_now))
            }
        }
    }

    editingTime?.let { start ->
        val window = timeWindow ?: return@let
        val minutes = if (start) window.startMinutes else window.endMinutes
        val pickerState = rememberTimePickerState(initialHour = minutes / 60, initialMinute = minutes % 60, is24Hour = true)
        AlertDialog(
            onDismissRequest = { editingTime = null },
            confirmButton = {
                TextButton(onClick = {
                    val value = pickerState.hour * 60 + pickerState.minute
                    timeWindow = if (start) window.copy(startMinutes = value) else window.copy(endMinutes = value)
                    editingTime = null
                },
                    shapes = ButtonDefaults.shapes(),) { Text(stringResource(R.string.scenario_done)) }
            },
            dismissButton = {
                TextButton(onClick = { editingTime = null }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
            },
            text = { TimePicker(state = pickerState) },
        )
    }
    editingCondition?.let { index ->
        ConditionDialog(
            initial = conditions.getOrNull(index),
            onDismiss = { editingCondition = null },
            onSave = { condition ->
                conditions = if (index < conditions.size) {
                    conditions.mapIndexed { i, old -> if (i == index) condition else old }
                } else {
                    conditions + condition
                }
                editingCondition = null
            },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.scenario_delete_title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                },
                    shapes = ButtonDefaults.shapes(),) { Text(stringResource(R.string.scenario_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/** Chips wrap to a new line, so long mode names stay readable on narrow screens. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> ChoiceRow(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(label(option)) },
            )
        }
    }
}

@Composable
internal fun ScenarioTrigger.icon() = when (this) {
    is ScenarioTrigger.WifiConnected -> Symbols.Wifi
    is ScenarioTrigger.WifiDisconnected -> Symbols.WifiOff
    is ScenarioTrigger.EnterArea, is ScenarioTrigger.ExitArea -> Symbols.LocationOn
    ScenarioTrigger.HeadsetConnected -> Symbols.Headphones
    is ScenarioTrigger.BluetoothConnected -> Symbols.BluetoothConnected
    is ScenarioTrigger.BluetoothDisconnected -> Symbols.BluetoothDisabled
    is ScenarioTrigger.AtTime -> Symbols.Schedule
    is ScenarioTrigger.EarbudsWorn -> Symbols.Hearing
    is ScenarioTrigger.BatteryBelow -> Symbols.BatteryAlert
    is ScenarioTrigger.DoNotDisturb -> Symbols.DoNotDisturbOn
    is ScenarioTrigger.PhoneCall -> if (started) Symbols.Call else Symbols.CallEnd
}

@Composable
internal fun triggerSummary(trigger: ScenarioTrigger): String = when (trigger) {
    is ScenarioTrigger.WifiConnected ->
        stringResource(R.string.scenario_summary_wifi_connected, ssidList(trigger.ssids))
    is ScenarioTrigger.WifiDisconnected ->
        stringResource(R.string.scenario_summary_wifi_disconnected, ssidList(trigger.ssids))
    is ScenarioTrigger.EnterArea -> stringResource(R.string.scenario_summary_enter_area, trigger.area.radiusMeters)
    is ScenarioTrigger.ExitArea -> stringResource(R.string.scenario_summary_exit_area, trigger.area.radiusMeters)
    ScenarioTrigger.HeadsetConnected -> stringResource(R.string.scenario_trigger_headset_connected)
    is ScenarioTrigger.BluetoothConnected ->
        stringResource(R.string.scenario_summary_bluetooth_connected, trigger.devices.joinToString(", ") { it.name })
    is ScenarioTrigger.BluetoothDisconnected ->
        stringResource(R.string.scenario_summary_bluetooth_disconnected, trigger.devices.joinToString(", ") { it.name })
    is ScenarioTrigger.AtTime -> stringResource(
        R.string.scenario_summary_at_time,
        formatMinutes(trigger.minutes),
        daysSummary(trigger.days),
    )
    is ScenarioTrigger.EarbudsWorn -> stringResource(
        when (trigger.wear) {
            WearCondition.BOTH_IN_EAR -> R.string.scenario_summary_wear_both
            WearCondition.ONE_IN_EAR -> R.string.scenario_summary_wear_one
            WearCondition.NONE_IN_EAR -> R.string.scenario_summary_wear_none
        },
    )
    is ScenarioTrigger.BatteryBelow -> stringResource(R.string.scenario_summary_battery_below, trigger.percent)
    is ScenarioTrigger.DoNotDisturb -> stringResource(
        if (trigger.on) R.string.scenario_summary_dnd_on else R.string.scenario_summary_dnd_off,
    )
    is ScenarioTrigger.PhoneCall -> stringResource(
        if (trigger.started) R.string.scenario_summary_call_started else R.string.scenario_summary_call_ended,
    )
}

/** A condition read as a state: "connected to", "in the area", "during a call". */
@Composable
private fun conditionSummary(condition: ScenarioTrigger): String = when (condition) {
    is ScenarioTrigger.WifiConnected -> stringResource(R.string.scenario_state_wifi_connected, ssidList(condition.ssids))
    is ScenarioTrigger.WifiDisconnected -> stringResource(R.string.scenario_state_wifi_disconnected, ssidList(condition.ssids))
    is ScenarioTrigger.EnterArea -> stringResource(R.string.scenario_state_in_area, condition.area.radiusMeters)
    is ScenarioTrigger.ExitArea -> stringResource(R.string.scenario_state_outside_area, condition.area.radiusMeters)
    is ScenarioTrigger.BluetoothConnected ->
        stringResource(R.string.scenario_state_bluetooth_connected, condition.devices.joinToString(", ") { it.name })
    is ScenarioTrigger.BluetoothDisconnected ->
        stringResource(R.string.scenario_state_bluetooth_disconnected, condition.devices.joinToString(", ") { it.name })
    is ScenarioTrigger.DoNotDisturb ->
        stringResource(if (condition.on) R.string.scenario_state_dnd_on else R.string.scenario_state_dnd_off)
    is ScenarioTrigger.PhoneCall ->
        stringResource(if (condition.started) R.string.scenario_call_ongoing else R.string.scenario_call_none)
    else -> triggerSummary(condition)
}

@Composable
private fun daysSummary(days: Set<DayOfWeek>): String {
    val locale = currentLocale()
    return if (days.size == DayOfWeek.entries.size) {
        stringResource(R.string.scenario_every_day)
    } else {
        days.sorted().joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale) }
    }
}

@Composable
private fun ssidList(ssids: List<String>): String =
    ssids.map { stringResource(R.string.scenario_wifi_quoted, it) }.joinToString(", ")

@Composable
private fun actionSummary(action: ScenarioAction): String = when (action) {
    is ScenarioAction.SetAnc -> ancTitle(action.mode)
    is ScenarioAction.SetGameMode -> stringResource(
        if (action.enabled) R.string.scenario_summary_game_on else R.string.scenario_summary_game_off,
    )
    is ScenarioAction.SetEqPreset -> action.preset.localizedTitle()
    is ScenarioAction.SetMediaVolume -> stringResource(R.string.scenario_volume_value, action.percent)
    is ScenarioAction.SetAncStrength -> localizedAncStrengthTitle(action.strength)
    is ScenarioAction.SetFeature -> stringResource(
        if (action.enabled) R.string.scenario_summary_feature_on else R.string.scenario_summary_feature_off,
        stringResource(action.feature.titleRes),
    )
    is ScenarioAction.SetDoNotDisturb -> stringResource(
        if (action.on) R.string.scenario_summary_phone_dnd_on else R.string.scenario_summary_phone_dnd_off,
    )
    ScenarioAction.ResumePlayback -> stringResource(R.string.scenario_action_resume)
}

@Composable
private fun onOffLabel(value: Boolean?): String = stringResource(
    when (value) {
        null -> R.string.scenario_no_change
        true -> R.string.scenario_on
        false -> R.string.scenario_off
    },
)

@Composable
private fun timeWindowSummary(window: TimeWindow): String {
    val days = daysSummary(window.days)
    return stringResource(
        R.string.scenario_time_window_summary,
        formatMinutes(window.startMinutes),
        formatMinutes(window.endMinutes),
        days,
    )
}

@Composable
internal fun currentLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.ROOT

@Composable
private fun ancTitle(mode: AncMode): String = LocalContext.current.localizedAncModeTitle(mode)

internal fun formatMinutes(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)

private val DELAY_CHOICES = listOf(1, 2, 5, 10, 15, 30)

/** Paired devices to choose from; the earbuds themselves are left out. */
@Composable
internal fun BluetoothPickerDialog(
    selected: List<BluetoothTarget>,
    onDismiss: () -> Unit,
    onConfirm: (List<BluetoothTarget>) -> Unit,
) {
    val context = LocalContext.current
    val headsetAddress = remember { HeadsetCompanionStore.read(context).deviceAddress?.uppercase() }
    val bonded = remember { bondedBluetoothDevices(context).filterNot { it.address == headsetAddress } }
    // Chosen devices that are no longer paired still show, so they can be removed.
    val shown = remember { bonded + selected.filterNot { s -> bonded.any { it.address == s.address } } }
    var checked by remember { mutableStateOf(selected.map { it.address }.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.scenario_pick_bluetooth)) },
        text = {
            if (shown.isEmpty()) {
                Text(stringResource(R.string.scenario_bluetooth_none))
            } else {
                LazyColumn {
                    items(shown, key = { it.address }) { device ->
                        val isChecked = device.address in checked
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(
                                    value = isChecked,
                                    role = Role.Checkbox,
                                    onValueChange = {
                                        checked = if (isChecked) checked - device.address else checked + device.address
                                    },
                                )
                                .padding(vertical = 10.dp),
                        ) {
                            Checkbox(checked = isChecked, onCheckedChange = null)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(device.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    device.address,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val kept = selected.filter { it.address in checked }
                val added = shown.filter { it.address in checked && kept.none { k -> k.address == it.address } }
                onConfirm(kept + added)
            },
                shapes = ButtonDefaults.shapes(),) { Text(stringResource(R.string.scenario_done)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
