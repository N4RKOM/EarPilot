package com.n4r.earpilot.companion

import android.content.Context
import androidx.annotation.StringRes
import com.n4r.earpilot.R
import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.EarbudPlacement
import com.n4r.earpilot.repository.BatteryRuntimeEstimate
import kotlin.math.roundToInt

internal fun Context.localizedAncModeTitle(mode: AncMode): String = getString(
    when (mode) {
        AncMode.NOISE_CANCELLATION -> R.string.anc_noise_cancellation
        AncMode.OFF -> R.string.anc_off
        AncMode.TRANSPARENCY -> R.string.anc_transparency
    },
)

internal fun Context.localizedCompanionBatterySummary(
    snapshot: HeadsetCompanionSnapshot,
): String = buildList {
    add(getString(R.string.companion_battery_item, getString(R.string.battery_left), snapshot.leftBattery?.displayText ?: "—"))
    if (snapshot.shouldShowCaseBattery) {
        add(getString(R.string.companion_battery_item, getString(R.string.battery_case), snapshot.caseBattery?.displayText ?: "—"))
    }
    add(getString(R.string.companion_battery_item, getString(R.string.battery_right), snapshot.rightBattery?.displayText ?: "—"))
}.joinToString(" · ")

internal fun Context.localizedCompanionDeviceName(snapshot: HeadsetCompanionSnapshot): String = when {
    snapshot.deviceName == REMEMBERED_HEADSET_PLACEHOLDER -> getString(R.string.companion_realme_earbuds)
    snapshot.deviceName.isBlank() || snapshot.deviceName == getString(R.string.app_name) ->
        getString(R.string.widget_unknown_device)
    else -> snapshot.deviceName
}

internal fun Context.localizedCompanionStatus(snapshot: HeadsetCompanionSnapshot): String =
    snapshot.operationMessage?.let(::localizedCompanionMessage) ?: when {
        snapshot.connected && snapshot.ancMode != null -> getString(
            R.string.companion_mode_status,
            localizedAncModeTitle(snapshot.ancMode),
        )
        snapshot.connected -> getString(R.string.devices_status_connected)
        else -> localizedCompanionMessage(snapshot.connectionLabel)
    }

internal fun Context.localizedCompanionSummary(snapshot: HeadsetCompanionSnapshot): String =
    if (snapshot.connected) localizedCompanionBatterySummary(snapshot)
    else localizedCompanionMessage(snapshot.connectionLabel)

internal fun Context.localizedCompanionMessage(code: String): String {
    CompanionMessage.reconnectAttempt(code)?.let { return getString(R.string.companion_reconnecting, it) }
    CompanionMessage.switchingMode(code)?.let {
        return getString(R.string.companion_switching_mode, localizedAncModeTitle(it))
    }
    CompanionMessage.connectingAndSwitchingMode(code)?.let {
        return getString(R.string.companion_connecting_and_switching_mode, localizedAncModeTitle(it))
    }
    CompanionMessage.currentMode(code)?.let {
        return getString(R.string.companion_mode_status, localizedAncModeTitle(it))
    }
    return getString(
        when (code) {
            CompanionMessage.DISCONNECTED -> R.string.devices_status_disconnected
            CompanionMessage.BLUETOOTH_OFF -> R.string.devices_bluetooth_off
            CompanionMessage.CONNECTING -> R.string.companion_connecting
            CompanionMessage.PREPARING -> R.string.companion_preparing_connection
            CompanionMessage.CONNECTED -> R.string.devices_status_connected
            CompanionMessage.CONNECTION_ERROR -> R.string.companion_connection_error
            CompanionMessage.OPEN_APP_FOR_PERMISSION -> R.string.companion_open_app_for_permission
            CompanionMessage.PERMISSION_REQUIRED -> R.string.message_error_permission
            CompanionMessage.CHANGE_MODE_FAILED -> R.string.companion_change_mode_error
            CompanionMessage.CONNECT_FAILED -> R.string.message_error_connection
            else -> R.string.message_error_generic
        },
    )
}

internal fun Context.placementText(placement: EarbudPlacement): String = getString(
    when (placement) {
        EarbudPlacement.IN_EAR -> R.string.controls_wear_in_ear
        EarbudPlacement.IN_CASE -> R.string.controls_wear_in_case
        EarbudPlacement.OUT_OF_CASE -> R.string.controls_wear_outside_case
    },
)

internal fun Context.caseLidText(closed: Boolean): String =
    getString(if (closed) R.string.case_lid_closed else R.string.case_lid_open)

/** Rounded to 10 minutes, matching the precision the battery estimate can offer. */
internal fun Context.localizedDuration(millis: Long): String {
    val totalMinutes = ((millis / 60_000.0) / 10.0).roundToInt().coerceAtLeast(1) * 10
    val days = totalMinutes / (24 * 60)
    val hours = totalMinutes % (24 * 60) / 60
    val minutes = totalMinutes % 60
    return when {
        days > 0 && hours > 0 -> getString(R.string.battery_history_days_hours, days, hours)
        days > 0 -> getString(R.string.battery_history_days, days)
        hours > 0 && minutes > 0 -> getString(R.string.device_info_hours_minutes, hours, minutes)
        hours > 0 -> getString(R.string.device_info_hours, hours)
        else -> getString(R.string.device_info_minutes, minutes)
    }
}

/** Full sentence for the battery history screen. */
internal fun Context.localizedRemainingEstimate(estimate: BatteryRuntimeEstimate): String =
    formatRemaining(
        estimate,
        single = R.string.battery_history_remaining,
        range = R.string.battery_history_remaining_range,
        upTo = R.string.battery_history_remaining_up_to,
    )

/** Short form that fits next to the percentages in the notification. */
internal fun Context.notificationRemainingEstimate(estimate: BatteryRuntimeEstimate): String =
    formatRemaining(
        estimate,
        single = R.string.notification_estimate_single,
        range = R.string.notification_estimate_range,
        upTo = R.string.notification_estimate_up_to,
    )

private fun Context.formatRemaining(
    estimate: BatteryRuntimeEstimate,
    @StringRes single: Int,
    @StringRes range: Int,
    @StringRes upTo: Int,
): String {
    val maximum = localizedDuration(estimate.remainingMaxMillis)
    if (estimate.remainingMinMillis < MIN_RANGE_LOWER_BOUND_MILLIS) return getString(upTo, maximum)
    val minimum = localizedDuration(estimate.remainingMinMillis)
    return if (minimum == maximum) getString(single, minimum) else getString(range, minimum, maximum)
}

private const val MIN_RANGE_LOWER_BOUND_MILLIS = 5L * 60L * 1_000L

