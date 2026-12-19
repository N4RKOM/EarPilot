package com.n4r.earpilot.companion

import com.n4r.earpilot.AppLocales
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.n4r.earpilot.MainActivity
import com.n4r.earpilot.R
import com.n4r.earpilot.protocol.AncCycle
import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.ui.UiPreferences
import timber.log.Timber

class AncQuickTileService : TileService() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocales.wrap(newBase))
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (!HeadsetCompanionService.hasBluetoothPermission(this)) {
            openApp()
            return
        }
        val snapshot = HeadsetCompanionStore.read(this)
        val next = nextAncMode(
            current = snapshot.ancMode,
            cycle = snapshot.ancCycle,
            holdToSwitch = UiPreferences.state.value.quickTileHoldToSwitch,
        )
        val pending = requestAncMode(this, snapshot, next)
        updateTile(pending)
    }

    private fun updateTile(snapshot: HeadsetCompanionSnapshot = HeadsetCompanionStore.read(this)) {
        val presentation = ancTilePresentation(snapshot.connected, snapshot.ancMode)
        qsTile?.apply {
            state = when (presentation.activity) {
                AncTileActivity.ACTIVE -> Tile.STATE_ACTIVE
                AncTileActivity.INACTIVE -> Tile.STATE_INACTIVE
                AncTileActivity.UNAVAILABLE -> Tile.STATE_UNAVAILABLE
            }
            icon = Icon.createWithResource(
                this@AncQuickTileService,
                when (presentation.icon) {
                    AncTileIcon.NOISE_CANCELLATION -> R.drawable.ic_companion_anc
                    AncTileIcon.TRANSPARENCY -> R.drawable.ic_companion_transparency
                    AncTileIcon.OFF -> R.drawable.ic_companion_off
                },
            )
            label = "ANC"
            contentDescription = if (snapshot.connected) {
                getString(
                    R.string.companion_tile_connected_description,
                    snapshot.ancMode?.let(::localizedAncModeTitle) ?: getString(R.string.status_unknown),
                )
            } else {
                getString(R.string.companion_tile_disconnected_description)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = snapshot.operationMessage
                    ?.takeIf(CompanionMessage::isProgress)
                    ?.let(::localizedCompanionMessage)
                    ?: when {
                        !snapshot.connected -> getString(R.string.headset_status_disconnected)
                        snapshot.ancMode != null -> localizedAncModeTitle(snapshot.ancMode)
                        else -> getString(R.string.anc_off)
                    }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                stateDescription = contentDescription
            }
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    310,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        } else {
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        fun requestRefresh(context: Context) {
            TileService.requestListeningState(
                context,
                ComponentName(context, AncQuickTileService::class.java),
            )
        }
    }
}

internal fun pendingAncModeSnapshot(
    snapshot: HeadsetCompanionSnapshot,
    target: AncMode,
): HeadsetCompanionSnapshot = snapshot.copy(
    // Keep the last confirmed mode and its icon until the headset replies.
    operationMessage = if (snapshot.connected) {
        CompanionMessage.switching(target)
    } else {
        CompanionMessage.connectingAndSwitching(target)
    },
)

internal fun requestAncMode(
    context: Context,
    snapshot: HeadsetCompanionSnapshot,
    target: AncMode,
): HeadsetCompanionSnapshot {
    val pending = pendingAncModeSnapshot(snapshot, target)
    HeadsetCompanionStore.write(context, pending)
    HeadsetWidgetProvider.updateAll(context, pending)
    // Android may refuse a foreground-service start from the background. Without the
    // service nothing would ever clear the pending "switching" message.
    val shown = runCatching { HeadsetCompanionService.setAnc(context, target) }
        .fold(
            onSuccess = { pending },
            onFailure = { error ->
                Timber.w(error, "ANC request could not start the companion service")
                snapshot.copy(operationMessage = null).also { restored ->
                    HeadsetCompanionStore.write(context, restored)
                    HeadsetWidgetProvider.updateAll(context, restored)
                }
            },
        )
    AncQuickTileService.requestRefresh(context)
    return shown
}

internal enum class AncTileActivity { ACTIVE, INACTIVE, UNAVAILABLE }

internal enum class AncTileIcon { NOISE_CANCELLATION, TRANSPARENCY, OFF }

internal data class AncTilePresentation(
    val activity: AncTileActivity,
    val icon: AncTileIcon,
)

internal fun ancTilePresentation(connected: Boolean, mode: AncMode?): AncTilePresentation = when {
    // Keep the tile actionable: a tap can wake the companion service after a
    // short case close/open cycle and the service still verifies live A2DP.
    !connected -> AncTilePresentation(AncTileActivity.INACTIVE, AncTileIcon.OFF)
    mode == AncMode.NOISE_CANCELLATION ->
        AncTilePresentation(AncTileActivity.ACTIVE, AncTileIcon.NOISE_CANCELLATION)
    mode == AncMode.TRANSPARENCY ->
        AncTilePresentation(AncTileActivity.ACTIVE, AncTileIcon.TRANSPARENCY)
    else -> AncTilePresentation(AncTileActivity.INACTIVE, AncTileIcon.OFF)
}

internal fun nextAncMode(
    current: AncMode?,
    cycle: AncCycle?,
    holdToSwitch: Boolean,
): AncMode {
    val modes = if (holdToSwitch && quickTileHoldAvailable(cycle)) {
        listOf(AncMode.NOISE_CANCELLATION, AncMode.TRANSPARENCY)
    } else {
        ancCycleModes(cycle)
    }
    val currentIndex = modes.indexOf(current)
    return modes[(currentIndex + 1).mod(modes.size)]
}

internal fun longPressAncTarget(
    current: AncMode?,
    cycle: AncCycle?,
    holdToSwitch: Boolean,
): AncMode? = when {
    !holdToSwitch || !quickTileHoldAvailable(cycle) -> null
    current == null || current == AncMode.OFF -> null
    else -> AncMode.OFF
}

internal fun quickTileHoldAvailable(cycle: AncCycle?): Boolean = cycle == AncCycle.ALL

internal fun ancCycleModes(cycle: AncCycle?): List<AncMode> = when (cycle) {
    AncCycle.TRANSPARENCY_OFF -> listOf(AncMode.TRANSPARENCY, AncMode.OFF)
    AncCycle.NOISE_CANCELLATION_TRANSPARENCY ->
        listOf(AncMode.NOISE_CANCELLATION, AncMode.TRANSPARENCY)
    AncCycle.NOISE_CANCELLATION_OFF -> listOf(AncMode.NOISE_CANCELLATION, AncMode.OFF)
    AncCycle.ALL, null ->
        listOf(AncMode.NOISE_CANCELLATION, AncMode.TRANSPARENCY, AncMode.OFF)
}
