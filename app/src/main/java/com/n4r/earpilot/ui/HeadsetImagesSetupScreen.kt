package com.n4r.earpilot.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.artwork.ArtworkTransfer
import com.n4r.earpilot.artwork.HeadsetArtwork
import com.n4r.earpilot.artwork.HeadsetImageSource
import com.n4r.earpilot.viewmodel.MainViewModel

/** What the headset images screen shows; derived from the opt-in switch and the download state. */
internal sealed interface ImagesSetupPhase {
    data object Prompt : ImagesSetupPhase

    /** [total] is 0 while the server has not answered yet. */
    data class Loading(val done: Int, val total: Int) : ImagesSetupPhase

    data object Done : ImagesSetupPhase
    data object Unavailable : ImagesSetupPhase
    data object Failed : ImagesSetupPhase
}

internal fun imagesSetupPhase(
    downloadsEnabled: Boolean,
    transfer: ArtworkTransfer,
    deviceName: String,
): ImagesSetupPhase {
    if (!downloadsEnabled) return ImagesSetupPhase.Prompt
    // A result for another headset does not describe this one yet.
    if (!deviceName.equals(transfer.deviceName, ignoreCase = true)) return ImagesSetupPhase.Loading(0, 0)
    return when (transfer) {
        is ArtworkTransfer.Done -> ImagesSetupPhase.Done
        is ArtworkTransfer.Unavailable -> ImagesSetupPhase.Unavailable
        is ArtworkTransfer.Failed -> ImagesSetupPhase.Failed
        is ArtworkTransfer.Loading -> ImagesSetupPhase.Loading(transfer.done, transfer.total)
        ArtworkTransfer.Idle -> ImagesSetupPhase.Loading(0, 0)
    }
}

/**
 * Shown once, right after the headset is chosen: asks whether to download its pictures, shows the
 * download progress and then the earbuds with their case.
 */
@Composable
internal fun HeadsetImagesSetupScreen(
    vm: MainViewModel,
    deviceName: String,
    step: Int? = null,
    onBack: (() -> Unit)? = null,
    onFinish: () -> Unit,
) {
    val enabled by vm.artworkDownloadsEnabled.collectAsStateWithLifecycle()
    val transfer by vm.artworkTransfer.collectAsStateWithLifecycle()
    val artwork = rememberHeadsetArtwork(deviceName)
    HeadsetImagesSetupContent(
        deviceName = deviceName,
        phase = imagesSetupPhase(enabled, transfer, deviceName),
        artwork = artwork,
        onDownload = { vm.setArtworkDownloadsEnabled(true) },
        onRetry = { vm.retryArtwork(deviceName) },
        onFinish = {
            vm.markArtworkPromptAnswered()
            onFinish()
        },
        step = step,
        onBack = onBack,
    )
}

@Composable
internal fun HeadsetImagesSetupContent(
    deviceName: String,
    phase: ImagesSetupPhase,
    artwork: HeadsetArtwork?,
    onDownload: () -> Unit,
    onRetry: () -> Unit,
    onFinish: () -> Unit,
    step: Int? = null,
    onBack: (() -> Unit)? = null,
) {
    val title = stringResource(R.string.onboarding_artwork_title)
    when (phase) {
        ImagesSetupPhase.Prompt -> OnboardingPage(
            step = step,
            onBack = onBack,
            icon = Symbols.CloudDownload,
            title = title,
            subtitle = stringResource(R.string.onboarding_artwork_subtitle),
            buttonText = stringResource(R.string.onboarding_artwork_download),
            buttonTag = "artwork_download",
            onButton = onDownload,
            secondaryText = stringResource(R.string.onboarding_artwork_skip),
            secondaryTag = "artwork_skip",
            onSecondary = onFinish,
        ) {
            OnboardingFeature(
                icon = Symbols.Public,
                title = stringResource(R.string.onboarding_artwork_sent_title),
                detail = stringResource(R.string.onboarding_artwork_sent_detail),
            )
            OnboardingFeature(
                icon = Symbols.CloudOff,
                title = stringResource(R.string.onboarding_artwork_without_title),
                detail = stringResource(R.string.onboarding_artwork_without_detail),
            )
        }

        is ImagesSetupPhase.Loading -> OnboardingPage(
            step = step,
            onBack = onBack,
            icon = Symbols.CloudDownload,
            title = title,
            subtitle = stringResource(R.string.artwork_setup_loading_subtitle, deviceName),
            buttonText = stringResource(R.string.artwork_setup_loading),
            buttonTag = "artwork_loading",
            onButton = {},
            buttonEnabled = false,
            secondaryText = stringResource(R.string.artwork_setup_skip_loading),
            secondaryTag = "artwork_skip",
            onSecondary = onFinish,
        ) {
            DownloadProgress(phase)
        }

        ImagesSetupPhase.Done -> OnboardingPage(
            step = step,
            onBack = onBack,
            icon = Symbols.CheckCircle,
            title = title,
            subtitle = stringResource(R.string.artwork_setup_done_subtitle, deviceName),
            buttonText = stringResource(R.string.artwork_setup_continue),
            buttonTag = "artwork_continue",
            onButton = onFinish,
        ) {
            ArtworkShowcase(artwork)
        }

        ImagesSetupPhase.Unavailable -> OnboardingPage(
            step = step,
            onBack = onBack,
            icon = Symbols.CloudOff,
            title = title,
            subtitle = stringResource(R.string.artwork_setup_unavailable),
            buttonText = stringResource(R.string.artwork_setup_continue),
            buttonTag = "artwork_continue",
            onButton = onFinish,
        )

        ImagesSetupPhase.Failed -> OnboardingPage(
            step = step,
            onBack = onBack,
            icon = Symbols.ErrorOutline,
            title = title,
            subtitle = stringResource(R.string.artwork_setup_failed),
            buttonText = stringResource(R.string.artwork_setup_retry),
            buttonTag = "artwork_retry",
            onButton = onRetry,
            secondaryText = stringResource(R.string.artwork_setup_skip_failed),
            secondaryTag = "artwork_skip",
            onSecondary = onFinish,
        )
    }
}

@Composable
private fun DownloadProgress(phase: ImagesSetupPhase.Loading) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (phase.total > 0) {
            val fraction by animateFloatAsState(phase.done.toFloat() / phase.total, label = "artwork progress")
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().testTag("artwork_progress"),
            )
            Text(
                stringResource(R.string.artwork_setup_progress, phase.done, phase.total),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth().testTag("artwork_progress"))
            Text(
                stringResource(R.string.artwork_setup_connecting),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The whole device picture first, then the left earbud, the case and the right earbud. */
@Composable
private fun ArtworkShowcase(artwork: HeadsetArtwork?) {
    if (artwork == null) return
    RlmeCard(Modifier.fillMaxWidth().testTag("artwork_showcase")) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            artwork.device?.let { device ->
                HeadsetArtworkImage(
                    source = device,
                    contentDescription = null,
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ArtworkPart(artwork.leftEarbud, stringResource(R.string.battery_left), Modifier.weight(1f))
                ArtworkPart(artwork.closedCase, stringResource(R.string.battery_case), Modifier.weight(1f))
                ArtworkPart(artwork.rightEarbud, stringResource(R.string.battery_right), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ArtworkPart(source: HeadsetImageSource?, label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (source != null) {
            HeadsetArtworkImage(source, label, Modifier.fillMaxWidth().aspectRatio(1f))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
