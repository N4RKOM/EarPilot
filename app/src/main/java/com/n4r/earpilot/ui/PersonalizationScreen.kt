@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.n4r.earpilot.ui

import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilledIconButton
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.diagnostics.AudioWaveformData
import com.n4r.earpilot.diagnostics.AudioWaveformExtractor
import com.n4r.earpilot.protocol.FeatureSwitch
import com.n4r.earpilot.protocol.HearingCalibrationEngine
import com.n4r.earpilot.protocol.HearingCalibrationStage
import com.n4r.earpilot.protocol.HearingCalibrationState
import com.n4r.earpilot.protocol.HearingEar
import com.n4r.earpilot.protocol.HearingPreviewMode
import com.n4r.earpilot.protocol.HearingProfile
import com.n4r.earpilot.protocol.HearingProfileCodec
import com.n4r.earpilot.protocol.HearingProfileLibrary
import com.n4r.earpilot.protocol.HearingThreshold
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.viewmodel.MainViewModel
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@Composable
internal fun PersonalizationPage(
    vm: MainViewModel,
    connection: TransportState,
    openAudioTest: () -> Unit,
) {
    val state by vm.tlState.collectAsStateWithLifecycle()
    val hearingCalibration by vm.hearingCalibration.collectAsStateWithLifecycle()
    val hearingProfiles by vm.hearingProfiles.collectAsStateWithLifecycle()
    val previewPlayback by vm.hearingPreviewPlayback.collectAsStateWithLifecycle()
    val busy by vm.commandBusy.collectAsStateWithLifecycle()
    val dialogs = remember { PersonalizationDialogState() }
    val hearingEnabled = state.featureSwitches[FeatureSwitch.PERSONALIZED_HEARING.id]
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    var selectedAudioUri by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedAudioName by rememberSaveable { mutableStateOf<String?>(null) }
    var waveformData by remember { mutableStateOf<AudioWaveformData?>(null) }
    var waveformLoading by remember { mutableStateOf(false) }
    var waveformFailed by remember { mutableStateOf(false) }
    var waveformSeekPositionMs by rememberSaveable { mutableStateOf(0) }
    val waveformExtractor = remember(context) { AudioWaveformExtractor(context.applicationContext) }
    val audioDocumentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            if (hearingCalibration.previewMode != null) vm.stopHearingPreviewSilently()
            selectedAudioUri = uri.toString()
            selectedAudioName = audioDocumentDisplayName(context, uri)
        }
    }
    LaunchedEffect(selectedAudioUri) {
        waveformData = null
        waveformFailed = false
        waveformSeekPositionMs = 0
        val uri = selectedAudioUri?.let(Uri::parse) ?: run {
            waveformLoading = false
            return@LaunchedEffect
        }
        waveformLoading = true
        val result = waveformExtractor.extract(uri)
        waveformData = result.getOrNull()
        waveformFailed = result.isFailure
        waveformLoading = false
    }
    LaunchedEffect(previewPlayback.positionMs, previewPlayback.durationMs) {
        if (previewPlayback.durationMs > 0) {
            waveformSeekPositionMs = previewPlayback.positionMs
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) vm.stopHearingPreviewSilently()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.stopHearingPreviewSilently()
        }
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            PersonalHearingCard(
                state = state,
                calibration = hearingCalibration,
                hearingEnabled = hearingEnabled,
                busy = busy,
                connected = connection is TransportState.Ready,
                onToggle = { dialogs.pendingHearingToggle = it },
                onStart = { dialogs.pendingHearingStart = true },
                onCancel = vm::cancelNativeHearingCalibration,
                onContinue = vm::continueNativeHearingCalibration,
                onPreviewLevel = vm::previewNativeHearingLevel,
                onConfirmLevel = vm::confirmNativeHearingLevel,
                openAudioTest = openAudioTest,
            )
        }
        if (showHearingResult(hearingCalibration.active, hearingCalibration.thresholds.size)) {
            item {
                HearingResultCard(
                    thresholds = hearingCalibration.thresholds,
                    profileName = hearingCalibration.profileName,
                    previewMode = hearingCalibration.previewMode,
                    selectedAudioName = selectedAudioName,
                    waveform = waveformData,
                    waveformLoading = waveformLoading,
                    waveformFailed = waveformFailed,
                    waveformPositionMs = waveformSeekPositionMs,
                    enabled = !busy && connection is TransportState.Ready,
                    onChooseAudio = { audioDocumentPicker.launch(arrayOf("audio/*")) },
                    onUseDemoSignal = {
                        if (hearingCalibration.previewMode != null) vm.stopHearingPreviewSilently()
                        selectedAudioUri = null
                        selectedAudioName = null
                        waveformSeekPositionMs = 0
                    },
                    onPreview = { mode ->
                        vm.startHearingPreview(
                            mode = mode,
                            audioUri = selectedAudioUri?.let(Uri::parse),
                            startPositionMs = waveformSeekPositionMs,
                        )
                    },
                    onSeek = { positionMs ->
                        waveformSeekPositionMs = positionMs
                        if (hearingCalibration.previewMode != null) {
                            vm.seekHearingPreview(positionMs)
                        }
                    },
                    onStop = vm::stopHearingPreview,
                )
            }
        }
        if (hearingProfiles.profiles.isNotEmpty()) {
            item {
                HearingProfileLibraryCard(
                    library = hearingProfiles,
                    busy = busy,
                    connected = connection is TransportState.Ready,
                    onApply = vm::applyHearingProfile,
                    onRename = { dialogs.renameProfile = it },
                    onDelete = { dialogs.deleteProfile = it },
                )
            }
        }
    }
    PersonalizationDialogs(vm, dialogs)
}

@Stable
private class PersonalizationDialogState {
    var pendingHearingToggle by mutableStateOf<Boolean?>(null)
    var pendingHearingStart by mutableStateOf(false)
    var renameProfile by mutableStateOf<HearingProfile?>(null)
    var deleteProfile by mutableStateOf<HearingProfile?>(null)
}

internal fun nativeHearingStartEnabled(
    busy: Boolean,
    connected: Boolean,
    supported: Boolean,
): Boolean = !busy && connected && supported

internal fun showHearingResult(active: Boolean, thresholdCount: Int): Boolean =
    !active && thresholdCount == 12

@Composable
private fun PersonalHearingCard(
    state: TlHeadsetState,
    calibration: HearingCalibrationState,
    hearingEnabled: Boolean?,
    busy: Boolean,
    connected: Boolean,
    onToggle: (Boolean) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onContinue: () -> Unit,
    onPreviewLevel: (Int) -> Unit,
    onConfirmLevel: (Int) -> Unit,
    openAudioTest: () -> Unit,
) {
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PersonalHearingHeader(hearingEnabled, busy, connected, onToggle)
            if (state.capabilities?.nativeHearingProfile != true) {
                Text(stringResource(R.string.hearing_native_unsupported), style = MaterialTheme.typography.bodyMedium)
            }
            HearingCalibrationStageContent(
                calibration = calibration,
                busy = busy,
                connected = connected,
                supported = state.capabilities?.nativeHearingProfile == true,
                onStart = onStart,
                onCancel = onCancel,
                onContinue = onContinue,
                onPreviewLevel = onPreviewLevel,
                onConfirmLevel = onConfirmLevel,
            )
            FilledTonalButton(onClick = openAudioTest, modifier = Modifier.fillMaxWidth(), shapes = ButtonDefaults.shapes()) {
                Icon(Symbols.VolumeUp, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.hearing_test_channels))
            }
        }
    }
}

@Composable
private fun PersonalHearingHeader(
    hearingEnabled: Boolean?,
    busy: Boolean,
    connected: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    if (hearingEnabled != null) {
        RlmeToggleRow(
            title = stringResource(R.string.hearing_title),
            description = stringResource(R.string.hearing_description),
            checked = hearingEnabled,
            enabled = !busy && connected,
            onCheckedChange = onToggle,
        )
    } else {
        Column {
            Text(stringResource(R.string.hearing_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.controls_state_not_read), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HearingCalibrationStageContent(
    calibration: HearingCalibrationState,
    busy: Boolean,
    connected: Boolean,
    supported: Boolean,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onContinue: () -> Unit,
    onPreviewLevel: (Int) -> Unit,
    onConfirmLevel: (Int) -> Unit,
) {
    when (calibration.stage) {
        HearingCalibrationStage.EAR_CANAL_SCAN ->
            EarCanalScanContent(busy, onCancel)
        HearingCalibrationStage.EAR_CANAL_SCAN_COMPLETE ->
            EarCanalScanCompleteContent(busy, onContinue)
        HearingCalibrationStage.HEARING_TEST ->
            HearingTestContent(calibration, busy, onCancel, onPreviewLevel, onConfirmLevel)
        HearingCalibrationStage.IDLE,
        HearingCalibrationStage.COMPLETE,
        -> {
            if (calibration.earScanTimedOut) {
                Text(
                    stringResource(R.string.hearing_scan_timed_out),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            StartHearingCalibrationButton(
                enabled = nativeHearingStartEnabled(busy, connected, supported),
                onStart = onStart,
            )
        }
    }
}

@Composable
private fun EarCanalScanContent(
    busy: Boolean,
    onCancel: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LoadingIndicator()
            Text(stringResource(R.string.hearing_scan_step), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.hearing_scan_text),
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
    TextButton(
        onClick = onCancel,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
        shapes = ButtonDefaults.shapes(),
    ) { Text(stringResource(R.string.action_stop)) }
}

@Composable
private fun EarCanalScanCompleteContent(
    busy: Boolean,
    onContinue: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Symbols.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.hearing_scan_complete), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.hearing_scan_complete_text),
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = onContinue,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.action_continue)) }
        }
    }
}

@Composable
private fun HearingTestContent(
    calibration: HearingCalibrationState,
    busy: Boolean,
    onCancel: () -> Unit,
    onPreviewLevel: (Int) -> Unit,
    onConfirmLevel: (Int) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val levels = HearingCalibrationEngine.DETECT_VALUES
    val taskEar = calibration.currentEar
    val taskFrequency = calibration.currentFrequencyId
    var sliderIndex by remember(taskEar, taskFrequency) {
        mutableFloatStateOf(
            levels.indexOf(calibration.currentDbValue)
                .takeIf { it >= 0 }
                ?.toFloat()
                ?: HearingCalibrationEngine.START_INDEX.toFloat(),
        )
    }
    val selectedIndex = sliderIndex.roundToInt().coerceIn(levels.indices)
    val volumeDescription = stringResource(R.string.hearing_signal_volume)
    LaunchedEffect(taskEar, taskFrequency, selectedIndex) {
        delay(350)
        val selectedLevel = levels[selectedIndex]
        if (selectedLevel != calibration.currentDbValue) {
            onPreviewLevel(selectedLevel)
        }
    }
    Text(stringResource(R.string.hearing_test_step), style = MaterialTheme.typography.titleMedium)
    LinearProgressIndicator(
        progress = { calibration.progress },
        modifier = Modifier.fillMaxWidth(),
    )
    Text(
        stringResource(
            R.string.hearing_test_task,
            when (taskEar) {
                HearingEar.LEFT -> stringResource(R.string.earbud_left)
                HearingEar.RIGHT -> stringResource(R.string.earbud_right)
                null -> stringResource(R.string.hearing_earbud_fallback)
            },
            hearingFrequencyTitle(taskFrequency),
        ),
        style = MaterialTheme.typography.titleMedium,
    )
    Text(stringResource(R.string.hearing_slider_instruction))
    Slider(
        value = sliderIndex,
        onValueChange = { newValue ->
            if (newValue.roundToInt() != sliderIndex.roundToInt()) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            sliderIndex = newValue
        },
        valueRange = 0f..levels.lastIndex.toFloat(),
        steps = levels.size - 2,
        enabled = !busy,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = volumeDescription },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(R.string.hearing_quieter), style = MaterialTheme.typography.labelMedium)
        Text(stringResource(R.string.hearing_louder), style = MaterialTheme.typography.labelMedium)
    }
    Button(
        onClick = { onConfirmLevel(levels[selectedIndex]) },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
        shapes = ButtonDefaults.shapes(),
    ) {
        Text(
            stringResource(
                if (calibration.completedSteps == 11) {
                    R.string.hearing_create_profile
                } else {
                    R.string.hearing_next_frequency
                },
            ),
        )
    }
    TextButton(
        onClick = onCancel,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
        shapes = ButtonDefaults.shapes(),
    ) { Text(stringResource(R.string.hearing_stop_test)) }
}

@Composable
private fun StartHearingCalibrationButton(
    enabled: Boolean,
    onStart: () -> Unit,
) {
    Button(
        onClick = onStart,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shapes = ButtonDefaults.shapes(),
    ) {
        Icon(Symbols.Hearing, null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.hearing_start_setup))
    }
}

@Composable
private fun PersonalizationDialogs(
    vm: MainViewModel,
    dialogs: PersonalizationDialogState,
) {
    dialogs.pendingHearingToggle?.let { enabled ->
        HearingToggleDialog(
            enabled = enabled,
            onDismiss = { dialogs.pendingHearingToggle = null },
            onConfirm = {
                dialogs.pendingHearingToggle = null
                vm.setFeatureSwitch(FeatureSwitch.PERSONALIZED_HEARING, enabled)
            },
        )
    }
    if (dialogs.pendingHearingStart) {
        HearingStartDialog(
            onDismiss = { dialogs.pendingHearingStart = false },
            onConfirm = {
                dialogs.pendingHearingStart = false
                vm.startNativeHearingCalibration()
            },
        )
    }
    dialogs.renameProfile?.let { profile ->
        RenameHearingProfileDialog(
            profile = profile,
            onDismiss = { dialogs.renameProfile = null },
            onRename = { name ->
                vm.renameHearingProfile(profile.uid, name)
                dialogs.renameProfile = null
            },
        )
    }
    dialogs.deleteProfile?.let { profile ->
        DeleteHearingProfileDialog(
            profile = profile,
            onDismiss = { dialogs.deleteProfile = null },
            onDelete = {
                vm.deleteHearingProfile(profile.uid)
                dialogs.deleteProfile = null
            },
        )
    }
}

@Composable
private fun HearingToggleDialog(
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (enabled) R.string.hearing_enable_title else R.string.hearing_disable_title,
                ),
            )
        },
        text = { Text(stringResource(R.string.hearing_toggle_text)) },
        confirmButton = { Button(onClick = onConfirm, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_apply)) } },
        dismissButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun HearingStartDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Symbols.Hearing, null) },
        title = { Text(stringResource(R.string.hearing_start_dialog_title)) },
        text = {
            Text(
                stringResource(R.string.hearing_start_dialog_text),
            )
        },
        confirmButton = { Button(onClick = onConfirm, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_start)) } },
        dismissButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun RenameHearingProfileDialog(
    profile: HearingProfile,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by remember(profile.uid) { mutableStateOf(profile.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Symbols.Edit, null) },
        title = { Text(stringResource(R.string.hearing_profile_name_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 48) name = it },
                singleLine = true,
                label = { Text(stringResource(R.string.hearing_profile_name_label)) },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = { onRename(name) },
                enabled = name.isNotBlank(),
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun DeleteHearingProfileDialog(
    profile: HearingProfile,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Symbols.DeleteOutline, null) },
        title = { Text(stringResource(R.string.hearing_delete_profile_title, profile.name)) },
        text = { Text(stringResource(R.string.hearing_delete_profile_text)) },
        confirmButton = { Button(onClick = onDelete, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun HearingProfileLibraryCard(
    library: HearingProfileLibrary,
    busy: Boolean,
    connected: Boolean,
    onApply: (Int) -> Unit,
    onRename: (HearingProfile) -> Unit,
    onDelete: (HearingProfile) -> Unit,
) {
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.hearing_saved_results), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.hearing_saved_results_text),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            library.profiles.forEach { profile ->
                Surface(
                    color = if (library.selectedUid == profile.uid) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    shape = MaterialTheme.shapes.large,
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(profile.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    localizedLocalDateTime(profile.createdAtMillis),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (library.selectedUid == profile.uid) {
                                Icon(
                                    Symbols.CheckCircle,
                                    stringResource(R.string.status_selected),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilledTonalButton(
                                onClick = { onApply(profile.uid) },
                                enabled = connected && !busy,
                                modifier = Modifier.weight(1f),
                                shapes = ButtonDefaults.shapes(),
                            ) {
                                Text(
                                    stringResource(
                                        if (library.selectedUid == profile.uid) {
                                            R.string.hearing_apply_again
                                        } else {
                                            R.string.action_apply
                                        },
                                    ),
                                )
                            }
                            IconButton(onClick = { onRename(profile) }, enabled = !busy, shapes = IconButtonDefaults.shapes()) {
                                Icon(Symbols.Edit, stringResource(R.string.hearing_rename_profile))
                            }
                            IconButton(onClick = { onDelete(profile) }, enabled = !busy, shapes = IconButtonDefaults.shapes()) {
                                Icon(Symbols.DeleteOutline, stringResource(R.string.hearing_delete_profile))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HearingResultCard(
    thresholds: List<HearingThreshold>,
    profileName: String?,
    previewMode: HearingPreviewMode?,
    selectedAudioName: String?,
    waveform: AudioWaveformData?,
    waveformLoading: Boolean,
    waveformFailed: Boolean,
    waveformPositionMs: Int,
    enabled: Boolean,
    onChooseAudio: () -> Unit,
    onUseDemoSignal: () -> Unit,
    onPreview: (HearingPreviewMode) -> Unit,
    onSeek: (Int) -> Unit,
    onStop: () -> Unit,
) {
    var variant by rememberSaveable { mutableStateOf(HearingPreviewMode.PERSONALIZED) }
    LaunchedEffect(previewMode) { previewMode?.let { variant = it } }
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.hearing_result_title), style = MaterialTheme.typography.headlineSmall)
                Text(
                    profileName ?: stringResource(R.string.hearing_default_profile),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HearingResult(thresholds)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.hearing_compare), style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (selectedAudioName != null) Symbols.AudioFile else Symbols.GraphicEq,
                        null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            selectedAudioName ?: stringResource(R.string.hearing_demo_signal),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            stringResource(R.string.hearing_audio_source),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (selectedAudioName != null) {
                        IconButton(onClick = onUseDemoSignal, shapes = IconButtonDefaults.shapes()) {
                            Icon(Symbols.Close, stringResource(R.string.hearing_use_demo_signal))
                        }
                    }
                    TextButton(onClick = onChooseAudio, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.hearing_change_source)) }
                }
                if (selectedAudioName != null) {
                    when {
                        waveformLoading -> {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(
                                stringResource(R.string.hearing_waveform_loading),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        waveformFailed -> Text(
                            stringResource(R.string.hearing_waveform_error),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        waveform != null -> AudioWaveform(
                            amplitudes = waveform.amplitudes,
                            positionMs = waveformPositionMs.toLong(),
                            durationMs = waveform.durationMs,
                            onSeek = { positionMs -> onSeek(positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        Modifier.weight(1f).selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                    ) {
                        val modes = HearingPreviewMode.entries
                        modes.forEachIndexed { index, mode ->
                            ToggleButton(
                                checked = variant == mode,
                                // While playing, switching restarts in the other variant at once.
                                onCheckedChange = {
                                    variant = mode
                                    if (previewMode != null && previewMode != mode) onPreview(mode)
                                },
                                enabled = enabled,
                                shapes = when (index) { 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes(); modes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes(); else -> ButtonGroupDefaults.connectedMiddleButtonShapes() },
                                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                            ) {
                                Text(localizedHearingPreviewMode(mode), maxLines = 1)
                            }
                        }
                    }
                    FilledIconButton(
                        onClick = { if (previewMode != null) onStop() else onPreview(variant) },
                        enabled = enabled,
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        if (previewMode != null) {
                            Icon(Symbols.Stop, stringResource(R.string.action_stop))
                        } else {
                            Icon(Symbols.PlayArrow, stringResource(R.string.hearing_play))
                        }
                    }
                }
                // Only true while something plays.
                if (previewMode != null) {
                    Text(
                        stringResource(
                            if (selectedAudioName == null) R.string.hearing_preview_note else R.string.hearing_preview_custom_note,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun HearingResult(thresholds: List<HearingThreshold>) {
    val left = (1..6).mapNotNull { id -> thresholds.firstOrNull { it.ear == HearingEar.LEFT && it.frequencyId == id } }
    val right = (1..6).mapNotNull { id -> thresholds.firstOrNull { it.ear == HearingEar.RIGHT && it.frequencyId == id } }
    if (left.size != 6 || right.size != 6) {
        Text(stringResource(R.string.hearing_chart_unavailable), color = MaterialTheme.colorScheme.error)
        return
    }
    val frequencies = (1..6).map { hearingFrequencyTitle(it) }
    val leftStrength = left.map(HearingProfileCodec::visualCorrectionStrength)
    val rightStrength = right.map(HearingProfileCodec::visualCorrectionStrength)
    val percentLabel = stringResource(R.string.hearing_percent_accessibility)
    val description = stringResource(R.string.hearing_chart_description_left) +
        frequencies.indices.joinToString { "${frequencies[it]} ${(leftStrength[it] * 100).roundToInt()} $percentLabel" } +
        stringResource(R.string.hearing_chart_description_right) +
        frequencies.indices.joinToString { "${frequencies[it]} ${(rightStrength[it] * 100).roundToInt()} $percentLabel" }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            HearingChartLegend(MaterialTheme.colorScheme.primary, stringResource(R.string.earbud_left))
            HearingChartLegend(MaterialTheme.colorScheme.tertiary, stringResource(R.string.earbud_right))
        }
        HearingCorrectionChart(
            frequencies = frequencies,
            left = leftStrength,
            right = rightStrength,
            leftColor = MaterialTheme.colorScheme.primary,
            rightColor = MaterialTheme.colorScheme.tertiary,
            description = description,
        )
    }
}

@Composable
private fun AudioWaveform(
    amplitudes: List<Float>,
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val inactive = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    val container = MaterialTheme.colorScheme.surfaceContainerHigh
    val progress = if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val currentTime = formatPlaybackTime(positionMs)
    val totalTime = formatPlaybackTime(durationMs)
    val waveformDescription = stringResource(
        R.string.hearing_waveform_description,
        currentTime,
        totalTime,
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .pointerInput(durationMs) {
                    detectTapGestures { offset ->
                        if (durationMs > 0L && size.width > 0) {
                            val fraction = (offset.x / size.width).coerceIn(0f, 1f)
                            onSeek((durationMs * fraction.toDouble()).roundToLong())
                        }
                    }
                }
                .semantics {
                    contentDescription = waveformDescription
                    progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                    setProgress { target ->
                        onSeek((durationMs * target.coerceIn(0f, 1f).toDouble()).roundToLong())
                        true
                    }
                },
        ) {
            drawRoundRect(
                color = container,
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()),
            )
            if (amplitudes.isNotEmpty()) {
                val horizontalPadding = 10.dp.toPx()
                val verticalPadding = 10.dp.toPx()
                val availableWidth = (size.width - horizontalPadding * 2f).coerceAtLeast(1f)
                val gap = 1.5.dp.toPx()
                val barWidth = ((availableWidth - gap * (amplitudes.size - 1)) / amplitudes.size)
                    .coerceAtLeast(1.dp.toPx())
                val centerY = size.height / 2f
                val maxBarHeight = (size.height - verticalPadding * 2f).coerceAtLeast(1f)
                amplitudes.forEachIndexed { index, amplitude ->
                    val x = horizontalPadding + index * (barWidth + gap)
                    val fraction = (index + 0.5f) / amplitudes.size
                    val barHeight = (maxBarHeight * amplitude.coerceIn(0.08f, 1f)).coerceAtLeast(4.dp.toPx())
                    drawRoundRect(
                        color = if (fraction <= progress) primary else inactive,
                        topLeft = Offset(x, centerY - barHeight / 2f),
                        size = androidx.compose.ui.geometry.Size(barWidth, barHeight),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f),
                    )
                }
                val playheadX = horizontalPadding + availableWidth * progress
                drawLine(
                    color = primary,
                    start = Offset(playheadX, verticalPadding / 2f),
                    end = Offset(playheadX, size.height - verticalPadding / 2f),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(currentTime, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            Text(totalTime, style = MaterialTheme.typography.labelMedium)
        }
        Text(
            stringResource(R.string.hearing_waveform_seek_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal fun formatPlaybackTime(milliseconds: Long): String {
    val totalSeconds = (milliseconds.coerceAtLeast(0L) / 1_000L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}

private fun audioDocumentDisplayName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null,
    )?.use { cursor ->
        val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (nameColumn >= 0 && cursor.moveToFirst()) cursor.getString(nameColumn) else null
    }
}.getOrNull().orEmpty().ifBlank { uri.lastPathSegment.orEmpty().ifBlank { "audio" } }

@Composable
private fun localizedHearingPreviewMode(mode: HearingPreviewMode): String = stringResource(
    when (mode) {
        HearingPreviewMode.ORIGINAL -> R.string.hearing_preview_original
        HearingPreviewMode.PERSONALIZED -> R.string.hearing_preview_personalized
    },
)

@Composable
private fun HearingChartLegend(color: Color, label: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(10.dp)) { drawCircle(color) }
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun hearingFrequencyTitle(id: Int?): String = stringResource(
    when (id) {
        1 -> R.string.hearing_frequency_80
        2 -> R.string.hearing_frequency_250
        3 -> R.string.hearing_frequency_1200
        4 -> R.string.hearing_frequency_2400
        5 -> R.string.hearing_frequency_4800
        6 -> R.string.hearing_frequency_10000
        else -> R.string.hearing_frequency_unknown
    },
)
