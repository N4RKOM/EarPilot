@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.n4r.earpilot.ui

import androidx.compose.material3.ButtonDefaults
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.diagnostics.AudioDiagnosticsController
import com.n4r.earpilot.diagnostics.TestChannel
import com.n4r.earpilot.protocol.HardwareDiagnosticResult
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.viewmodel.MainViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A typed hardware check (command 0x012A); its title and instruction come from resources by [id]. */
private data class NativeDiagnosticAction(val id: Int)

private val nativeDiagnosticActions = (1..15).map(::NativeDiagnosticAction)

@Composable
internal fun AudioDiagnosticsPage(vm: MainViewModel, connection: TransportState) {
    val context = LocalContext.current
    val controller = remember { AudioDiagnosticsController(context.applicationContext) }
    val state by controller.state.collectAsStateWithLifecycle()
    val headsetState by vm.tlState.collectAsStateWithLifecycle()
    val family by vm.protocolFamily.collectAsStateWithLifecycle()
    val busy by vm.commandBusy.collectAsStateWithLifecycle()
    var selectedNativeActionId by remember { mutableIntStateOf(1) }
    val results = remember {
        mutableStateMapOf<Int, NativeDiagnosticResultPresentation>().apply {
            vm.loadHardwareDiagnosticResults().forEach {
                put(it.featureId, nativeDiagnosticResultPresentation(it.featureId, it.value, it.passed))
            }
        }
    }
    var checkedAt by remember { mutableStateOf(vm.loadHardwareDiagnosticsAt()) }
    var runAllJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(headsetState.lastHardwareDiagnostic?.serial) {
        headsetState.lastHardwareDiagnostic?.let {
            results[it.featureId] = nativeDiagnosticResultPresentation(it.featureId, it.value, it.passed)
            vm.saveHardwareDiagnosticResults(
                results.map { (id, result) -> HardwareDiagnosticResult(id, result.reportedCode) },
            )
            checkedAt = System.currentTimeMillis()
        }
    }
    val selectedNativeAction = nativeDiagnosticActions.first { it.id == selectedNativeActionId }
    var pendingMicrophoneAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pendingMicrophoneAction
        pendingMicrophoneAction = null
        if (granted) action?.invoke()
    }
    fun withMicrophonePermission(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            pendingMicrophoneAction = action
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    DisposableEffect(controller) { onDispose { controller.close() } }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            NativeDiagnosticsCard(
                selectedAction = selectedNativeAction,
                selectedActionId = selectedNativeActionId,
                results = results,
                checkedAt = checkedAt,
                onReset = {
                    runAllJob?.cancel()
                    results.clear()
                    vm.saveHardwareDiagnosticResults(emptyList())
                    checkedAt = null
                },
                busy = busy,
                runningAll = runAllJob?.isActive == true,
                enabled = connection is TransportState.Ready && family == ProtocolFamily.TL_OPPO_V1,
                onSelectAction = { selectedNativeActionId = it },
                onRun = { vm.runHardwareDiagnostic(selectedNativeAction.id) },
                onRunAll = {
                    runAllJob = scope.launch {
                        for (action in nativeDiagnosticActions) {
                            vm.commandBusy.first { !it }
                            selectedNativeActionId = action.id
                            vm.runHardwareDiagnostic(action.id)
                            withTimeoutOrNull(2_000) { vm.commandBusy.first { it } }
                            vm.commandBusy.first { !it }
                        }
                    }
                },
                onStopAll = { runAllJob?.cancel() },
            )
        }
        item {
            SpeakerDiagnosticsCard(
                playingChannel = state.playingChannel,
                onPlay = controller::play,
                onStop = controller::stopPlayback,
            )
        }
        item {
            MicrophoneDiagnosticsCard(
                level = state.microphoneLevel,
                active = state.microphoneActive,
                onToggle = { withMicrophonePermission(controller::toggleMicrophone) },
            )
        }
        item {
            LatencyDiagnosticsCard(
                latencyMillis = state.latencyMillis,
                measuring = state.measuringLatency,
                onMeasure = { withMicrophonePermission(controller::measureLatency) },
            )
        }
        state.message?.let { message ->
            item {
                Text(
                    stringResource(message.stringRes),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (state.messageIsError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
        }
    }
}

internal data class NativeDiagnosticResultPresentation(
    /** Set for measuring checks (RSSI), which report a value instead of pass/fail. */
    val measuredValue: Int?,
    val passed: Boolean,
    /** Raw value reported by the earbuds, shown when a check fails. */
    val reportedCode: Int = 0,
)

internal fun nativeDiagnosticResultPresentation(
    featureId: Int,
    value: Int,
    passed: Boolean,
): NativeDiagnosticResultPresentation = NativeDiagnosticResultPresentation(
    measuredValue = value.takeIf { featureId in MEASURING_DIAGNOSTICS },
    passed = passed,
    reportedCode = value,
)

private val nativeDiagnosticGroups = listOf(
    R.string.audio_group_touch to listOf(2, 3, 4, 5, 6, 7),
    R.string.audio_group_wear to listOf(8, 9, 10, 11, 12, 1),
    R.string.audio_group_signal to listOf(13, 14, 15),
)

@Composable
private fun NativeDiagnosticsCard(
    selectedAction: NativeDiagnosticAction,
    selectedActionId: Int,
    results: Map<Int, NativeDiagnosticResultPresentation>,
    checkedAt: Long?,
    onReset: () -> Unit,
    busy: Boolean,
    runningAll: Boolean,
    enabled: Boolean,
    onSelectAction: (Int) -> Unit,
    onRun: () -> Unit,
    onRunAll: () -> Unit,
    onStopAll: () -> Unit,
) {
    val passedCount = nativeDiagnosticActions.count { results[it.id]?.passed == true }
    val failedCount = nativeDiagnosticActions.count { results[it.id]?.passed == false }
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.audio_native_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.audio_summary_progress, passedCount, nativeDiagnosticActions.size) +
                    if (failedCount > 0) " · " + stringResource(R.string.audio_summary_failed, failedCount) else "",
                style = MaterialTheme.typography.bodyLargeEmphasized,
                color = if (failedCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (checkedAt != null) {
                val context = LocalContext.current
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(
                            R.string.audio_summary_checked_at,
                            android.text.format.DateUtils.getRelativeDateTimeString(
                                context,
                                checkedAt,
                                android.text.format.DateUtils.MINUTE_IN_MILLIS,
                                android.text.format.DateUtils.WEEK_IN_MILLIS,
                                0,
                            ).toString(),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onReset, enabled = !busy, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.audio_reset_results))
                    }
                }
            }
            LinearProgressIndicator(
                progress = { (passedCount + failedCount) / nativeDiagnosticActions.size.toFloat() },
                modifier = Modifier.fillMaxWidth(),
            )
            nativeDiagnosticGroups.forEach { (titleRes, ids) ->
                Text(
                    stringResource(titleRes),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ids.chunked(3).forEach { rowIds ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowIds.forEach { id ->
                            NativeDiagnosticTile(
                                id = id,
                                selected = selectedActionId == id,
                                result = results[id],
                                onClick = { onSelectAction(id) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(3 - rowIds.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            Text(localizedNativeActionInstruction(selectedAction.id), style = MaterialTheme.typography.bodyMedium)
            results[selectedAction.id]?.takeIf { !busy }?.let {
                Text(
                    localizedNativeDiagnosticResult(it, localizedNativeActionTitle(selectedAction.id)),
                    color = if (it.passed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onRun,
                    enabled = !busy && enabled,
                    modifier = Modifier.weight(1f),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Icon(Symbols.FactCheck, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (busy) R.string.audio_checking else R.string.action_start))
                }
                if (runningAll) {
                    OutlinedButton(onClick = onStopAll, modifier = Modifier.weight(1f), shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(R.string.action_stop))
                    }
                } else {
                    OutlinedButton(
                        onClick = onRunAll,
                        enabled = !busy && enabled,
                        modifier = Modifier.weight(1f),
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(stringResource(R.string.audio_run_all))
                    }
                }
            }
            Text(
                stringResource(R.string.audio_native_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun NativeDiagnosticTile(
    id: Int,
    selected: Boolean,
    result: NativeDiagnosticResultPresentation?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val container = when {
        result == null -> colors.surface
        result.passed -> colors.primaryContainer
        else -> colors.errorContainer
    }
    val content = when {
        result == null -> colors.onSurfaceVariant
        result.passed -> colors.onPrimaryContainer
        else -> colors.onErrorContainer
    }
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = container,
        contentColor = content,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outlineVariant),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(Modifier.size(18.dp)) {
                when {
                    result == null -> Unit
                    result.passed -> Icon(Symbols.Check, null, Modifier.size(18.dp))
                    else -> Text("!", style = MaterialTheme.typography.labelLarge)
                }
            }
            Text(
                localizedNativeActionTitle(id),
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
            )
            result?.measuredValue?.let { Text("$it", style = MaterialTheme.typography.labelSmall) }
        }
    }
}

@Composable
private fun SpeakerDiagnosticsCard(
    playingChannel: TestChannel?,
    onPlay: (TestChannel) -> Unit,
    onStop: () -> Unit,
) {
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.audio_speakers_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.audio_speakers_description),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TestChannel.entries.forEach { channel ->
                    val playing = playingChannel == channel
                    Surface(
                        onClick = { if (playing) onStop() else onPlay(channel) },
                        enabled = playingChannel == null || playing,
                        modifier = Modifier.weight(1f),
                        shape = MaterialTheme.shapes.medium,
                        color = if (playing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        contentColor = if (playing) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        border = BorderStroke(
                            if (playing) 2.dp else 1.dp,
                            if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(localizedTestChannelTitle(channel), style = MaterialTheme.typography.labelLarge)
                            Text(
                                stringResource(if (playing) R.string.audio_speakers_playing else R.string.action_start),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MicrophoneDiagnosticsCard(
    level: Float,
    active: Boolean,
    onToggle: () -> Unit,
) {
    var heardSound by remember(active) { mutableStateOf(false) }
    LaunchedEffect(level) { if (active && level > MICROPHONE_SOUND_LEVEL) heardSound = true }
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.audio_microphone_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.audio_microphone_description),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LinearProgressIndicator(
                progress = { (level * 4f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            if (active) {
                Text(
                    stringResource(if (heardSound) R.string.audio_mic_heard else R.string.audio_mic_listening),
                    style = MaterialTheme.typography.bodyLargeEmphasized,
                    color = if (heardSound) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (active) {
                OutlinedButton(onClick = onToggle, modifier = Modifier.fillMaxWidth(), shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.audio_stop_check))
                }
            } else {
                Button(onClick = onToggle, modifier = Modifier.fillMaxWidth(), shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.audio_check_level))
                }
            }
        }
    }
}

@Composable
private fun LatencyDiagnosticsCard(
    latencyMillis: Int?,
    measuring: Boolean,
    onMeasure: () -> Unit,
) {
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.audio_latency_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.audio_latency_description),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            latencyMillis?.let {
                Text(stringResource(R.string.audio_latency_value, it), style = MaterialTheme.typography.headlineSmall)
                Text(
                    stringResource(
                        when {
                            it < LATENCY_GOOD_MS -> R.string.audio_latency_good
                            it < LATENCY_HIGH_MS -> R.string.audio_latency_typical
                            else -> R.string.audio_latency_high
                        },
                    ),
                    style = MaterialTheme.typography.bodyLargeEmphasized,
                    color = if (it < LATENCY_HIGH_MS) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
            Button(
                onClick = onMeasure,
                enabled = !measuring,
                modifier = Modifier.fillMaxWidth(),
                shapes = ButtonDefaults.shapes(),
            ) {
                if (measuring) LoadingIndicator(Modifier.size(24.dp))
                else Icon(Symbols.Timer, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (measuring) R.string.audio_measuring else R.string.audio_measure))
            }
        }
    }
}

private const val MICROPHONE_SOUND_LEVEL = 0.02f
private const val LATENCY_GOOD_MS = 150
private const val LATENCY_HIGH_MS = 300

@Composable
private fun localizedTestChannelTitle(channel: TestChannel): String = stringResource(
    when (channel) {
        TestChannel.LEFT -> R.string.earbud_left
        TestChannel.RIGHT -> R.string.earbud_right
        TestChannel.BOTH -> R.string.audio_both
    },
)

@Composable
private fun localizedNativeDiagnosticResult(
    result: NativeDiagnosticResultPresentation,
    expectedAction: String,
): String = when {
    result.measuredValue != null -> stringResource(R.string.audio_measured_value, result.measuredValue)
    result.passed -> stringResource(R.string.audio_check_passed)
    else -> stringResource(R.string.audio_check_failed_code, expectedAction, result.reportedCode)
}

@Composable
private fun localizedNativeActionTitle(id: Int): String = stringResource(
    when (id) {
        1 -> R.string.audio_action_tws
        2 -> R.string.audio_action_left_double
        3 -> R.string.audio_action_left_triple
        4 -> R.string.audio_action_left_hold
        5 -> R.string.audio_action_right_double
        6 -> R.string.audio_action_right_triple
        7 -> R.string.audio_action_right_hold
        8 -> R.string.audio_action_left_worn
        9 -> R.string.audio_action_left_removed
        10 -> R.string.audio_action_right_worn
        11 -> R.string.audio_action_right_removed
        12 -> R.string.audio_action_case
        13 -> R.string.audio_action_left_signal
        14 -> R.string.audio_action_right_signal
        else -> R.string.audio_action_power
    },
)

@Composable
private fun localizedNativeActionInstruction(id: Int): String = stringResource(
    when (id) {
        1 -> R.string.audio_instruction_tws
        2 -> R.string.audio_instruction_left_double
        3 -> R.string.audio_instruction_left_triple
        4 -> R.string.audio_instruction_left_hold
        5 -> R.string.audio_instruction_right_double
        6 -> R.string.audio_instruction_right_triple
        7 -> R.string.audio_instruction_right_hold
        8 -> R.string.audio_instruction_left_worn
        9 -> R.string.audio_instruction_left_removed
        10 -> R.string.audio_instruction_right_worn
        11 -> R.string.audio_instruction_right_removed
        12 -> R.string.audio_instruction_case
        13 -> R.string.audio_instruction_left_signal
        14 -> R.string.audio_instruction_right_signal
        else -> R.string.audio_instruction_power
    },
)

/** Signal strength checks of the left and right earbud. */
private val MEASURING_DIAGNOSTICS = 13..14
