package com.n4r.earpilot.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.n4r.earpilot.R
import com.n4r.earpilot.scenario.Scenario
import com.n4r.earpilot.scenario.ScenarioMonitor
import com.n4r.earpilot.scenario.ScenarioPermissions

/**
 * Why the Wi-Fi and area scenarios cannot run, or null when nothing is missing. Without this
 * access Android hides the network name and the scenarios stay silent.
 */
@Composable
internal fun scenarioLocationGap(scenarios: List<Scenario>): Int? {
    val context = LocalContext.current
    fun read(): Int? = when {
        !ScenarioPermissions.hasForegroundLocation(context) -> R.string.scenario_need_location
        !ScenarioPermissions.hasBackgroundLocation(context) -> R.string.scenario_need_background_location
        !ScenarioPermissions.locationServicesEnabled(context) -> R.string.scenario_need_location_services
        else -> null
    }
    var gap by remember { mutableStateOf(read()) }
    LifecycleResumeEffect(Unit) {
        val now = read()
        // The access may have been granted in the system settings; the sensors must notice.
        if (now != gap) ScenarioMonitor.refreshSensors()
        gap = now
        onPauseOrDispose { }
    }
    val needed = scenarios.any { scenario ->
        scenario.enabled && scenario.allConditions.any { it.needsWifi || it.needsLocation }
    }
    return gap.takeIf { needed }
}
