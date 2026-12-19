package com.n4r.earpilot.ui

import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.artwork.HeadsetArtwork
import com.n4r.earpilot.artwork.HeadsetImageSource
import com.n4r.earpilot.diagnostics.AudioDiagnosticsController
import com.n4r.earpilot.diagnostics.AudioRouteInfo
import com.n4r.earpilot.diagnostics.TestChannel
import com.n4r.earpilot.protocol.FeatureSwitch
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.viewmodel.MainViewModel

@Composable
internal fun FindEarbudsPage(vm: MainViewModel, connection: TransportState) {
    val context = LocalContext.current
    val artwork = currentHeadsetArtwork(vm)
    val rememberedAddress by vm.rememberedDeviceAddress.collectAsStateWithLifecycle()
    val controller = remember {
        AudioDiagnosticsController(context.applicationContext) { vm.rememberedDeviceAddress.value }
    }
    val audioState by controller.state.collectAsStateWithLifecycle()
    val headsetState by vm.tlState.collectAsStateWithLifecycle()
    val busy by vm.commandBusy.collectAsStateWithLifecycle()
    var confirmTarget by remember { mutableStateOf<FindTarget?>(null) }
    val audioRoute = AudioDiagnosticsController.inspectRoute(context, rememberedAddress)
    val localSearchActive = audioState.playingChannel != null
    val hardwareSearchActive = headsetState.findModeActive
    val wearingDetected = listOf(headsetState.leftWear, headsetState.rightWear).any { wear ->
        wear?.inEar == true
    }
    val separateFindAvailability = separateFindAvailability(
        ready = connection is TransportState.Ready,
        audioRouteAvailable = audioRoute != null,
        wearDetectionKnown = headsetState.featureSwitches.containsKey(
            FeatureSwitch.WEAR_DETECTION.id,
        ),
    )
    val hardwareFindAvailability = hardwareFindAvailability(
        ready = connection is TransportState.Ready,
        supported = headsetState.capabilities?.findEarbuds == true,
        wearingDetected = wearingDetected,
    )
    LaunchedEffect(hardwareSearchActive, wearingDetected) {
        if (shouldStopHardwareFind(hardwareSearchActive, wearingDetected)) {
            vm.setFindMode(false)
        }
    }
    DisposableEffect(controller, vm) {
        onDispose {
            controller.close()
            vm.stopFindSessions()
        }
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { FindEarbudsHero() }
        if (localSearchActive || hardwareSearchActive) {
            item {
                Text(
                    stringResource(
                        if (hardwareSearchActive) {
                            R.string.find_status_both_active
                        } else {
                            R.string.find_status_separate_active
                        },
                    ),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        item {
            LocalFindEarbudsCard(
                artwork = artwork,
                audioRoute = audioRoute,
                availability = separateFindAvailability,
                enabled = !busy && !localSearchActive && !hardwareSearchActive,
                onSelectTarget = { confirmTarget = it },
            )
        }
        item {
            HardwareFindEarbudsCard(
                artwork = artwork,
                availability = hardwareFindAvailability,
                enabled = !busy && !localSearchActive && !hardwareSearchActive,
                onStart = { confirmTarget = FindTarget.BOTH },
            )
        }
        if (localSearchActive) {
            item {
                StopFindEarbudsButton(
                    label = localizedFindEarbudsStopLabel(audioState.playingChannel),
                    busy = busy,
                    onStop = controller::stopPlayback,
                )
            }
        }
        if (hardwareSearchActive) {
            item {
                StopFindEarbudsButton(
                    label = stringResource(R.string.find_stop_hardware_signal),
                    busy = busy,
                    onStop = { vm.setFindMode(false) },
                )
            }
        }
        item {
            Text(
                stringResource(R.string.find_loud_signal_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        audioState.message?.let { message ->
            item {
                Text(
                    stringResource(message.stringRes),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (audioState.messageIsError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
        }
    }
    FindEarbudsConfirmationDialog(
        target = confirmTarget,
        onDismiss = { confirmTarget = null },
        onConfirm = { target ->
            confirmTarget = null
            when (target) {
                FindTarget.LEFT -> vm.startSeparateFind {
                    controller.playSearch(TestChannel.LEFT, vm::finishSeparateFind)
                }
                FindTarget.RIGHT -> vm.startSeparateFind {
                    controller.playSearch(TestChannel.RIGHT, vm::finishSeparateFind)
                }
                FindTarget.BOTH ->
                    controller.stopPlayback(vm::startHardwareFindAfterSeparateFind)
            }
        },
    )
}

internal enum class SeparateFindAvailability {
    DISCONNECTED,
    AUDIO_ROUTE_MISSING,
    WEAR_DETECTION_UNKNOWN,
    AVAILABLE,
}

internal fun separateFindAvailability(
    ready: Boolean,
    audioRouteAvailable: Boolean,
    wearDetectionKnown: Boolean,
): SeparateFindAvailability = when {
    !ready -> SeparateFindAvailability.DISCONNECTED
    !audioRouteAvailable -> SeparateFindAvailability.AUDIO_ROUTE_MISSING
    !wearDetectionKnown -> SeparateFindAvailability.WEAR_DETECTION_UNKNOWN
    else -> SeparateFindAvailability.AVAILABLE
}

internal enum class HardwareFindAvailability {
    DISCONNECTED,
    UNSUPPORTED,
    IN_EAR,
    AVAILABLE,
}

internal fun hardwareFindAvailability(
    ready: Boolean,
    supported: Boolean,
    wearingDetected: Boolean,
): HardwareFindAvailability = when {
    !ready -> HardwareFindAvailability.DISCONNECTED
    !supported -> HardwareFindAvailability.UNSUPPORTED
    wearingDetected -> HardwareFindAvailability.IN_EAR
    else -> HardwareFindAvailability.AVAILABLE
}

internal fun shouldStopHardwareFind(
    active: Boolean,
    wearingDetected: Boolean,
): Boolean = active && wearingDetected

@Composable
private fun FindEarbudsHero() {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                Symbols.LocationSearching,
                null,
                Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(stringResource(R.string.find_title), style = MaterialTheme.typography.headlineSmall)
            Text(
                stringResource(R.string.find_intro),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun LocalFindEarbudsCard(
    artwork: HeadsetArtwork?,
    audioRoute: AudioRouteInfo?,
    availability: SeparateFindAvailability,
    enabled: Boolean,
    onSelectTarget: (FindTarget) -> Unit,
) {
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.find_separate_title), style = MaterialTheme.typography.titleLarge)
            val routeText = when (availability) {
                SeparateFindAvailability.DISCONNECTED ->
                    stringResource(R.string.find_separate_disconnected)
                SeparateFindAvailability.AUDIO_ROUTE_MISSING ->
                    stringResource(R.string.find_separate_route_missing)
                SeparateFindAvailability.WEAR_DETECTION_UNKNOWN ->
                    stringResource(R.string.find_separate_wear_unknown)
                SeparateFindAvailability.AVAILABLE ->
                    stringResource(
                        R.string.find_separate_route_ready,
                        audioRoute?.type.orEmpty(),
                        audioRoute?.name.orEmpty(),
                    )
            }
            Text(routeText, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FindSingleEarbudButton(
                    label = stringResource(R.string.earbud_left),
                    artwork = artwork?.leftEarbud,
                    enabled = availability == SeparateFindAvailability.AVAILABLE && enabled,
                    onClick = { onSelectTarget(FindTarget.LEFT) },
                    modifier = Modifier.weight(1f),
                )
                FindSingleEarbudButton(
                    label = stringResource(R.string.earbud_right),
                    artwork = artwork?.rightEarbud,
                    enabled = availability == SeparateFindAvailability.AVAILABLE && enabled,
                    onClick = { onSelectTarget(FindTarget.RIGHT) },
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                stringResource(R.string.find_separate_restore_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HardwareFindEarbudsCard(
    artwork: HeadsetArtwork?,
    availability: HardwareFindAvailability,
    enabled: Boolean,
    onStart: () -> Unit,
) {
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.find_both_title), style = MaterialTheme.typography.titleLarge)
            Text(
                when (availability) {
                    HardwareFindAvailability.DISCONNECTED ->
                        stringResource(R.string.find_both_disconnected)
                    HardwareFindAvailability.UNSUPPORTED ->
                        stringResource(R.string.find_both_unsupported)
                    HardwareFindAvailability.IN_EAR ->
                        stringResource(R.string.find_both_in_ear)
                    HardwareFindAvailability.AVAILABLE ->
                        stringResource(R.string.find_both_available)
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FindBothEarbudsButton(
                artwork = artwork?.compactDevice,
                enabled = availability == HardwareFindAvailability.AVAILABLE && enabled,
                // The firmware refuses while an earbud is worn; say so where the user looks.
                label = if (availability == HardwareFindAvailability.IN_EAR) {
                    stringResource(R.string.find_both_remove_first)
                } else {
                    null
                },
                onClick = onStart,
            )
            Text(
                stringResource(R.string.find_both_firmware_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FindSingleEarbudButton(
    label: String,
    artwork: HeadsetImageSource?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shapes = ButtonDefaults.shapes(),
    ) {
        if (artwork != null) {
            HeadsetArtworkImage(
                source = artwork,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(48.dp),
            )
        } else {
            Icon(Symbols.VolumeUp, null)
        }
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

@Composable
private fun FindBothEarbudsButton(
    artwork: HeadsetImageSource?,
    enabled: Boolean,
    label: String?,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shapes = ButtonDefaults.shapes(),
    ) {
        if (artwork != null) {
            HeadsetArtworkImage(
                source = artwork,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(48.dp),
            )
        } else {
            Icon(Symbols.PlayArrow, null)
        }
        Spacer(Modifier.width(8.dp))
        Text(label ?: stringResource(R.string.find_both_action))
    }
}

@Composable
private fun localizedFindEarbudsStopLabel(channel: TestChannel?): String = stringResource(
    when (channel) {
        TestChannel.LEFT -> R.string.find_stop_left
        TestChannel.RIGHT -> R.string.find_stop_right
        TestChannel.BOTH -> R.string.find_stop_both
        null -> R.string.find_stop_signal
    },
)

@Composable
private fun StopFindEarbudsButton(
    label: String,
    busy: Boolean,
    onStop: () -> Unit,
) {
    Button(
        onClick = onStop,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
        shapes = ButtonDefaults.shapes(),
    ) {
        Icon(Symbols.Stop, null)
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

@Composable
private fun FindEarbudsConfirmationDialog(
    target: FindTarget?,
    onDismiss: () -> Unit,
    onConfirm: (FindTarget) -> Unit,
) {
    if (target == null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Symbols.VolumeUp, null) },
        title = {
            Text(
                when (target) {
                    FindTarget.LEFT -> stringResource(R.string.find_confirm_left_title)
                    FindTarget.RIGHT -> stringResource(R.string.find_confirm_right_title)
                    FindTarget.BOTH -> stringResource(R.string.find_confirm_both_title)
                },
            )
        },
        text = {
            Text(
                if (target == FindTarget.BOTH) {
                    stringResource(R.string.find_confirm_both_text)
                } else {
                    stringResource(R.string.find_confirm_single_text)
                },
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(target) }, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_start)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) } },
    )
}
