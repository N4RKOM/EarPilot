package com.n4r.earpilot.companion

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.n4r.earpilot.MainActivity
import com.n4r.earpilot.R
import com.n4r.earpilot.artwork.HeadsetArtworkCatalog
import com.n4r.earpilot.protocol.AncMode

class HeadsetWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val snapshot = HeadsetCompanionStore.read(context)
        appWidgetIds.forEach { id ->
            manager.updateAppWidget(id, buildViews(context, snapshot))
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        appWidgetManager.updateAppWidget(
            appWidgetId,
            buildViews(context, HeadsetCompanionStore.read(context)),
        )
    }

    companion object {
        fun updateAll(context: Context, snapshot: HeadsetCompanionSnapshot) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, HeadsetWidgetProvider::class.java)
            manager.getAppWidgetIds(component).forEach { id ->
                manager.updateAppWidget(id, buildViews(context, snapshot))
            }
        }

        private fun buildViews(
            context: Context,
            snapshot: HeadsetCompanionSnapshot,
        ): RemoteViews =
            RemoteViews(context.packageName, R.layout.headset_widget).apply {
                val palette = CompanionPalettes.brand(context)
                val deviceName = context.localizedCompanionDeviceName(snapshot)
                setTextViewText(R.id.widget_device_name, deviceName)
                HeadsetRemoteViews.bindArtwork(
                    context = context,
                    views = this,
                    artwork = HeadsetArtworkCatalog.forDevice(context, deviceName),
                    leftImageId = R.id.widget_left_device_image,
                    caseImageId = R.id.widget_case_device_image,
                    rightImageId = R.id.widget_right_device_image,
                    deviceImageId = R.id.widget_device_artwork,
                )
                setOnClickPendingIntent(R.id.widget_root, openAppIntent(context))
                HeadsetRemoteViews.bindBattery(
                    context = context,
                    views = this,
                    ringId = R.id.widget_left_battery_ring,
                    valueId = R.id.widget_left_battery_value,
                    containerId = R.id.widget_left_battery_container,
                    label = context.getString(R.string.battery_left),
                    battery = snapshot.leftBattery,
                    ringSizeDp = 34,
                    palette = palette,
                    status = snapshot.leftPlacement?.let { context.placementText(it) },
                )
                HeadsetRemoteViews.bindPlacementIcon(this, R.id.widget_left_battery_value, snapshot.leftPlacement)
                setViewVisibility(
                    R.id.widget_case_battery_container,
                    if (snapshot.shouldShowCaseBattery) View.VISIBLE else View.GONE,
                )
                HeadsetRemoteViews.bindBattery(
                    context = context,
                    views = this,
                    ringId = R.id.widget_case_battery_ring,
                    valueId = R.id.widget_case_battery_value,
                    containerId = R.id.widget_case_battery_container,
                    label = context.getString(R.string.battery_case),
                    battery = snapshot.caseBattery,
                    ringSizeDp = 34,
                    palette = palette,
                    status = snapshot.caseLidClosed?.let { context.caseLidText(it) },
                )
                HeadsetRemoteViews.bindBattery(
                    context = context,
                    views = this,
                    ringId = R.id.widget_right_battery_ring,
                    valueId = R.id.widget_right_battery_value,
                    containerId = R.id.widget_right_battery_container,
                    label = context.getString(R.string.battery_right),
                    battery = snapshot.rightBattery,
                    ringSizeDp = 34,
                    palette = palette,
                    status = snapshot.rightPlacement?.let { context.placementText(it) },
                )
                HeadsetRemoteViews.bindPlacementIcon(this, R.id.widget_right_battery_value, snapshot.rightPlacement)
                bindMode(
                    context, this,
                    R.id.widget_anc_button,
                    R.id.widget_anc_icon,
                    AncMode.NOISE_CANCELLATION,
                    snapshot.ancMode,
                )
                bindMode(
                    context, this,
                    R.id.widget_off_button,
                    R.id.widget_off_icon,
                    AncMode.OFF,
                    snapshot.ancMode,
                )
                bindMode(
                    context, this,
                    R.id.widget_transparency_button,
                    R.id.widget_transparency_icon,
                    AncMode.TRANSPARENCY,
                    snapshot.ancMode,
                )
            }

        private fun bindMode(
            context: Context,
            views: RemoteViews,
            buttonId: Int,
            iconId: Int,
            mode: AncMode,
            selectedMode: AncMode?,
        ) {
            HeadsetRemoteViews.bindMode(
                context = context,
                views = views,
                containerId = buttonId,
                buttonId = buttonId,
                iconId = iconId,
                mode = mode,
                selectedMode = selectedMode,
                pendingIntent = HeadsetRemoteViews.ancModeIntent(context, mode),
            )
        }

        private fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            200,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
