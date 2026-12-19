package com.n4r.earpilot.companion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import timber.log.Timber

/** Restores the opted-in persistent battery notification after a reboot or app update. */
class CompanionBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action !in SUPPORTED_ACTIONS) return
        if (!HeadsetCompanionStore.isServiceEnabled(context)) return
        runCatching { HeadsetCompanionService.start(context) }
            .onFailure { Timber.tag(TAG).w(it, "Companion service restore was deferred") }
    }

    private companion object {
        const val TAG = "CompanionBootReceiver"
        val SUPPORTED_ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
    }
}
