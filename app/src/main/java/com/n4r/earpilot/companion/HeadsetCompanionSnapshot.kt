package com.n4r.earpilot.companion

import android.content.Context
import androidx.core.content.edit
import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.EarbudPlacement
import com.n4r.earpilot.protocol.AncCycle

data class CompanionBattery(
    val level: Int,
    val charging: Boolean,
) {
    val displayText: String
        get() = "${level.coerceIn(0, 100)}%${if (charging) " ⚡" else ""}"

    /** Percentage only; graphic views show charging through the ring instead of an emoji. */
    val percentText: String
        get() = "${level.coerceIn(0, 100)}%"
}

internal enum class BatteryRingTone {
    NORMAL,
    LOW,
    CRITICAL,
    CHARGING,
    ;

    /** Low and critical rings also carry a warning badge, like the charging bolt. */
    val showsWarning: Boolean get() = this == LOW || this == CRITICAL
}

/** A low earbud must stand out from a full case; charging overrides the level colour. */
internal fun batteryRingTone(level: Int, charging: Boolean): BatteryRingTone = when {
    charging -> BatteryRingTone.CHARGING
    level <= CRITICAL_BATTERY_LEVEL -> BatteryRingTone.CRITICAL
    level <= LOW_BATTERY_LEVEL -> BatteryRingTone.LOW
    else -> BatteryRingTone.NORMAL
}

internal const val LOW_BATTERY_LEVEL = 20
internal const val CRITICAL_BATTERY_LEVEL = 10

data class HeadsetCompanionSnapshot(
    val deviceName: String = NO_HEADSET_PLACEHOLDER,
    val deviceAddress: String? = null,
    val connected: Boolean = false,
    /** A [CompanionMessage] code. */
    val connectionLabel: String = CompanionMessage.DISCONNECTED,
    val leftBattery: CompanionBattery? = null,
    val rightBattery: CompanionBattery? = null,
    val caseBattery: CompanionBattery? = null,
    val ancMode: AncMode? = null,
    val ancCycle: AncCycle? = null,
    val operationMessage: String? = null,
    /** Live sensor state; not persisted, it only matters while the headset is connected. */
    val leftPlacement: EarbudPlacement? = null,
    val rightPlacement: EarbudPlacement? = null,
    val caseLidClosed: Boolean? = null,
) {
    val shouldShowNotification: Boolean
        get() = connected

    val shouldShowCaseBattery: Boolean
        get() = caseBattery?.level != 0

}

/**
 * Air 5 Pro reports zero for the case after the earbuds are removed. In that
 * state zero means "case is unavailable", not a confirmed empty battery.
 */
internal fun retainLastKnownCaseBattery(
    incoming: CompanionBattery?,
    previous: CompanionBattery?,
): CompanionBattery? = when {
    incoming == null -> previous
    incoming.level > 0 || incoming.charging -> incoming
    previous?.level?.let { it > 0 } == true -> previous
    else -> incoming
}

/**
 * Device name placeholders. They are stored with the snapshot and compared against, so the
 * values must stay as they are; the shown text comes from string resources.
 */
internal const val NO_HEADSET_PLACEHOLDER = "RLME Connect"
internal const val REMEMBERED_HEADSET_PLACEHOLDER = "Наушники realme"

object HeadsetCompanionStore {
    private const val PREFERENCES = "headset_companion"
    private const val KEY_DEVICE_NAME = "device_name"
    private const val KEY_DEVICE_ADDRESS = "device_address"
    private const val KEY_CONNECTED = "connected"
    private const val KEY_CONNECTION_LABEL = "connection_label"
    private const val KEY_LEFT_LEVEL = "left_level"
    private const val KEY_LEFT_CHARGING = "left_charging"
    private const val KEY_RIGHT_LEVEL = "right_level"
    private const val KEY_RIGHT_CHARGING = "right_charging"
    private const val KEY_CASE_LEVEL = "case_level"
    private const val KEY_CASE_CHARGING = "case_charging"
    private const val KEY_ANC_MODE = "anc_mode"
    private const val KEY_ANC_CYCLE = "anc_cycle"
    private const val KEY_OPERATION_MESSAGE = "operation_message"
    private const val KEY_NOTIFICATION_PROMPTED = "notification_prompted"
    private const val KEY_SERVICE_ENABLED = "service_enabled"
    private const val KEY_LOW_CASE_ALERT_DEVICE = "low_case_alert_device"
    private const val KEY_LOW_CASE_ALERT_ARMED = "low_case_alert_armed"

    fun read(context: Context): HeadsetCompanionSnapshot {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        fun battery(levelKey: String, chargingKey: String): CompanionBattery? {
            val level = preferences.getInt(levelKey, -1)
            return level.takeIf { it >= 0 }?.let {
                CompanionBattery(it, preferences.getBoolean(chargingKey, false))
            }
        }
        return HeadsetCompanionSnapshot(
            deviceName = preferences.getString(KEY_DEVICE_NAME, null) ?: NO_HEADSET_PLACEHOLDER,
            deviceAddress = preferences.getString(KEY_DEVICE_ADDRESS, null),
            connected = preferences.getBoolean(KEY_CONNECTED, false),
            connectionLabel = preferences.getString(KEY_CONNECTION_LABEL, null)
                ?.takeIf(CompanionMessage::isKnown) ?: CompanionMessage.DISCONNECTED,
            leftBattery = battery(KEY_LEFT_LEVEL, KEY_LEFT_CHARGING),
            rightBattery = battery(KEY_RIGHT_LEVEL, KEY_RIGHT_CHARGING),
            caseBattery = battery(KEY_CASE_LEVEL, KEY_CASE_CHARGING),
            ancMode = preferences.getString(KEY_ANC_MODE, null)?.let { name ->
                AncMode.entries.firstOrNull { it.name == name }
            },
            ancCycle = preferences.getString(KEY_ANC_CYCLE, null)?.let { name ->
                AncCycle.entries.firstOrNull { it.name == name }
            },
            // Older versions stored Russian texts; they are not shown any more.
            operationMessage = preferences.getString(KEY_OPERATION_MESSAGE, null)?.takeIf(CompanionMessage::isKnown),
        )
    }

    fun write(context: Context, snapshot: HeadsetCompanionSnapshot) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putString(KEY_DEVICE_NAME, snapshot.deviceName)
            putString(KEY_DEVICE_ADDRESS, snapshot.deviceAddress)
            putBoolean(KEY_CONNECTED, snapshot.connected)
            putString(KEY_CONNECTION_LABEL, snapshot.connectionLabel)
            putString(KEY_ANC_MODE, snapshot.ancMode?.name)
            putString(KEY_ANC_CYCLE, snapshot.ancCycle?.name)
            putString(KEY_OPERATION_MESSAGE, snapshot.operationMessage)
            putBattery(KEY_LEFT_LEVEL, KEY_LEFT_CHARGING, snapshot.leftBattery)
            putBattery(KEY_RIGHT_LEVEL, KEY_RIGHT_CHARGING, snapshot.rightBattery)
            putBattery(KEY_CASE_LEVEL, KEY_CASE_CHARGING, snapshot.caseBattery)
        }
    }

    fun markNotificationPrompted(context: Context) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_NOTIFICATION_PROMPTED, true)
        }
    }

    fun notificationPrompted(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getBoolean(KEY_NOTIFICATION_PROMPTED, false)

    fun setServiceEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_SERVICE_ENABLED, enabled)
        }
    }

    fun isServiceEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getBoolean(KEY_SERVICE_ENABLED, false)

    internal fun readLowCaseBatteryAlertState(context: Context): LowCaseBatteryAlertState {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        return LowCaseBatteryAlertState(
            deviceKey = preferences.getString(KEY_LOW_CASE_ALERT_DEVICE, null),
            armed = preferences.getBoolean(KEY_LOW_CASE_ALERT_ARMED, true),
        )
    }

    internal fun writeLowCaseBatteryAlertState(context: Context, state: LowCaseBatteryAlertState) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            putString(KEY_LOW_CASE_ALERT_DEVICE, state.deviceKey)
            putBoolean(KEY_LOW_CASE_ALERT_ARMED, state.armed)
        }
    }

    private fun android.content.SharedPreferences.Editor.putBattery(
        levelKey: String,
        chargingKey: String,
        battery: CompanionBattery?,
    ) {
        if (battery == null) {
            remove(levelKey)
            remove(chargingKey)
        } else {
            putInt(levelKey, battery.level)
            putBoolean(chargingKey, battery.charging)
        }
    }
}

/**
 * Prevents battery and ANC values cached for one headset from being shown for another.
 * A legacy cache without an address is accepted only while there is no remembered device.
 */
internal fun HeadsetCompanionSnapshot.forDevice(address: String?): HeadsetCompanionSnapshot {
    val targetAddress = address.normalizedBluetoothAddress()
    val cachedAddress = deviceAddress.normalizedBluetoothAddress()
    val sameDevice = when {
        targetAddress == null -> cachedAddress == null
        cachedAddress == null -> false
        else -> targetAddress.equals(cachedAddress, ignoreCase = true)
    }
    return if (sameDevice) {
        this
    } else {
        HeadsetCompanionSnapshot(deviceAddress = targetAddress)
    }
}

private fun String?.normalizedBluetoothAddress(): String? = this?.trim()?.takeIf(String::isNotEmpty)
