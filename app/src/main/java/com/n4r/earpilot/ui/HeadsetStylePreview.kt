package com.n4r.earpilot.ui

import androidx.compose.material3.ButtonDefaults
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import com.n4r.earpilot.R
import com.n4r.earpilot.companion.CompanionBattery
import com.n4r.earpilot.companion.HeadsetCompanionSnapshot
import com.n4r.earpilot.companion.HeadsetNotificationViews
import com.n4r.earpilot.companion.notificationRemainingEstimate
import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.EarbudPlacement
import com.n4r.earpilot.repository.BatteryRuntimeEstimate

/** "Rings | Card" switch shared by onboarding and Settings. */
@Composable
internal fun HeadsetStyleSegments(
    cardStyle: Boolean,
    onChange: (Boolean) -> Unit,
    testTagPrefix: String,
) {
    val options = listOf(
        false to stringResource(R.string.onboarding_headset_style_rings),
        true to stringResource(R.string.onboarding_headset_style_card),
    )
    // M3 Expressive connected button group in place of a segmented button.
    Row(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        options.forEachIndexed { index, (value, label) ->
            ToggleButton(
                checked = cardStyle == value,
                onCheckedChange = { onChange(value) },
                shapes = when (index) { 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes(); options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes(); else -> ButtonGroupDefaults.connectedMiddleButtonShapes() },
                modifier = Modifier
                    .weight(1f)
                    .semantics { role = Role.RadioButton }
                    .testTag(if (value) "${testTagPrefix}_card" else "${testTagPrefix}_rings"),
            ) {
                Text(label, maxLines = 1)
            }
        }
    }
}

/** Outlined frame that cross-fades between the two styles. */
@Composable
internal fun StylePreviewFrame(
    cardStyle: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable (Boolean) -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        AnimatedContent(
            targetState = cardStyle,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = label,
            modifier = Modifier.padding(16.dp),
        ) { style -> content(style) }
    }
}

/**
 * The real expanded notification layout, built by the same code as the service and shown
 * with sample levels. Its buttons do nothing here.
 */
@Composable
internal fun NotificationStylePreview(cardStyle: Boolean, deviceName: String? = null) {
    val context = LocalContext.current
    // The real headset when it is known, otherwise a neutral name: never a model the user does not have.
    val name = deviceName ?: stringResource(R.string.preview_headset_name)
    val snapshot = remember(name) { previewSnapshot(name) }
    val remaining = context.notificationRemainingEstimate(PREVIEW_ESTIMATE)
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 12.dp)) {
            // Stands in for the header the system draws above a custom notification.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_stat_rlme),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    "${stringResource(R.string.app_name)} • $name",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            key(cardStyle, remaining, snapshot) {
                AndroidView(
                    modifier = Modifier.fillMaxWidth(),
                    factory = { viewContext ->
                        FrameLayout(viewContext).apply {
                            val views = HeadsetNotificationViews.expanded(
                                context = viewContext,
                                snapshot = snapshot,
                                remaining = remaining,
                                cardStyle = cardStyle,
                                openApp = null,
                            )
                            addView(views.apply(viewContext, this))
                        }
                    },
                )
            }
        }
    }
}

/** Switch, hint and live notification preview; used in the Settings dialog and in onboarding. */
@Composable
internal fun NotificationStyleChooser(
    cardStyle: Boolean,
    onChange: (Boolean) -> Unit,
    testTagPrefix: String,
    deviceName: String? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HeadsetStyleSegments(cardStyle, onChange, testTagPrefix)
        Text(
            stringResource(R.string.settings_notification_style_preview_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AnimatedContent(
            targetState = cardStyle,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "notification style preview",
        ) { style -> NotificationStylePreview(style, deviceName) }
    }
}

/** Settings row that opens the notification style choice with its preview. */
@Composable
internal fun NotificationStyleSettingsRow(cardStyle: Boolean) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    SettingsNavigationRow(
        icon = Symbols.NotificationsActive,
        title = stringResource(R.string.settings_notification_style),
        description = stringResource(
            if (cardStyle) R.string.settings_notification_style_card else R.string.settings_notification_style_rings,
        ),
        onClick = { choosing = true },
    )
    if (choosing) {
        NotificationStyleDialog(
            initial = cardStyle,
            onConfirm = {
                UiPreferences.setNotificationCardStyle(it)
                choosing = false
            },
            onDismiss = { choosing = false },
        )
    }
}

@Composable
private fun NotificationStyleDialog(
    initial: Boolean,
    onConfirm: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        // Wider than a standard dialog so the preview is close to the real notification width.
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 16.dp),
        icon = { Icon(Symbols.NotificationsActive, null) },
        title = { Text(stringResource(R.string.settings_notification_style)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                NotificationStyleChooser(selected, { selected = it }, testTagPrefix = "notification_style")
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(selected) },
                modifier = Modifier.testTag("notification_style_apply"),
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.action_apply)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

private fun previewSnapshot(deviceName: String) = HeadsetCompanionSnapshot(
    deviceName = deviceName,
    connected = true,
    leftBattery = CompanionBattery(level = 80, charging = false),
    rightBattery = CompanionBattery(level = 75, charging = false),
    caseBattery = CompanionBattery(level = 60, charging = false),
    ancMode = AncMode.NOISE_CANCELLATION,
    leftPlacement = EarbudPlacement.IN_EAR,
    rightPlacement = EarbudPlacement.IN_EAR,
    caseLidClosed = true,
)

private val PREVIEW_ESTIMATE = BatteryRuntimeEstimate(
    remainingMinMillis = (3 * 60 + 50) * 60_000L,
    remainingMaxMillis = (4 * 60 + 20) * 60_000L,
    dischargePercentPerHour = 0.0,
    observedDrop = 0,
    observedDurationMillis = 0L,
    reportingStepPercent = 0,
)
