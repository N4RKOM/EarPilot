@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.n4r.earpilot.ui

import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.artwork.HeadsetArtwork
import com.n4r.earpilot.artwork.HeadsetImageSource
import com.n4r.earpilot.protocol.EarFitResult
import com.n4r.earpilot.protocol.EarFitTestIssue
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.WearState
import com.n4r.earpilot.transport.TransportState
import com.n4r.earpilot.viewmodel.MainViewModel

@Composable
internal fun EarFitTestPage(vm: MainViewModel, connection: TransportState) {
    EarFitTestHost(vm, connection)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EarFitTestSheet(
    vm: MainViewModel,
    connection: TransportState,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            EarFitTestHost(vm, connection)
        }
    }
}

@Composable
private fun EarFitTestHost(vm: MainViewModel, connection: TransportState) {
    val state by vm.tlState.collectAsStateWithLifecycle()
    val artwork = currentHeadsetArtwork(vm)
    val busy by vm.commandBusy.collectAsStateWithLifecycle()
    val latestFitTestActive by rememberUpdatedState(state.earFitTestActive)
    val presentation = earFitPagePresentation(
        ready = connection is TransportState.Ready,
        supported = state.capabilities?.earFitTest == true,
        leftWear = state.leftWear,
        rightWear = state.rightWear,
        leftResult = state.leftEarFitResult,
        rightResult = state.rightEarFitResult,
    )

    DisposableEffect(Unit) {
        onDispose {
            if (latestFitTestActive) vm.stopEarFitTestSilently()
        }
    }

    EarFitTestContent(
        presentation = presentation,
        state = state,
        artwork = artwork,
        busy = busy,
        onStartRequest = { vm.setEarFitTest(true) },
        onStop = { vm.setEarFitTest(false) },
    )
}

internal enum class EarFitPageAvailability {
    DISCONNECTED,
    UNSUPPORTED,
    AVAILABLE,
}

internal data class EarFitPagePresentation(
    val availability: EarFitPageAvailability,
    val explicitlyNotWorn: Boolean,
    /** A result is already shown, so the button offers a retry. */
    val retry: Boolean,
)

internal fun earFitPagePresentation(
    ready: Boolean,
    supported: Boolean,
    leftWear: WearState?,
    rightWear: WearState?,
    leftResult: EarFitResult?,
    rightResult: EarFitResult?,
): EarFitPagePresentation {
    val availability = when {
        !ready -> EarFitPageAvailability.DISCONNECTED
        !supported -> EarFitPageAvailability.UNSUPPORTED
        else -> EarFitPageAvailability.AVAILABLE
    }
    val explicitlyNotWorn = listOfNotNull(leftWear, rightWear)
        .any { !it.inEar }
    return EarFitPagePresentation(
        availability = availability,
        explicitlyNotWorn = explicitlyNotWorn,
        retry = leftResult != null || rightResult != null,
    )
}

@Composable
private fun EarFitTestContent(
    presentation: EarFitPagePresentation,
    state: TlHeadsetState,
    artwork: HeadsetArtwork?,
    busy: Boolean,
    onStartRequest: () -> Unit,
    onStop: () -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { EarFitHero() }
        item {
            when (presentation.availability) {
                EarFitPageAvailability.DISCONNECTED -> {
                EmptyState(
                    stringResource(R.string.ear_fit_disconnected_title),
                    stringResource(R.string.ear_fit_disconnected_text),
                )
            }
                EarFitPageAvailability.UNSUPPORTED -> {
                EmptyState(
                    stringResource(R.string.ear_fit_unsupported_title),
                    stringResource(R.string.ear_fit_unsupported_text),
                )
            }
                EarFitPageAvailability.AVAILABLE -> {
                    EarFitAvailableContent(
                        presentation = presentation,
                        state = state,
                        artwork = artwork,
                        busy = busy,
                        onStartRequest = onStartRequest,
                        onStop = onStop,
                    )
                }
            }
        }
    }
}

@Composable
private fun EarFitHero() {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Symbols.Earbuds, null, Modifier.size(40.dp))
            Text(stringResource(R.string.ear_fit_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.ear_fit_intro))
        }
    }
}

@Composable
private fun EarFitAvailableContent(
    presentation: EarFitPagePresentation,
    state: TlHeadsetState,
    artwork: HeadsetArtwork?,
    busy: Boolean,
    onStartRequest: () -> Unit,
    onStop: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        EarFitResultsRow(state = state, artwork = artwork)
        if (state.earFitTestActive) {
            ActiveEarFitControls(busy = busy, onStop = onStop)
        } else {
            InactiveEarFitControls(
                presentation = presentation,
                issue = state.earFitTestIssue,
                busy = busy,
                onStartRequest = onStartRequest,
            )
        }
        Text(
            stringResource(R.string.ear_fit_firmware_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EarFitResultsRow(
    state: TlHeadsetState,
    artwork: HeadsetArtwork?,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EarFitResultCard(
            label = stringResource(R.string.earbud_left),
            result = state.leftEarFitResult,
            testing = state.earFitTestActive,
            artworkRes = artwork?.leftEarbud,
            modifier = Modifier.weight(1f),
        )
        EarFitResultCard(
            label = stringResource(R.string.earbud_right),
            result = state.rightEarFitResult,
            testing = state.earFitTestActive,
            artworkRes = artwork?.rightEarbud,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ActiveEarFitControls(
    busy: Boolean,
    onStop: () -> Unit,
) {
    val progressDescription = stringResource(R.string.ear_fit_running_accessibility)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LinearProgressIndicator(
            Modifier
                .fillMaxWidth()
                .semantics { contentDescription = progressDescription },
        )
        Text(
            stringResource(R.string.ear_fit_running_text),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = onStop,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            shapes = ButtonDefaults.shapes(),
        ) {
            Icon(Symbols.Stop, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.action_stop))
        }
    }
}

@Composable
private fun InactiveEarFitControls(
    presentation: EarFitPagePresentation,
    issue: EarFitTestIssue?,
    busy: Boolean,
    onStartRequest: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (presentation.explicitlyNotWorn) {
            Text(
                stringResource(R.string.ear_fit_wear_both),
                color = MaterialTheme.colorScheme.error,
            )
        }
        issue?.let {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(localizedEarFitIssue(it), Modifier.padding(16.dp)) }
        }
        Button(
            onClick = onStartRequest,
            enabled = !busy && !presentation.explicitlyNotWorn,
            modifier = Modifier.fillMaxWidth(),
            shapes = ButtonDefaults.shapes(),
        ) {
            Icon(Symbols.PlayArrow, null)
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(
                    if (presentation.retry) {
                        R.string.ear_fit_retry
                    } else {
                        R.string.ear_fit_start
                    },
                ),
            )
        }
    }
}

@Composable
private fun EarFitResultCard(
    label: String,
    result: EarFitResult?,
    testing: Boolean,
    artworkRes: HeadsetImageSource?,
    modifier: Modifier = Modifier,
) {
    val presentation = earFitResultPresentation(result, testing)
    val (containerColor, contentColor) = earFitResultColors(presentation.tone)
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = modifier,
    ) {
        Column(
            Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EarFitArtwork(label, artworkRes)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EarFitStatusIcon(presentation.icon)
                Text(label, style = MaterialTheme.typography.titleMediumEmphasized)
            }
            Text(
                localizedEarFitStatus(result, testing),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
        }
    }
}

internal enum class EarFitResultTone {
    SUCCESS,
    WARNING,
    ERROR,
    NEUTRAL,
}

internal enum class EarFitStatusIcon {
    PROGRESS,
    SUCCESS,
    INFO,
    NONE,
}

internal data class EarFitResultPresentation(
    val tone: EarFitResultTone,
    val icon: EarFitStatusIcon,
)

internal fun earFitResultPresentation(
    result: EarFitResult?,
    testing: Boolean,
): EarFitResultPresentation {
    if (testing) {
        return EarFitResultPresentation(
            tone = EarFitResultTone.NEUTRAL,
            icon = EarFitStatusIcon.PROGRESS,
        )
    }
    val tone = when (result) {
        EarFitResult.GOOD -> EarFitResultTone.SUCCESS
        EarFitResult.NOT_IDEAL -> EarFitResultTone.WARNING
        EarFitResult.TEST_FAILED,
        EarFitResult.NOT_WORN,
        EarFitResult.INTERRUPTED,
        EarFitResult.UNKNOWN,
        -> EarFitResultTone.ERROR
        null -> EarFitResultTone.NEUTRAL
    }
    val icon = when (result) {
        EarFitResult.GOOD -> EarFitStatusIcon.SUCCESS
        null -> EarFitStatusIcon.NONE
        else -> EarFitStatusIcon.INFO
    }
    return EarFitResultPresentation(tone = tone, icon = icon)
}

@Composable
private fun earFitResultColors(tone: EarFitResultTone): Pair<Color, Color> = when (tone) {
    EarFitResultTone.SUCCESS ->
        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    EarFitResultTone.WARNING ->
        MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    EarFitResultTone.ERROR ->
        MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    EarFitResultTone.NEUTRAL ->
        MaterialTheme.colorScheme.surfaceContainerLow to MaterialTheme.colorScheme.onSurface
}

@Composable
private fun EarFitArtwork(label: String, artwork: HeadsetImageSource?) {
    if (artwork != null) {
        HeadsetArtworkImage(
            source = artwork,
            contentDescription = stringResource(R.string.ear_fit_earbud_description, label),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().height(140.dp),
        )
    } else {
        Icon(Symbols.Earbuds, null, Modifier.size(56.dp))
    }
}

@Composable
private fun EarFitStatusIcon(icon: EarFitStatusIcon) {
    when (icon) {
        EarFitStatusIcon.PROGRESS ->
            LoadingIndicator(Modifier.size(24.dp))
        EarFitStatusIcon.SUCCESS ->
            Icon(Symbols.CheckCircle, null, Modifier.size(22.dp))
        EarFitStatusIcon.INFO ->
            Icon(Symbols.Info, null, Modifier.size(22.dp))
        EarFitStatusIcon.NONE -> Unit
    }
}

@Composable
private fun localizedEarFitStatus(result: EarFitResult?, testing: Boolean): String {
    if (testing) return stringResource(R.string.ear_fit_status_testing)
    return stringResource(
        when (result) {
            EarFitResult.NOT_IDEAL -> R.string.ear_fit_status_not_ideal
            EarFitResult.GOOD -> R.string.ear_fit_status_good
            EarFitResult.TEST_FAILED -> R.string.ear_fit_status_failed
            EarFitResult.NOT_WORN -> R.string.ear_fit_status_not_worn
            EarFitResult.INTERRUPTED -> R.string.ear_fit_status_interrupted
            EarFitResult.UNKNOWN -> R.string.ear_fit_status_unknown
            null -> R.string.ear_fit_status_empty
        },
    )
}

@Composable
private fun localizedEarFitIssue(issue: EarFitTestIssue): String = stringResource(
    when (issue) {
        EarFitTestIssue.NOT_WORN -> R.string.ear_fit_issue_not_worn
        EarFitTestIssue.TEST_FAILED -> R.string.ear_fit_issue_failed
        EarFitTestIssue.INTERRUPTED -> R.string.ear_fit_issue_interrupted
        EarFitTestIssue.TIMED_OUT -> R.string.ear_fit_issue_timed_out
    },
)

