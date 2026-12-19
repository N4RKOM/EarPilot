package com.n4r.earpilot.companion

import com.n4r.earpilot.AppLocales
import android.content.Context
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.n4r.earpilot.AppShortcuts
import com.n4r.earpilot.MainActivity
import com.n4r.earpilot.R
import com.n4r.earpilot.protocol.AncMode

/**
 * Trampoline for the noise mode launcher shortcuts: switches the mode through the
 * companion service, like the tile and the widget, without opening the app.
 */
class AncShortcutActivity : Activity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocales.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = intent.getStringExtra(AppShortcuts.EXTRA_ANC_MODE)
            ?.let { name -> AncMode.entries.firstOrNull { it.name == name } }
        val snapshot = HeadsetCompanionStore.read(this)
        if (mode == null || snapshot.deviceAddress == null || !HeadsetCompanionService.hasBluetoothPermission(this)) {
            // Nothing can be controlled yet; the app explains what is missing.
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            requestAncMode(this, snapshot, mode)
            Toast.makeText(
                this,
                getString(R.string.companion_switching_mode, localizedAncModeTitle(mode)),
                Toast.LENGTH_SHORT,
            ).show()
        }
        finish()
    }
}
