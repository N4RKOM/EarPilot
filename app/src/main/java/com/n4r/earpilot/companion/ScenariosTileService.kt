package com.n4r.earpilot.companion

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.n4r.earpilot.AppLocales
import com.n4r.earpilot.AppShortcuts
import com.n4r.earpilot.MainActivity
import com.n4r.earpilot.R
import com.n4r.earpilot.scenario.ScenarioStore

/** Quick settings switch for all scenarios at once; the list keeps each one's own switch. */
class ScenariosTileService : TileService() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocales.wrap(newBase))
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (ScenarioStore.scenarios.value.none { it.enabled }) {
            openScenarios()
            return
        }
        ScenarioStore.setPaused(!ScenarioStore.paused.value)
        updateTile()
    }

    private fun updateTile() {
        val hasScenarios = ScenarioStore.scenarios.value.any { it.enabled }
        val on = hasScenarios && !ScenarioStore.paused.value
        qsTile?.apply {
            state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            icon = Icon.createWithResource(this@ScenariosTileService, R.drawable.ic_scenarios)
            label = getString(R.string.scenarios_tile_label)
            val status = getString(
                when {
                    !hasScenarios -> R.string.scenarios_tile_none
                    on -> R.string.scenarios_tile_on
                    else -> R.string.scenarios_tile_paused
                },
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = status
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) stateDescription = status
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openScenarios() {
        val intent = Intent(this, MainActivity::class.java)
            .setAction(AppShortcuts.ACTION_SCENARIOS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    311,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        } else {
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /** Redraws the tile after the switch changed in the app. */
        fun requestRefresh(context: Context) {
            runCatching {
                TileService.requestListeningState(context, ComponentName(context, ScenariosTileService::class.java))
            }
        }
    }
}
