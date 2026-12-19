package com.n4r.earpilot.ui

import com.n4r.earpilot.protocol.byComponent
import com.n4r.earpilot.viewmodel.PageData
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.protocol.EarbudPlacement
import com.n4r.earpilot.repository.EarbudRuntimeInput
import com.n4r.earpilot.artwork.ArtworkFraming
import com.n4r.earpilot.companion.localizedRemainingEstimate
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.artwork.HeadsetArtwork
import com.n4r.earpilot.artwork.HeadsetImageSource
import com.n4r.earpilot.diagnostics.AudioDiagnosticsController
import com.n4r.earpilot.diagnostics.AudioRouteInfo
import com.n4r.earpilot.protocol.*
import com.n4r.earpilot.repository.*
import com.n4r.earpilot.transport.*
import com.n4r.earpilot.viewmodel.MainViewModel
import com.n4r.earpilot.viewmodel.messageRes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
@Composable
internal fun DeviceInfoPage(vm: MainViewModel, connection: TransportState) {
    val state by vm.tlState.collectAsStateWithLifecycle()
    val devices by vm.devices.collectAsStateWithLifecycle()
    val rememberedAddress by vm.rememberedDeviceAddress.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val family by vm.protocolFamily.collectAsStateWithLifecycle()
    val firstConnectedAt by vm.firstConnectedAt.collectAsStateWithLifecycle()
    val busy by vm.commandBusy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val sampleRateUnit = stringResource(R.string.device_info_sample_rate_unit)
    var route by remember { mutableStateOf<AudioRouteInfo?>(null) }
    LaunchedEffect(connection, rememberedAddress) {
        route = AudioDiagnosticsController.inspectRoute(context, rememberedAddress)
    }
    val device = devices.firstOrNull { it.address.equals(rememberedAddress, ignoreCase = true) }
    val tlReady = connection is TransportState.Ready && family == ProtocolFamily.TL_OPPO_V1
    // Filled in when the page opens instead of showing "not read".
    val usageLoading = rememberPageLoad(
        vm,
        PageData.USE_TIME,
        tlReady && state.capabilities?.useTime != false && state.leftUseTimeMinutes == null && state.rightUseTimeMinutes == null,
    )
    val firmwareLoading = rememberPageLoad(
        vm,
        PageData.OVERVIEW,
        tlReady && state.capabilities?.firmwareVersions != false && state.firmwareVersions.isEmpty(),
    )
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            RlmeCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.device_info_connection), style = MaterialTheme.typography.titleLarge)
                    InfoRow(stringResource(R.string.device_info_model), device?.name ?: stringResource(R.string.devices_default_name))
                    InfoRow(stringResource(R.string.device_info_mac), rememberedAddress ?: stringResource(R.string.device_info_not_selected))
                    InfoRow(stringResource(R.string.device_info_transport), mode.title)
                    InfoRow(stringResource(R.string.device_info_state), connection.label())
                    InfoRow(stringResource(R.string.device_info_protocol), localizedProtocolFamily(family))
                }
            }
        }
        item {
            RlmeCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.device_info_usage), style = MaterialTheme.typography.titleLarge)
                    if (usageLoading) {
                        LoadingRow()
                    } else if (state.capabilities?.useTime == false) {
                        Text(stringResource(R.string.device_info_usage_unsupported), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        InfoRow(stringResource(R.string.controls_left_earbud), localizedUseTime(state.leftUseTimeMinutes))
                        InfoRow(stringResource(R.string.controls_right_earbud), localizedUseTime(state.rightUseTimeMinutes))
                        state.caseUseTimeMinutes?.let { InfoRow(stringResource(R.string.battery_case), localizedUseTime(it)) }
                    }
                    InfoRow(stringResource(R.string.device_info_first_connected), localizedLocalDateTime(firstConnectedAt))
                    Text(
                        stringResource(R.string.device_info_usage_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item {
            RlmeCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.device_info_audio_route), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        IconButton(onClick = { route = AudioDiagnosticsController.inspectRoute(context, rememberedAddress) }, shapes = IconButtonDefaults.shapes()) {
                            Icon(Symbols.Refresh, stringResource(R.string.device_info_refresh_audio_route))
                        }
                    }
                    InfoRow(stringResource(R.string.headset_device), route?.name ?: stringResource(R.string.device_info_audio_route_missing))
                    route?.let {
                        InfoRow(stringResource(R.string.device_info_profile), it.type)
                        InfoRow(
                            stringResource(R.string.device_info_route_rates),
                            it.sampleRates.takeIf(List<Int>::isNotEmpty)?.joinToString { rate ->
                                "${rate / 1_000} $sampleRateUnit"
                            } ?: stringResource(R.string.device_info_not_reported),
                        )
                    }
                    Text(
                        stringResource(R.string.device_info_audio_route_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item {
            RlmeCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.device_info_components), style = MaterialTheme.typography.titleLarge)
                    InfoRow(stringResource(R.string.controls_left_earbud), localizedBatteryAndWear(state.leftBattery, state.leftWear))
                    InfoRow(stringResource(R.string.battery_case), localizedBatteryAndCase(state.caseBattery?.takeUnless { it.level == 0 }, state.caseCoverClosed))
                    InfoRow(stringResource(R.string.controls_right_earbud), localizedBatteryAndWear(state.rightBattery, state.rightWear))
                }
            }
        }
        item {
            RlmeCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.device_info_firmware), style = MaterialTheme.typography.titleLarge)
                    if (firmwareLoading) {
                        LoadingRow()
                    } else if (state.firmwareVersions.isEmpty()) {
                        Text(stringResource(R.string.device_info_firmware_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        // One block per part with named versions instead of unlabeled raw entries.
                        state.firmwareVersions.byComponent().forEach { component ->
                            Text(
                                localizedComponentName(component.deviceType),
                                style = MaterialTheme.typography.titleSmallEmphasized,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                            component.firmware?.let { InfoRow(stringResource(R.string.device_info_firmware_version), it) }
                            component.hardware?.let { InfoRow(stringResource(R.string.device_info_hardware_version), it) }
                            component.vendor?.let { InfoRow(stringResource(R.string.device_info_vendor_version), it) }
                        }
                    }
                    state.capabilities?.let {
                        InfoRow(stringResource(R.string.device_info_capabilities), stringResource(R.string.device_info_received))
                    }
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Symbols.HealthAndSafety,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.diagnostics_device_state), style = MaterialTheme.typography.titleLarge)
                            Text(
                                stringResource(R.string.device_info_safe_diagnostics),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = vm::requestExtendedDiagnostics,
                            enabled = !busy &&
                                connection is TransportState.Ready &&
                                family == ProtocolFamily.TL_OPPO_V1,
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(Symbols.Refresh, stringResource(R.string.device_info_refresh_diagnostics))
                        }
                    }
                    Text(
                        stringResource(R.string.device_info_diagnostics_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    state.extendedDiagnostics.lastError?.let { error ->
                        Text(localizedDiagnosticError(error), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        extendedDiagnosticsDataItems(state.extendedDiagnostics)
    }
}

@Composable
private fun localizedProtocolFamily(family: ProtocolFamily): String = when (family) {
    ProtocolFamily.UNKNOWN -> stringResource(R.string.device_info_protocol_unknown)
    else -> family.title
}

@Composable
private fun localizedUseTime(minutes: Int?): String {
    if (minutes == null) return stringResource(R.string.device_info_not_read)
    val hours = minutes / 60
    val remainder = minutes % 60
    return when {
        hours > 0 && remainder > 0 -> stringResource(R.string.device_info_hours_minutes, hours, remainder)
        hours > 0 -> stringResource(R.string.device_info_hours, hours)
        else -> stringResource(R.string.device_info_minutes, remainder)
    }
}

@Composable
internal fun localizedLocalDateTime(timestamp: Long?): String =
    if (timestamp == null || timestamp <= 0L) {
        stringResource(R.string.device_info_not_saved)
    } else {
        formatLocalDateTime(timestamp)
    }

@Composable
private fun localizedBatteryAndWear(battery: BatteryState?, wear: WearState?): String {
    val batteryText = battery?.let {
        if (it.charging) stringResource(R.string.device_info_battery_charging, it.level)
        else stringResource(R.string.device_info_battery_value, it.level)
    } ?: stringResource(R.string.device_info_battery_unknown)
    val wearText = when {
        wear == null -> stringResource(R.string.device_info_position_unknown)
        wear.inEar -> stringResource(R.string.controls_wear_in_ear)
        wear.inBox -> stringResource(R.string.controls_wear_in_case)
        else -> stringResource(R.string.controls_wear_outside_case)
    }
    return stringResource(R.string.device_info_component_state, batteryText, wearText)
}

@Composable
private fun localizedBatteryAndCase(battery: BatteryState?, coverClosed: Boolean?): String {
    val batteryText = battery?.let {
        if (it.charging) stringResource(R.string.device_info_battery_charging, it.level)
        else stringResource(R.string.device_info_battery_value, it.level)
    } ?: stringResource(R.string.device_info_battery_unknown)
    val coverText = when (coverClosed) {
        true -> stringResource(R.string.device_info_case_closed)
        false -> stringResource(R.string.device_info_case_open)
        null -> stringResource(R.string.device_info_case_unknown)
    }
    return stringResource(R.string.device_info_component_state, batteryText, coverText)
}

/** Device types of firmware entries: 1 left, 2 right, 3 case. */
@Composable
internal fun localizedComponentName(deviceType: Int): String = when (deviceType) {
    1 -> stringResource(R.string.controls_left_earbud)
    2 -> stringResource(R.string.controls_right_earbud)
    3 -> stringResource(R.string.battery_case)
    else -> stringResource(R.string.controls_touch_device, deviceType)
}

@Composable
private fun localizedDiagnosticError(error: ExtendedDiagnosticError): String = when (error) {
    is ExtendedDiagnosticError.Status -> stringResource(R.string.device_info_diagnostic_status, error.status)
    ExtendedDiagnosticError.MalformedResponse -> stringResource(R.string.device_info_diagnostic_malformed)
    ExtendedDiagnosticError.MissingCommand -> stringResource(R.string.device_info_diagnostic_missing_command)
    is ExtendedDiagnosticError.CommandRejected -> stringResource(R.string.device_info_diagnostic_rejected, error.command)
    is ExtendedDiagnosticError.MissingEar -> stringResource(R.string.device_info_diagnostic_missing_ear)
    is ExtendedDiagnosticError.Transport -> stringResource(error.kind?.messageRes ?: R.string.message_error_generic)
}

private enum class BatteryHistoryRange(val durationMillis: Long) {
    DAY(24L * 60L * 60L * 1_000L),
    WEEK(7L * 24L * 60L * 60L * 1_000L),
}

@Composable
internal fun currentHeadsetArtwork(vm: MainViewModel): HeadsetArtwork? {
    val devices by vm.devices.collectAsStateWithLifecycle()
    val rememberedAddress by vm.rememberedDeviceAddress.collectAsStateWithLifecycle()
    val deviceName = devices.firstOrNull {
        it.address.equals(rememberedAddress, ignoreCase = true)
    }?.name
    return rememberHeadsetArtwork(deviceName)
}

@Composable
internal fun BatteryHistoryPage(vm: MainViewModel) {
    val history by vm.batteryHistory.collectAsStateWithLifecycle()
    val tlState by vm.tlState.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val artwork = currentHeadsetArtwork(vm)
    // Placement is live data: it only applies while the headset of this history is connected.
    val livePlacement = (connection as? TransportState.Ready)?.address
        ?.equals(history.deviceAddress, ignoreCase = true) == true
    val leftInCase = livePlacement && tlState.leftWear?.placement == EarbudPlacement.IN_CASE
    val rightInCase = livePlacement && tlState.rightWear?.placement == EarbudPlacement.IN_CASE
    var selectedRange by remember { mutableStateOf(BatteryHistoryRange.DAY) }
    var confirmClear by remember { mutableStateOf(false) }
    // The estimate is counted from "now", so it must keep moving between samples.
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(ESTIMATE_REFRESH_MILLIS)
            value = System.currentTimeMillis()
        }
    }
    val windowStart = now - selectedRange.durationMillis
    val leftEstimate = if (leftInCase) null else BatteryHistoryAnalyzer.estimate(history.left, now)
    val rightEstimate = if (rightInCase) null else BatteryHistoryAnalyzer.estimate(history.right, now)
    val caseCharges = BatteryHistoryAnalyzer.caseCharges(history.case, history.left, history.right)
    val headsetEstimate = BatteryHistoryAnalyzer.headset(
        EarbudRuntimeInput(history.left, inUse = !leftInCase),
        EarbudRuntimeInput(history.right, inUse = !rightInCase),
        now,
    )

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        headsetEstimate?.let { headset ->
            item { HeadsetRuntimeCard(headset) }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BatteryHistoryRange.entries.forEach { range ->
                    FilterChip(
                        selected = selectedRange == range,
                        onClick = { selectedRange = range },
                        label = { Text(localizedBatteryHistoryRange(range)) },
                        leadingIcon = if (selectedRange == range) {
                            { Icon(Symbols.Check, null, Modifier.size(18.dp)) }
                        } else {
                            null
                        },
                    )
                }
            }
        }

        item {
            BatteryHistoryComponentCard(
                title = stringResource(R.string.controls_left_earbud),
                icon = Symbols.Earbuds,
                artworkRes = artwork?.leftEarbud,
                allPoints = history.left,
                estimate = leftEstimate,
                inCase = leftInCase,
                windowStart = windowStart,
                windowEnd = now,
                range = selectedRange,
                lineColor = MaterialTheme.colorScheme.primary,
            )
        }
        item {
            BatteryHistoryComponentCard(
                title = stringResource(R.string.battery_case),
                icon = Symbols.Inventory2,
                artworkRes = artwork?.closedCase,
                allPoints = history.case,
                estimate = null,
                summary = { CaseChargesSummary(caseCharges) },
                windowStart = windowStart,
                windowEnd = now,
                range = selectedRange,
                lineColor = MaterialTheme.colorScheme.tertiary,
            )
        }
        item {
            BatteryHistoryComponentCard(
                title = stringResource(R.string.controls_right_earbud),
                icon = Symbols.Earbuds,
                artworkRes = artwork?.rightEarbud,
                allPoints = history.right,
                estimate = rightEstimate,
                inCase = rightInCase,
                windowStart = windowStart,
                windowEnd = now,
                range = selectedRange,
                lineColor = MaterialTheme.colorScheme.secondary,
            )
        }

        item {
            RlmeCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Symbols.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.battery_history_estimate_title), style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        stringResource(R.string.battery_history_estimate_text),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.battery_history_hero_text),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            TextButton(
                onClick = { confirmClear = true },
                enabled = !history.isEmpty,
                modifier = Modifier.fillMaxWidth(),
                shapes = ButtonDefaults.shapes(),
            ) {
                Icon(Symbols.DeleteSweep, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.battery_history_clear))
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            icon = { Icon(Symbols.DeleteSweep, null) },
            title = { Text(stringResource(R.string.battery_history_clear_title)) },
            text = { Text(stringResource(R.string.battery_history_clear_text)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmClear = false
                        vm.clearBatteryHistory()
                    },
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(R.string.action_clear)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun BatteryHistoryComponentCard(
    title: String,
    icon: ImageVector,
    artworkRes: HeadsetImageSource?,
    allPoints: List<BatteryHistoryPoint>,
    estimate: BatteryRuntimeEstimate?,
    windowStart: Long,
    windowEnd: Long,
    range: BatteryHistoryRange,
    lineColor: Color,
    inCase: Boolean = false,
    /** Replaces the remaining-time text, e.g. charges left for the case. */
    summary: (@Composable () -> Unit)? = null,
) {
    val points = allPoints.filter { it.timestampMillis in windowStart..windowEnd }
    val latest = allPoints.lastOrNull()
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = lineColor.copy(alpha = 0.14f),
                    contentColor = lineColor,
                    shape = CircleShape,
                    modifier = Modifier.size(60.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (artworkRes != null) {
                            HeadsetArtworkImage(
                                source = artworkRes,
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(58.dp),
                                framing = ArtworkFraming.RING,
                            )
                        } else {
                            Icon(icon, null)
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLargeEmphasized)
                    Text(
                        latest?.let { localizedHistoryTimestamp(it) } ?: stringResource(R.string.battery_history_no_data),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                latest?.let { point ->
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${point.level}%", style = MaterialTheme.typography.headlineSmallEmphasized)
                        // A full earbud in the case is recorded as charging but is not.
                        if (point.charging && point.level < 100) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Symbols.Bolt, null, Modifier.size(16.dp), tint = lineColor)
                                Text(stringResource(R.string.diagnostics_charging), style = MaterialTheme.typography.labelMedium, color = lineColor)
                            }
                        }
                    }
                }
            }

            when {
                latest != null && summary != null -> summary()
                latest == null -> Text(
                    stringResource(R.string.battery_history_first_measurement),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                inCase -> Text(
                    stringResource(R.string.battery_history_in_case),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                latest.charging -> Text(
                    stringResource(R.string.battery_history_resume_estimate),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                estimate != null -> {
                    Text(
                        remainingEstimateText(estimate),
                        style = MaterialTheme.typography.titleMedium,
                        color = lineColor,
                    )
                    Text(
                        stringResource(
                            R.string.battery_history_discharge_rate,
                            formatDischargeRate(estimate.dischargePercentPerHour),
                            estimate.observedDrop,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (estimate.reportingStepPercent > 1) {
                        Text(
                            stringResource(R.string.battery_history_step_note, estimate.reportingStepPercent),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> Text(
                    stringResource(R.string.battery_history_collecting),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (points.isEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(Modifier.height(112.dp), contentAlignment = Alignment.Center) {
                        Text(
                            stringResource(R.string.battery_history_empty_period),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                BatteryHistoryChart(
                    points = points,
                    windowStart = windowStart,
                    windowEnd = windowEnd,
                    lineColor = lineColor,
                    modifier = Modifier.fillMaxWidth().height(112.dp),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(localizedBatteryHistoryStart(range), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.battery_history_now), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun HeadsetRuntimeCard(headset: HeadsetRuntimeEstimate) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.battery_history_headset_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
                remainingEstimateText(headset.estimate),
                style = MaterialTheme.typography.headlineSmallEmphasized,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            val left = headset.limitingComponent == BatteryComponent.LEFT
            Text(
                stringResource(
                    when {
                        headset.bothEarbudsKnown && left -> R.string.battery_history_first_empty_left
                        headset.bothEarbudsKnown -> R.string.battery_history_first_empty_right
                        left -> R.string.battery_history_based_on_left
                        else -> R.string.battery_history_based_on_right
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            headset.rateBorrowedFrom?.let { donor ->
                Text(
                    stringResource(
                        if (donor == BatteryComponent.LEFT) {
                            R.string.battery_history_rate_from_left
                        } else {
                            R.string.battery_history_rate_from_right
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

@Composable
private fun CaseChargesSummary(estimate: CaseChargeEstimate?) {
    if (estimate == null) {
        Text(
            stringResource(R.string.battery_history_case_collecting),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    Text(
        stringResource(R.string.battery_history_case_charges, formatCaseCharges(estimate.fullCharges)),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.tertiary,
    )
    Text(
        stringResource(R.string.battery_history_case_charges_detail, estimate.casePercentPerFullCharge),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Below one charge a decimal is meaningful; above it, halves match the 10% steps. */
internal fun formatCaseCharges(charges: Double): String {
    val rounded = if (charges < 1.0) (charges * 10).roundToInt() / 10.0 else (charges * 2).roundToInt() / 2.0
    return if (rounded % 1.0 == 0.0) rounded.toInt().toString() else String.format(Locale.getDefault(), "%.1f", rounded)
}

@Composable
private fun remainingEstimateText(estimate: BatteryRuntimeEstimate): String =
    LocalContext.current.localizedRemainingEstimate(estimate)

private const val ESTIMATE_REFRESH_MILLIS = 60_000L

@Composable
private fun localizedBatteryHistoryRange(range: BatteryHistoryRange): String = stringResource(
    if (range == BatteryHistoryRange.DAY) R.string.battery_history_day else R.string.battery_history_week,
)

@Composable
private fun localizedBatteryHistoryStart(range: BatteryHistoryRange): String = stringResource(
    if (range == BatteryHistoryRange.DAY) R.string.battery_history_day_ago else R.string.battery_history_week_ago,
)

@Composable
private fun localizedHistoryTimestamp(point: BatteryHistoryPoint): String {
    val locale = LocalConfiguration.current.locales[0]
    val formatter = DateTimeFormatter.ofPattern("d MMM, HH:mm", locale)
    val value = Instant.ofEpochMilli(point.timestampMillis).atZone(ZoneId.systemDefault())
    return stringResource(R.string.battery_history_last_measurement, formatter.format(value))
}

private fun formatDischargeRate(rate: Double): String =
    if (rate >= 10.0) rate.roundToInt().toString() else String.format(Locale.getDefault(), "%.1f", rate)

internal enum class FindTarget { LEFT, RIGHT, BOTH }
