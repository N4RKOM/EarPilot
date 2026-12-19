package com.n4r.earpilot.companion

import android.app.PendingIntent
import android.content.Context
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.StringRes
import com.n4r.earpilot.R
import com.n4r.earpilot.artwork.HeadsetArtworkCatalog
import com.n4r.earpilot.protocol.AncMode

/**
 * The expanded status notification in both styles. Shared by the companion service and the
 * preview in Settings, so the preview is the real layout rather than a drawing of it.
 */
internal object HeadsetNotificationViews {
    /**
     * [openApp] null builds a preview: nothing in it is clickable, so tapping the ANC buttons
     * in Settings does not change the headset.
     */
    fun expanded(
        context: Context,
        snapshot: HeadsetCompanionSnapshot,
        remaining: String?,
        cardStyle: Boolean,
        openApp: PendingIntent?,
    ): RemoteViews = if (cardStyle) {
        card(context, snapshot, remaining, openApp)
    } else {
        rings(context, snapshot, remaining, openApp)
    }

    /** One device photo with battery bars, as on the devices list; chosen in Settings or onboarding. */
    private fun card(
        context: Context,
        snapshot: HeadsetCompanionSnapshot,
        remaining: String?,
        openApp: PendingIntent?,
    ): RemoteViews = RemoteViews(context.packageName, R.layout.notification_headset_expanded_card).apply {
        val palettes = CompanionPalettes.themed(context)
        openApp?.let { setOnClickPendingIntent(R.id.notification_expanded_root, it) }
        HeadsetRemoteViews.bindDeviceArtwork(
            context,
            this,
            R.id.notification_card_device_image,
            HeadsetArtworkCatalog.forDevice(context, snapshot.deviceName),
        )
        setViewVisibility(
            R.id.notification_card_case_container,
            if (snapshot.shouldShowCaseBattery) View.VISIBLE else View.GONE,
        )
        listOf(
            NotificationCardSlot(R.string.battery_left, snapshot.leftBattery,
                R.id.notification_card_left_container, R.id.notification_card_left_label,
                R.id.notification_card_left_value, R.id.notification_card_left_bar,
                snapshot.leftPlacement?.let { context.placementText(it) }),
            NotificationCardSlot(R.string.battery_case, snapshot.caseBattery,
                R.id.notification_card_case_container, R.id.notification_card_case_label,
                R.id.notification_card_case_value, R.id.notification_card_case_bar,
                snapshot.caseLidClosed?.let {
                    context.getString(if (it) R.string.case_lid_closed_short else R.string.case_lid_open_short)
                }),
            NotificationCardSlot(R.string.battery_right, snapshot.rightBattery,
                R.id.notification_card_right_container, R.id.notification_card_right_label,
                R.id.notification_card_right_value, R.id.notification_card_right_bar,
                snapshot.rightPlacement?.let { context.placementText(it) }),
        ).forEach { slot ->
            val label = context.getString(slot.labelRes)
            setTextViewText(slot.labelId, listOfNotNull(label, slot.status).joinToString(" \u2022 "))
            setTextViewText(slot.valueId, slot.battery?.percentText ?: "\u2014")
            HeadsetRemoteViews.bindBatteryBar(
                context, this, slot.barId, slot.battery, palettes.current,
            )
            HeadsetRemoteViews.setThemedColor(this, slot.labelId, "setTextColor", palettes) { it.onSurfaceVariant }
            HeadsetRemoteViews.setThemedColor(this, slot.valueId, "setTextColor", palettes) { it.onSurface }
            val level = slot.battery?.let {
                context.getString(R.string.companion_battery_description, label, it.displayText)
            } ?: context.getString(R.string.battery_unknown_description, label)
            setContentDescription(slot.containerId, listOfNotNull(level, slot.status).joinToString(", "))
        }
        bindStatusAndModes(context, this, snapshot, remaining, palettes, interactive = openApp != null)
    }

    private fun rings(
        context: Context,
        snapshot: HeadsetCompanionSnapshot,
        remaining: String?,
        openApp: PendingIntent?,
    ): RemoteViews = RemoteViews(context.packageName, R.layout.notification_headset_expanded).apply {
        val palettes = CompanionPalettes.themed(context)
        openApp?.let { setOnClickPendingIntent(R.id.notification_expanded_root, it) }
        HeadsetRemoteViews.bindArtwork(
            context = context,
            views = this,
            artwork = HeadsetArtworkCatalog.forDevice(context, snapshot.deviceName),
            leftImageId = R.id.notification_left_device_image,
            caseImageId = R.id.notification_case_device_image,
            rightImageId = R.id.notification_right_device_image,
        )
        setViewVisibility(
            R.id.notification_case_battery_container,
            if (snapshot.shouldShowCaseBattery) View.VISIBLE else View.GONE,
        )
        listOf(
            NotificationBatterySlot(R.string.battery_left, snapshot.leftBattery,
                R.id.notification_left_battery_ring, R.id.notification_left_battery_value,
                R.id.notification_left_battery_label, R.id.notification_left_battery_container,
                R.id.notification_left_battery_status, snapshot.leftPlacement?.let { context.placementText(it) }),
            NotificationBatterySlot(R.string.battery_case, snapshot.caseBattery,
                R.id.notification_case_battery_ring, R.id.notification_case_battery_value,
                R.id.notification_case_battery_label, R.id.notification_case_battery_container,
                R.id.notification_case_battery_status, snapshot.caseLidClosed?.let { context.caseLidText(it) }),
            NotificationBatterySlot(R.string.battery_right, snapshot.rightBattery,
                R.id.notification_right_battery_ring, R.id.notification_right_battery_value,
                R.id.notification_right_battery_label, R.id.notification_right_battery_container,
                R.id.notification_right_battery_status, snapshot.rightPlacement?.let { context.placementText(it) }),
        ).forEach { slot ->
            val label = context.getString(slot.labelRes)
            HeadsetRemoteViews.bindBattery(
                context, this,
                slot.ringId,
                slot.valueId,
                slot.containerId,
                label,
                slot.battery,
                RING_SIZE_DP,
                palettes.current,
                labelId = slot.labelId,
                status = slot.status,
            )
            HeadsetRemoteViews.setThemedColor(
                this, slot.valueId, "setTextColor", palettes,
            ) { it.onSurface }
            HeadsetRemoteViews.setThemedColor(
                this, slot.labelId, "setTextColor", palettes,
            ) { it.onSurfaceVariant }
            setTextViewText(slot.statusId, slot.status.orEmpty())
            setViewVisibility(slot.statusId, if (slot.status == null) View.GONE else View.VISIBLE)
            HeadsetRemoteViews.setThemedColor(
                this, slot.statusId, "setTextColor", palettes,
            ) { it.onSurfaceVariant }
        }
        bindStatusAndModes(context, this, snapshot, remaining, palettes, interactive = openApp != null)
    }

    /** Remaining time and the ANC buttons; both expanded layouts share these view ids. */
    private fun bindStatusAndModes(
        context: Context,
        views: RemoteViews,
        snapshot: HeadsetCompanionSnapshot,
        remaining: String?,
        palettes: ThemedPalettes,
        interactive: Boolean,
    ): Unit = with(views) {
        // The selected button already shows the mode; this line only adds remaining time.
        setTextViewText(R.id.notification_status, remaining.orEmpty())
        HeadsetRemoteViews.setThemedColor(
            this, R.id.notification_status, "setTextColor", palettes,
        ) { it.onSurfaceVariant }
        HeadsetRemoteViews.setThemedColor(
            this, R.id.notification_status_icon, "setColorFilter", palettes,
        ) { it.onSurfaceVariant }
        setViewVisibility(R.id.notification_status_row, if (remaining == null) View.GONE else View.VISIBLE)
        setContentDescription(
            R.id.notification_status_row,
            remaining?.let { context.getString(R.string.notification_remaining_description, it) },
        )
        listOf(
            Triple(AncMode.NOISE_CANCELLATION, R.id.notification_anc_button, R.id.notification_anc_icon),
            Triple(AncMode.OFF, R.id.notification_off_button, R.id.notification_off_icon),
            Triple(AncMode.TRANSPARENCY, R.id.notification_transparency_button, R.id.notification_transparency_icon),
        ).forEach { (mode, buttonId, iconId) ->
            HeadsetRemoteViews.bindMode(
                context = context,
                views = this,
                containerId = buttonId,
                buttonId = buttonId,
                iconId = iconId,
                mode = mode,
                selectedMode = snapshot.ancMode,
                pendingIntent = if (interactive) HeadsetRemoteViews.ancModeIntent(context, mode) else null,
                palettes = palettes,
            )
        }
    }

    private data class NotificationCardSlot(
        @param:StringRes val labelRes: Int,
        val battery: CompanionBattery?,
        val containerId: Int,
        val labelId: Int,
        val valueId: Int,
        val barId: Int,
        val status: String?,
    )

    private data class NotificationBatterySlot(
        @param:StringRes val labelRes: Int,
        val battery: CompanionBattery?,
        val ringId: Int,
        val valueId: Int,
        val labelId: Int,
        val containerId: Int,
        val statusId: Int,
        val status: String?,
    )

    private const val RING_SIZE_DP = 56
}
