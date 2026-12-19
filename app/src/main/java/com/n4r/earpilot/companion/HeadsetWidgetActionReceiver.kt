package com.n4r.earpilot.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.n4r.earpilot.protocol.AncMode

class HeadsetWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_WIDGET_ANC) return
        val mode = intent.getStringExtra(HeadsetCompanionService.EXTRA_ANC_MODE)
            ?.let { name -> AncMode.entries.firstOrNull { it.name == name } }
            ?: return
        if (HeadsetCompanionService.hasBluetoothPermission(context)) {
            requestAncMode(context, HeadsetCompanionStore.read(context), mode)
        } else {
            val unavailable = HeadsetCompanionStore.read(context).copy(
                connected = false,
                connectionLabel = CompanionMessage.OPEN_APP_FOR_PERMISSION,
                operationMessage = CompanionMessage.PERMISSION_REQUIRED,
            )
            HeadsetCompanionStore.write(context, unavailable)
            HeadsetWidgetProvider.updateAll(context, unavailable)
        }
    }

    companion object {
        const val ACTION_WIDGET_ANC = "com.n4r.earpilot.action.WIDGET_ANC"
    }
}
