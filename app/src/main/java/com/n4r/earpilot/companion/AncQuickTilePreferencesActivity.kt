package com.n4r.earpilot.companion

import android.app.Activity
import android.os.Bundle
import com.n4r.earpilot.ui.UiPreferences

/** Handles the Quick Settings long-press preference action as a direct OFF shortcut. */
class AncQuickTilePreferencesActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (HeadsetCompanionService.hasBluetoothPermission(this)) {
            val snapshot = HeadsetCompanionStore.read(this)
            longPressAncTarget(
                current = snapshot.ancMode,
                cycle = snapshot.ancCycle,
                holdToSwitch = UiPreferences.state.value.quickTileHoldToSwitch,
            )?.let { target ->
                requestAncMode(this, snapshot, target)
            }
        }
        finishAndRemoveTask()
    }
}
