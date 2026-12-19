package com.n4r.earpilot.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.n4r.earpilot.R
import com.n4r.earpilot.protocol.DiagnosticEar
import com.n4r.earpilot.protocol.DiagnosticExceptions
import com.n4r.earpilot.protocol.EarbudDiagnosticState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal fun LazyListScope.extendedDiagnosticsDataItems(
    diagnostics: com.n4r.earpilot.protocol.ExtendedDiagnosticState,
) {
    if (!diagnostics.hasData) return
    item {
        Text(
            stringResource(R.string.diagnostics_device_state),
            style = MaterialTheme.typography.titleLargeEmphasized,
        )
    }
    item { EarbudDiagnosticCard(DiagnosticEar.LEFT, diagnostics.left) }
    item { EarbudDiagnosticCard(DiagnosticEar.RIGHT, diagnostics.right) }
    diagnostics.updatedAtMillis?.let { updatedAt ->
        item {
            Text(
                stringResource(R.string.diagnostics_last_update, formatDiagnosticTime(updatedAt)),
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EarbudDiagnosticCard(ear: DiagnosticEar, state: EarbudDiagnosticState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Symbols.Earbuds, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    stringResource(
                        R.string.diagnostics_earbud_title,
                        stringResource(
                            if (ear == DiagnosticEar.LEFT) R.string.earbud_left else R.string.earbud_right,
                        ),
                    ),
                    style = MaterialTheme.typography.titleLargeEmphasized,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            val noData = stringResource(R.string.status_no_data)
            DiagnosticSectionTitle(Symbols.BatteryFull, stringResource(R.string.diagnostics_power))
            InfoRow(stringResource(R.string.diagnostics_charge), state.battery?.percent?.let { "$it%" } ?: noData)
            InfoRow(
                stringResource(R.string.diagnostics_voltage),
                state.battery?.voltageMillivolts?.let { localizedVoltage(it) } ?: noData,
            )
            InfoRow(
                stringResource(R.string.diagnostics_state),
                state.battery?.let { localizedCharging(it) } ?: noData,
            )

            DiagnosticSectionTitle(Symbols.Thermostat, stringResource(R.string.diagnostics_temperature))
            InfoRow(
                stringResource(R.string.diagnostics_current_value),
                state.temperatureCelsius?.let { localizedTemperature(it) } ?: noData,
            )
            if (state.temperatureHistoryCelsius.isNotEmpty()) {
                val history = state.temperatureHistoryCelsius
                InfoRow(stringResource(R.string.diagnostics_history), "${history.min()}…${history.max()} °C")
                InfoRow(stringResource(R.string.diagnostics_average), "${history.average().roundToInt()} °C")
            }

            DiagnosticSectionTitle(Symbols.NetworkCheck, stringResource(R.string.diagnostics_connection_checks))
            InfoRow(stringResource(R.string.diagnostics_tws_signal), state.rssiDbm?.let { localizedRssi(it) } ?: noData)
            InfoRow(stringResource(R.string.diagnostics_user_parameters), localizedCheck(state.userParameterErrorCode))
            InfoRow(stringResource(R.string.diagnostics_factory_parameters), localizedCheck(state.factoryParameterErrorCode))

            state.deviceInfo?.let { info ->
                info.hardwareVersion?.let { InfoRow(stringResource(R.string.diagnostics_hardware_version), it.toString()) }
                info.softwareVersion?.let { InfoRow(stringResource(R.string.diagnostics_software_version), it.toString()) }
                info.colorId?.let { InfoRow(stringResource(R.string.diagnostics_case_variant), it.toString()) }
            }
            state.exceptions?.let { DiagnosticExceptionRows(it) }
        }
    }
}

@Composable
private fun DiagnosticSectionTitle(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String) {
    Row(
        modifier = Modifier.padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
        Text(title, style = MaterialTheme.typography.titleMediumEmphasized)
    }
}

@Composable
private fun DiagnosticExceptionRows(value: DiagnosticExceptions) {
    val noData = stringResource(R.string.status_no_data)
    DiagnosticSectionTitle(Symbols.HealthAndSafety, stringResource(R.string.diagnostics_event_counters))
    InfoRow(stringResource(R.string.diagnostics_crashes), value.crashes?.toString() ?: noData)
    InfoRow(stringResource(R.string.diagnostics_tws_disconnects), value.twsDisconnects?.toString() ?: noData)
    InfoRow(stringResource(R.string.diagnostics_phone_disconnects), value.phoneDisconnects?.toString() ?: noData)
    InfoRow(stringResource(R.string.diagnostics_call_stutters), value.callStutters?.toString() ?: noData)
    InfoRow(stringResource(R.string.diagnostics_music_stutters), value.musicStutters?.toString() ?: noData)
}

@Composable
private fun localizedTemperature(value: Int): String = if (value in -20..100) {
    stringResource(R.string.diagnostics_temperature_value, value)
} else {
    stringResource(R.string.diagnostics_sensor_value, value)
}

@Composable
private fun localizedVoltage(value: Int): String = if (value in 1_000..10_000) {
    stringResource(R.string.diagnostics_voltage_value, value)
} else {
    value.toString()
}

@Composable
private fun localizedCharging(state: com.n4r.earpilot.protocol.DiagnosticBattery): String = stringResource(
    when {
        state.wirelessCharging == true -> R.string.diagnostics_wireless_charging
        state.charging == true -> R.string.diagnostics_charging
        state.charging == false -> R.string.diagnostics_not_charging
        else -> R.string.status_no_data
    },
)

@Composable
private fun localizedCheck(errorCode: Int?): String = when (errorCode) {
    null -> stringResource(R.string.status_no_data)
    0 -> stringResource(R.string.diagnostics_check_ok)
    else -> stringResource(R.string.diagnostics_error_code, errorCode)
}

@Composable
private fun localizedRssi(value: Int): String {
    val quality = stringResource(
        when {
            value >= -55 -> R.string.diagnostics_signal_excellent
            value >= -67 -> R.string.diagnostics_signal_good
            value >= -75 -> R.string.diagnostics_signal_fair
            else -> R.string.diagnostics_signal_weak
        },
    )
    return stringResource(R.string.diagnostics_rssi_value, value, quality)
}

private fun formatDiagnosticTime(value: Long): String = Instant.ofEpochMilli(value)
    .atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("dd MMM, HH:mm", Locale.getDefault()))
