package com.n4r.earpilot

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import com.n4r.earpilot.diagnostics.AudioDiagnosticsController
import com.n4r.earpilot.scenario.KnownWifiStore
import com.n4r.earpilot.scenario.ScenarioLog
import com.n4r.earpilot.scenario.ScenarioRestoreStore
import com.n4r.earpilot.scenario.ScenarioStore
import com.n4r.earpilot.ui.UiPreferences
import timber.log.Timber

@HiltAndroidApp
class RlmeApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        UiPreferences.initialize(this)
        ScenarioStore.initialize(this)
        KnownWifiStore.initialize(this)
        ScenarioLog.initialize(this)
        ScenarioRestoreStore.initialize(this)
        AudioDiagnosticsController.restoreInterruptedSearchVolume(this)
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
    }
}
