package com.n4r.earpilot.ui

import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ButtonDefaults
import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.n4r.earpilot.R
import com.n4r.earpilot.scenario.BluetoothTarget
import com.n4r.earpilot.scenario.GeoArea
import com.n4r.earpilot.scenario.ScenarioMonitor
import com.n4r.earpilot.scenario.ScenarioPermissions
import com.n4r.earpilot.scenario.ScenarioTrigger
import com.n4r.earpilot.scenario.WearCondition
import com.n4r.earpilot.scenario.areaOrNull
import com.n4r.earpilot.scenario.cleanSsids
import com.n4r.earpilot.scenario.currentWifiSsid
import com.n4r.earpilot.scenario.requestCurrentLocation
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

internal enum class TriggerKind(val group: TriggerGroup) {
    WIFI_CONNECTED(TriggerGroup.PLACES),
    WIFI_DISCONNECTED(TriggerGroup.PLACES),
    ENTER_AREA(TriggerGroup.PLACES),
    EXIT_AREA(TriggerGroup.PLACES),
    BLUETOOTH_CONNECTED(TriggerGroup.PLACES),
    BLUETOOTH_DISCONNECTED(TriggerGroup.PLACES),
    HEADSET_CONNECTED(TriggerGroup.HEADSET),
    EARBUDS_WORN(TriggerGroup.HEADSET),
    BATTERY_BELOW(TriggerGroup.HEADSET),
    CALL(TriggerGroup.PHONE),
    DND(TriggerGroup.PHONE),
    AT_TIME(TriggerGroup.TIME),
    ;

    /** Some conditions are moments, not states: nothing to apply on connect or to revert. */
    val isMoment: Boolean get() = this == HEADSET_CONNECTED || this == AT_TIME
}

internal enum class TriggerGroup(val title: Int) {
    PLACES(R.string.scenario_group_places),
    HEADSET(R.string.scenario_group_headset),
    PHONE(R.string.scenario_group_phone),
    TIME(R.string.scenario_group_time),
}

/** States that can be added with "and"; moments cannot hold at the same time as something else. */
internal val CONDITION_KINDS = TriggerKind.entries.filterNot { it.isMoment }

internal fun ScenarioTrigger.kind(): TriggerKind = when (this) {
    is ScenarioTrigger.WifiConnected -> TriggerKind.WIFI_CONNECTED
    is ScenarioTrigger.WifiDisconnected -> TriggerKind.WIFI_DISCONNECTED
    is ScenarioTrigger.EnterArea -> TriggerKind.ENTER_AREA
    is ScenarioTrigger.ExitArea -> TriggerKind.EXIT_AREA
    ScenarioTrigger.HeadsetConnected -> TriggerKind.HEADSET_CONNECTED
    is ScenarioTrigger.BluetoothConnected -> TriggerKind.BLUETOOTH_CONNECTED
    is ScenarioTrigger.BluetoothDisconnected -> TriggerKind.BLUETOOTH_DISCONNECTED
    is ScenarioTrigger.AtTime -> TriggerKind.AT_TIME
    is ScenarioTrigger.EarbudsWorn -> TriggerKind.EARBUDS_WORN
    is ScenarioTrigger.BatteryBelow -> TriggerKind.BATTERY_BELOW
    is ScenarioTrigger.DoNotDisturb -> TriggerKind.DND
    is ScenarioTrigger.PhoneCall -> TriggerKind.CALL
}

/** A trigger being edited: every kind keeps its own fields, so switching kinds loses nothing. */
@Stable
internal class TriggerDraft(initial: ScenarioTrigger) {
    var kind by mutableStateOf(initial.kind())
    var ssids by mutableStateOf(
        when (initial) {
            is ScenarioTrigger.WifiConnected -> initial.ssids
            is ScenarioTrigger.WifiDisconnected -> initial.ssids
            else -> emptyList()
        },
    )
    var ssidInput by mutableStateOf("")
    private val initialArea = initial.areaOrNull()
    var latitude by mutableStateOf(initialArea?.takeIf { it.latitude != 0.0 }?.latitude?.toString().orEmpty())
    var longitude by mutableStateOf(initialArea?.takeIf { it.longitude != 0.0 }?.longitude?.toString().orEmpty())
    var radius by mutableIntStateOf(initialArea?.radiusMeters ?: DEFAULT_RADIUS_M)
    var btDevices by mutableStateOf(
        when (initial) {
            is ScenarioTrigger.BluetoothConnected -> initial.devices
            is ScenarioTrigger.BluetoothDisconnected -> initial.devices
            else -> emptyList<BluetoothTarget>()
        },
    )
    var atMinutes by mutableIntStateOf((initial as? ScenarioTrigger.AtTime)?.minutes ?: (23 * 60))
    var atDays by mutableStateOf((initial as? ScenarioTrigger.AtTime)?.days ?: DayOfWeek.entries.toSet())
    var wear by mutableStateOf((initial as? ScenarioTrigger.EarbudsWorn)?.wear ?: WearCondition.BOTH_IN_EAR)
    var batteryPercent by mutableIntStateOf((initial as? ScenarioTrigger.BatteryBelow)?.percent ?: DEFAULT_BATTERY_PERCENT)
    var dndOn by mutableStateOf((initial as? ScenarioTrigger.DoNotDisturb)?.on ?: true)
    var callStarted by mutableStateOf((initial as? ScenarioTrigger.PhoneCall)?.started ?: true)

    fun addSsid(value: String) {
        ssids = cleanSsids(ssids + value)
        ssidInput = ""
    }

    fun setPlace(lat: Double, lon: Double) {
        latitude = "%.6f".format(Locale.US, lat)
        longitude = "%.6f".format(Locale.US, lon)
    }

    val area: GeoArea?
        get() {
            val lat = latitude.replace(',', '.').toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
            val lon = longitude.replace(',', '.').toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
            return if (lat != null && lon != null) GeoArea(lat, lon, radius) else null
        }

    /** The trigger, or null while a required field (a network, a place, a device) is missing. */
    fun build(): ScenarioTrigger? = when (kind) {
        // A name typed but not yet added with "+" still counts.
        TriggerKind.WIFI_CONNECTED -> cleanSsids(ssids + ssidInput).takeIf { it.isNotEmpty() }
            ?.let { ScenarioTrigger.WifiConnected(it) }
        TriggerKind.WIFI_DISCONNECTED -> cleanSsids(ssids + ssidInput).takeIf { it.isNotEmpty() }
            ?.let { ScenarioTrigger.WifiDisconnected(it) }
        TriggerKind.ENTER_AREA -> area?.let { ScenarioTrigger.EnterArea(it) }
        TriggerKind.EXIT_AREA -> area?.let { ScenarioTrigger.ExitArea(it) }
        TriggerKind.HEADSET_CONNECTED -> ScenarioTrigger.HeadsetConnected
        TriggerKind.BLUETOOTH_CONNECTED -> btDevices.takeIf { it.isNotEmpty() }?.let { ScenarioTrigger.BluetoothConnected(it) }
        TriggerKind.BLUETOOTH_DISCONNECTED -> btDevices.takeIf { it.isNotEmpty() }
            ?.let { ScenarioTrigger.BluetoothDisconnected(it) }
        TriggerKind.AT_TIME -> ScenarioTrigger.AtTime(atMinutes, atDays)
        TriggerKind.EARBUDS_WORN -> ScenarioTrigger.EarbudsWorn(wear)
        TriggerKind.BATTERY_BELOW -> ScenarioTrigger.BatteryBelow(batteryPercent)
        TriggerKind.DND -> ScenarioTrigger.DoNotDisturb(dndOn)
        TriggerKind.CALL -> ScenarioTrigger.PhoneCall(callStarted)
    }
}

@Composable
internal fun rememberTriggerDraft(initial: ScenarioTrigger): TriggerDraft = remember { TriggerDraft(initial) }

/**
 * The choice of a trigger and its settings. As a condition ("and") the same kinds read as
 * states: "in the area" rather than "entering the area".
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TriggerFields(draft: TriggerDraft, kinds: List<TriggerKind>, asCondition: Boolean) {
    val context = LocalContext.current
    var pickingWifi by remember { mutableStateOf(false) }
    var pickingBluetooth by remember { mutableStateOf(false) }
    var pickingOnMap by remember { mutableStateOf(false) }
    var editingAtTime by remember { mutableStateOf(false) }
    var locating by remember { mutableStateOf(false) }
    val noWifiMessage = stringResource(R.string.scenario_no_current_wifi)
    val noLocationMessage = stringResource(R.string.scenario_no_current_location)
    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { ScenarioMonitor.refreshSensors() }
    fun ensureLocationPermission(): Boolean {
        if (ScenarioPermissions.hasForegroundLocation(context)) return true
        locationPermission.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
        return false
    }

    Column(Modifier.selectableGroup()) {
        kinds.forEachIndexed { index, option ->
            if (index == 0 || kinds[index - 1].group != option.group) {
                Text(
                    stringResource(option.group.title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = option == draft.kind,
                        role = Role.RadioButton,
                        onClick = { draft.kind = option },
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                RadioButton(selected = option == draft.kind, onClick = null)
                Spacer(Modifier.width(12.dp))
                Text(
                    stringResource(if (asCondition) option.conditionTitle() else option.title()),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
    val kind = draft.kind
    val fields = Modifier.padding(16.dp)
    val spacing = Arrangement.spacedBy(8.dp)
    when (kind) {
        TriggerKind.WIFI_CONNECTED, TriggerKind.WIFI_DISCONNECTED -> Column(fields, verticalArrangement = spacing) {
            ParamHint(if (kind == TriggerKind.WIFI_CONNECTED) R.string.scenario_wifi_any_hint else R.string.scenario_wifi_all_hint)
            if (draft.ssids.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    draft.ssids.forEach { network ->
                        InputChip(
                            selected = false,
                            onClick = { draft.ssids = draft.ssids - network },
                            label = { Text(network) },
                            leadingIcon = { Icon(Symbols.Wifi, null, Modifier.size(18.dp)) },
                            trailingIcon = {
                                Icon(
                                    Symbols.Close,
                                    stringResource(R.string.scenario_wifi_remove, network),
                                    Modifier.size(18.dp),
                                )
                            },
                        )
                    }
                }
            }
            OutlinedTextField(
                value = draft.ssidInput,
                onValueChange = { draft.ssidInput = it.take(32) },
                label = {
                    Text(
                        stringResource(
                            if (draft.ssids.isEmpty()) R.string.scenario_wifi_name else R.string.scenario_wifi_add_another,
                        ),
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { draft.addSsid(draft.ssidInput) }),
                trailingIcon = {
                    IconButton(
                        enabled = draft.ssidInput.isNotBlank(),
                        onClick = { draft.addSsid(draft.ssidInput) },
                        shapes = IconButtonDefaults.shapes(),
                    ) { Icon(Symbols.Add, stringResource(R.string.scenario_wifi_add)) }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { if (ensureLocationPermission()) pickingWifi = true }, shapes = ButtonDefaults.shapes()) {
                    Icon(Symbols.List, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.scenario_pick_wifi))
                }
                OutlinedButton(onClick = {
                    if (ensureLocationPermission()) {
                        val current = currentWifiSsid(context)
                        if (current != null) {
                            draft.addSsid(current)
                        } else {
                            Toast.makeText(context, noWifiMessage, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                    shapes = ButtonDefaults.shapes(),) {
                    Icon(Symbols.Wifi, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.scenario_use_current_wifi))
                }
            }
        }
        TriggerKind.ENTER_AREA, TriggerKind.EXIT_AREA -> Column(fields, verticalArrangement = spacing) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { pickingOnMap = true }, shapes = ButtonDefaults.shapes()) {
                    Icon(Symbols.Map, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.scenario_pick_on_map))
                }
                OutlinedButton(
                    enabled = !locating,
                    onClick = {
                        if (ensureLocationPermission()) {
                            locating = true
                            requestCurrentLocation(context) { point ->
                                locating = false
                                if (point != null) {
                                    draft.setPlace(point.latitude, point.longitude)
                                } else {
                                    Toast.makeText(context, noLocationMessage, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Icon(Symbols.MyLocation, null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(
                            if (locating) R.string.scenario_locating else R.string.scenario_use_current_location,
                        ),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft.latitude,
                    onValueChange = { draft.latitude = it.take(14) },
                    label = { Text(stringResource(R.string.scenario_latitude)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = draft.longitude,
                    onValueChange = { draft.longitude = it.take(14) },
                    label = { Text(stringResource(R.string.scenario_longitude)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
            }
            Text(stringResource(R.string.scenario_radius, draft.radius))
            Slider(
                value = draft.radius.toFloat(),
                onValueChange = { draft.radius = (it / 50).toInt() * 50 },
                valueRange = 100f..2_000f,
            )
            ParamHint(R.string.scenario_area_hint)
        }
        TriggerKind.BLUETOOTH_CONNECTED, TriggerKind.BLUETOOTH_DISCONNECTED -> Column(fields, verticalArrangement = spacing) {
            ParamHint(
                if (kind == TriggerKind.BLUETOOTH_CONNECTED) {
                    R.string.scenario_bluetooth_any_hint
                } else {
                    R.string.scenario_bluetooth_all_hint
                },
            )
            if (draft.btDevices.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    draft.btDevices.forEach { device ->
                        InputChip(
                            selected = false,
                            onClick = { draft.btDevices = draft.btDevices - device },
                            label = { Text(device.name) },
                            leadingIcon = { Icon(Symbols.Bluetooth, null, Modifier.size(18.dp)) },
                            trailingIcon = {
                                Icon(
                                    Symbols.Close,
                                    stringResource(R.string.scenario_wifi_remove, device.name),
                                    Modifier.size(18.dp),
                                )
                            },
                        )
                    }
                }
            }
            FilledTonalButton(onClick = { pickingBluetooth = true }, shapes = ButtonDefaults.shapes()) {
                Icon(Symbols.List, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.scenario_pick_bluetooth))
            }
        }
        TriggerKind.HEADSET_CONNECTED -> Unit
        TriggerKind.AT_TIME -> Column(fields, verticalArrangement = spacing) {
            OutlinedButton(onClick = { editingAtTime = true }, shapes = ButtonDefaults.shapes()) {
                Icon(Symbols.Schedule, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.scenario_at_time_value, formatMinutes(draft.atMinutes)))
            }
            DayChips(days = draft.atDays, onChange = { draft.atDays = it })
            ParamHint(R.string.scenario_at_time_hint)
        }
        TriggerKind.EARBUDS_WORN -> Column(fields, verticalArrangement = spacing) {
            ChoiceRow(
                options = WearCondition.entries,
                selected = draft.wear,
                label = { stringResource(it.title()) },
                onSelect = { draft.wear = it },
            )
            ParamHint(R.string.scenario_wear_hint)
        }
        TriggerKind.BATTERY_BELOW -> Column(fields, verticalArrangement = spacing) {
            Text(stringResource(R.string.scenario_battery_value, draft.batteryPercent))
            Slider(
                value = draft.batteryPercent.toFloat(),
                onValueChange = { draft.batteryPercent = ((it / 5).roundToInt() * 5).coerceIn(5, 50) },
                valueRange = 5f..50f,
                steps = 8,
            )
            ParamHint(R.string.scenario_battery_hint)
        }
        TriggerKind.DND -> Column(fields, verticalArrangement = spacing) {
            ChoiceRow(
                options = listOf(true, false),
                selected = draft.dndOn,
                label = {
                    stringResource(
                        when {
                            asCondition && it -> R.string.scenario_dnd_is_on
                            asCondition -> R.string.scenario_dnd_is_off
                            it -> R.string.scenario_dnd_turned_on
                            else -> R.string.scenario_dnd_turned_off
                        },
                    )
                },
                onSelect = { draft.dndOn = it },
            )
            ParamHint(R.string.scenario_dnd_hint)
        }
        TriggerKind.CALL -> Column(fields, verticalArrangement = spacing) {
            ChoiceRow(
                options = listOf(true, false),
                selected = draft.callStarted,
                label = {
                    stringResource(
                        when {
                            asCondition && it -> R.string.scenario_call_ongoing
                            asCondition -> R.string.scenario_call_none
                            it -> R.string.scenario_call_started
                            else -> R.string.scenario_call_ended
                        },
                    )
                },
                onSelect = { draft.callStarted = it },
            )
            ParamHint(R.string.scenario_call_hint)
        }
    }

    if (editingAtTime) {
        val pickerState = rememberTimePickerState(
            initialHour = draft.atMinutes / 60,
            initialMinute = draft.atMinutes % 60,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { editingAtTime = false },
            confirmButton = {
                TextButton(onClick = {
                    draft.atMinutes = pickerState.hour * 60 + pickerState.minute
                    editingAtTime = false
                },
                    shapes = ButtonDefaults.shapes(),) { Text(stringResource(R.string.scenario_done)) }
            },
            dismissButton = {
                TextButton(onClick = { editingAtTime = false }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
            },
            text = { TimePicker(state = pickerState) },
        )
    }
    if (pickingWifi) {
        WifiPickerSheet(
            selected = cleanSsids(draft.ssids + draft.ssidInput),
            onDismiss = { pickingWifi = false },
            onConfirm = { picked ->
                draft.ssids = picked
                draft.ssidInput = ""
                pickingWifi = false
            },
        )
    }
    if (pickingBluetooth) {
        BluetoothPickerDialog(
            selected = draft.btDevices,
            onDismiss = { pickingBluetooth = false },
            onConfirm = {
                draft.btDevices = it
                pickingBluetooth = false
            },
        )
    }
    if (pickingOnMap) {
        MapPickerDialog(
            initial = draft.area,
            initialRadius = draft.radius,
            onDismiss = { pickingOnMap = false },
            onPick = { lat, lon, radius ->
                draft.setPlace(lat, lon)
                draft.radius = radius
                pickingOnMap = false
            },
        )
    }
}

/** Days of the week; at least one stays selected. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DayChips(days: Set<DayOfWeek>, onChange: (Set<DayOfWeek>) -> Unit) {
    val locale = currentLocale()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DayOfWeek.entries.forEach { day ->
            FilterChip(
                selected = day in days,
                onClick = {
                    val next = if (day in days) days - day else days + day
                    if (next.isNotEmpty()) onChange(next)
                },
                label = { Text(day.getDisplayName(TextStyle.SHORT, locale)) },
            )
        }
    }
}

@Composable
internal fun ParamHint(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun WearCondition.title(): Int = when (this) {
    WearCondition.BOTH_IN_EAR -> R.string.scenario_wear_both
    WearCondition.ONE_IN_EAR -> R.string.scenario_wear_one
    WearCondition.NONE_IN_EAR -> R.string.scenario_wear_none
}

private fun TriggerKind.title(): Int = when (this) {
    TriggerKind.WIFI_CONNECTED -> R.string.scenario_trigger_wifi_connected
    TriggerKind.WIFI_DISCONNECTED -> R.string.scenario_trigger_wifi_disconnected
    TriggerKind.ENTER_AREA -> R.string.scenario_trigger_enter_area
    TriggerKind.EXIT_AREA -> R.string.scenario_trigger_exit_area
    TriggerKind.HEADSET_CONNECTED -> R.string.scenario_trigger_headset_connected
    TriggerKind.BLUETOOTH_CONNECTED -> R.string.scenario_trigger_bluetooth_connected
    TriggerKind.BLUETOOTH_DISCONNECTED -> R.string.scenario_trigger_bluetooth_disconnected
    TriggerKind.AT_TIME -> R.string.scenario_trigger_at_time
    TriggerKind.EARBUDS_WORN -> R.string.scenario_trigger_earbuds_worn
    TriggerKind.BATTERY_BELOW -> R.string.scenario_trigger_battery_below
    TriggerKind.DND -> R.string.scenario_trigger_dnd
    TriggerKind.CALL -> R.string.scenario_trigger_call
}

private fun TriggerKind.conditionTitle(): Int = when (this) {
    TriggerKind.WIFI_CONNECTED -> R.string.scenario_condition_wifi_connected
    TriggerKind.WIFI_DISCONNECTED -> R.string.scenario_condition_wifi_disconnected
    TriggerKind.ENTER_AREA -> R.string.scenario_condition_in_area
    TriggerKind.EXIT_AREA -> R.string.scenario_condition_outside_area
    TriggerKind.BLUETOOTH_CONNECTED -> R.string.scenario_condition_bluetooth_connected
    TriggerKind.BLUETOOTH_DISCONNECTED -> R.string.scenario_condition_bluetooth_disconnected
    TriggerKind.EARBUDS_WORN -> R.string.scenario_condition_earbuds_worn
    TriggerKind.BATTERY_BELOW -> R.string.scenario_trigger_battery_below
    TriggerKind.DND -> R.string.scenario_trigger_dnd
    TriggerKind.CALL -> R.string.scenario_trigger_call
    // Not offered as conditions.
    TriggerKind.HEADSET_CONNECTED, TriggerKind.AT_TIME -> title()
}

internal const val DEFAULT_RADIUS_M = 200
private const val DEFAULT_BATTERY_PERCENT = 20
