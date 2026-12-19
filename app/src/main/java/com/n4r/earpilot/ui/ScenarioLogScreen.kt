package com.n4r.earpilot.ui

import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.protocol.FeatureSwitch
import com.n4r.earpilot.scenario.Scenario
import com.n4r.earpilot.scenario.ScenarioLog
import com.n4r.earpilot.scenario.ScenarioLogEntry
import com.n4r.earpilot.scenario.ScenarioRunKind
import com.n4r.earpilot.scenario.ScenarioRunOutcome

/** What scenarios did and why something did not work. */
@Composable
internal fun ScenarioLogView(scenarios: List<Scenario>) {
    val entries by ScenarioLog.entries.collectAsStateWithLifecycle()
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.scenario_log_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (entries.isNotEmpty()) {
                    TextButton(onClick = ScenarioLog::clear, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.wifi_picker_clear)) }
                }
            }
        }
        if (entries.isEmpty()) {
            item {
                Text(stringResource(R.string.scenario_log_empty), style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            item {
                RlmeSegmentedGroup {
                    entries.forEach { entry -> item { LogRow(entry, scenarios) } }
                }
            }
        }
    }
}

@Composable
private fun LogRow(entry: ScenarioLogEntry, scenarios: List<Scenario>) {
    val (icon, tint) = outcomeIcon(entry.outcome)
    ListItem(
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        leadingContent = { Icon(icon, null, tint = tint) },
        headlineContent = { Text(entry.namesText()) },
        overlineContent = { Text(formatLocalDateTime(entry.timeMs)) },
        supportingContent = {
            Column {
                Text(kindText(entry, scenarios))
                Text(outcomeText(entry.outcome), color = tint)
                if (entry.unsupported.isNotEmpty()) {
                    Text(
                        stringResource(
                            R.string.scenario_log_unsupported,
                            entry.unsupported.map { actionKindName(it) }.joinToString(", "),
                        ),
                    )
                }
                entry.error?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )
}

@Composable
private fun kindText(entry: ScenarioLogEntry, scenarios: List<Scenario>): String = when (entry.kind) {
    ScenarioRunKind.MANUAL -> stringResource(R.string.scenario_log_manual)
    ScenarioRunKind.RESTORED -> stringResource(R.string.scenario_log_restored)
    ScenarioRunKind.TRIGGERED -> {
        // The reason is the trigger as it is set now; a deleted scenario has none.
        val trigger = scenarios.firstOrNull { it.id in entry.scenarioIds }?.trigger
        trigger?.let { stringResource(R.string.scenario_log_triggered, triggerSummary(it)) }
            ?: stringResource(R.string.scenario_log_triggered_unknown)
    }
}

@Composable
private fun outcomeText(outcome: ScenarioRunOutcome): String = stringResource(
    when (outcome) {
        ScenarioRunOutcome.APPLIED -> R.string.scenario_log_applied
        ScenarioRunOutcome.PARTIAL -> R.string.scenario_log_partial
        ScenarioRunOutcome.FAILED -> R.string.scenario_log_failed
        ScenarioRunOutcome.NOTHING_TO_RESTORE -> R.string.scenario_log_nothing_to_restore
        ScenarioRunOutcome.WAITING_FOR_EARBUDS -> R.string.scenario_log_waiting
    },
)

@Composable
private fun outcomeIcon(outcome: ScenarioRunOutcome): Pair<ImageVector, androidx.compose.ui.graphics.Color> =
    when (outcome) {
        ScenarioRunOutcome.APPLIED -> Symbols.CheckCircle to MaterialTheme.colorScheme.primary
        ScenarioRunOutcome.PARTIAL -> Symbols.WarningAmber to MaterialTheme.colorScheme.tertiary
        ScenarioRunOutcome.FAILED -> Symbols.ErrorOutline to MaterialTheme.colorScheme.error
        ScenarioRunOutcome.WAITING_FOR_EARBUDS -> Symbols.Earbuds to MaterialTheme.colorScheme.tertiary
        ScenarioRunOutcome.NOTHING_TO_RESTORE ->
            Symbols.RemoveCircleOutline to MaterialTheme.colorScheme.onSurfaceVariant
    }

@Composable
private fun actionKindName(code: String): String {
    val feature = code.removePrefix("feature_").takeIf { code.startsWith("feature_") }
        ?.let { name -> FeatureSwitch.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }
    return stringResource(
        when {
            feature != null -> feature.titleRes
            code == "anc" -> R.string.scenario_action_anc
            code == "anc_strength" -> R.string.scenario_action_anc_strength
            code == "game_mode" -> R.string.scenario_action_game_mode
            code == "eq" -> R.string.scenario_action_eq
            code == "dnd" -> R.string.scenario_action_phone_dnd
            code == "resume" -> R.string.scenario_action_resume
            else -> R.string.scenario_action_volume
        },
    )
}

@Composable
internal fun ScenarioLogEntry.namesText(): String {
    val untitled = stringResource(R.string.scenario_untitled)
    return scenarioNames.joinToString(", ") { it.ifBlank { untitled } }
}
