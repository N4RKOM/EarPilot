package com.n4r.earpilot.companion

import java.util.Locale

internal const val LOW_CASE_BATTERY_THRESHOLD = 30

internal data class LowCaseBatteryAlertState(
    val deviceKey: String? = null,
    val armed: Boolean = true,
)

internal enum class LowCaseBatteryAlertDecision {
    NONE,
    SHOW,
    DISMISS,
}

internal data class LowCaseBatteryAlertUpdate(
    val state: LowCaseBatteryAlertState,
    val decision: LowCaseBatteryAlertDecision,
)

internal fun updateLowCaseBatteryAlert(
    current: LowCaseBatteryAlertState,
    snapshot: HeadsetCompanionSnapshot,
): LowCaseBatteryAlertUpdate {
    val deviceKey = snapshot.deviceAddress
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?.uppercase(Locale.ROOT)
        ?: snapshot.deviceName.trim().takeIf(String::isNotEmpty)
    val deviceChanged = current.deviceKey != null && current.deviceKey != deviceKey
    val scoped = if (current.deviceKey == deviceKey) {
        current
    } else {
        LowCaseBatteryAlertState(deviceKey = deviceKey)
    }
    if (!snapshot.connected) {
        return LowCaseBatteryAlertUpdate(
            state = scoped,
            decision = if (deviceChanged) LowCaseBatteryAlertDecision.DISMISS
            else LowCaseBatteryAlertDecision.NONE,
        )
    }
    val battery = snapshot.caseBattery ?: return LowCaseBatteryAlertUpdate(
        state = scoped,
        decision = if (deviceChanged) LowCaseBatteryAlertDecision.DISMISS
        else LowCaseBatteryAlertDecision.NONE,
    )
    return when {
        battery.level in 1..LOW_CASE_BATTERY_THRESHOLD && !battery.charging && scoped.armed ->
            LowCaseBatteryAlertUpdate(
                state = scoped.copy(armed = false),
                decision = LowCaseBatteryAlertDecision.SHOW,
            )
        battery.level > LOW_CASE_BATTERY_THRESHOLD || battery.charging ->
            LowCaseBatteryAlertUpdate(
                state = scoped.copy(armed = true),
                decision = if (!scoped.armed || deviceChanged) LowCaseBatteryAlertDecision.DISMISS
                else LowCaseBatteryAlertDecision.NONE,
            )
        else -> LowCaseBatteryAlertUpdate(
            state = scoped,
            decision = if (deviceChanged) LowCaseBatteryAlertDecision.DISMISS
            else LowCaseBatteryAlertDecision.NONE,
        )
    }
}
