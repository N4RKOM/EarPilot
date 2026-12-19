package com.n4r.earpilot.ui

import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.n4r.earpilot.R
import com.n4r.earpilot.protocol.BatteryState
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.WearState
import com.n4r.earpilot.transport.TransportState

/** Welcome, Bluetooth access, choosing the headset, its pictures, and the final setup. */
private const val ONBOARDING_STEPS = 5

internal const val STEP_WELCOME = 0
internal const val STEP_BLUETOOTH = 1
internal const val STEP_HEADSET = 2
internal const val STEP_IMAGES = 3
internal const val STEP_SETUP = 4

/**
 * What onboarding knows about the headset. [name] is set once a paired headset is remembered;
 * [imagesPending] means its pictures were not asked about yet and the server can know the model.
 */
internal data class OnboardingHeadset(
    val name: String? = null,
    val imagesPending: Boolean = false,
)

/**
 * The step to show. The stored [step] only says how far the person got; choosing the headset and the
 * pictures follow from the data, so a remembered headset skips its choice and answered pictures are not asked twice.
 */
internal fun onboardingEffectiveStep(
    step: Int,
    permissionGranted: Boolean,
    headset: OnboardingHeadset,
): Int {
    if (step <= STEP_WELCOME) return STEP_WELCOME
    if (!permissionGranted) return STEP_BLUETOOTH
    var effective = maxOf(step, STEP_HEADSET)
    if (effective == STEP_HEADSET && headset.name != null) effective = STEP_IMAGES
    if (effective == STEP_IMAGES && !headset.imagesPending) effective = STEP_SETUP
    return effective
}

@Composable
internal fun OnboardingScreen(onContinue: () -> Unit) {
    OnboardingPage(
        step = 0,
        onBack = null,
        icon = Symbols.Headphones,
        title = stringResource(R.string.onboarding_title),
        subtitle = stringResource(R.string.onboarding_subtitle),
        buttonText = stringResource(R.string.onboarding_continue),
        buttonTag = "onboarding_continue",
        onButton = onContinue,
    ) {
        OnboardingFeature(
            icon = Symbols.Bluetooth,
            title = stringResource(R.string.onboarding_bluetooth_title),
            detail = stringResource(R.string.onboarding_bluetooth_detail),
        )
        OnboardingFeature(
            icon = Symbols.Security,
            title = stringResource(R.string.onboarding_safety_title),
            detail = stringResource(R.string.onboarding_safety_detail),
        )
        OnboardingFeature(
            icon = Symbols.AutoAwesome,
            title = stringResource(R.string.onboarding_setup_title),
            detail = stringResource(R.string.onboarding_setup_detail),
        )
    }
}

/**
 * Asks for Nearby devices access. Inside onboarding it shows the step and a way back;
 * later (access revoked in system settings) it stands alone.
 */
@Composable
internal fun BluetoothPermissionScreen(
    step: Int? = null,
    onBack: (() -> Unit)? = null,
    onRequestPermission: () -> Unit,
) {
    OnboardingPage(
        step = step,
        onBack = onBack,
        icon = Symbols.Bluetooth,
        title = stringResource(R.string.permission_bluetooth_title),
        subtitle = stringResource(R.string.permission_bluetooth_detail),
        buttonText = stringResource(R.string.permission_bluetooth_action),
        buttonTag = "request_bluetooth_permission",
        onButton = onRequestPermission,
    )
}

@Composable
internal fun OnboardingSetupScreen(
    backgroundService: Boolean,
    onBackgroundServiceChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onContinue: () -> Unit,
    headsetCardStyle: Boolean = false,
    onHeadsetCardStyleChange: (Boolean) -> Unit = {},
    notificationCardStyle: Boolean = false,
    onNotificationCardStyleChange: (Boolean) -> Unit = {},
    headsetName: String? = null,
) {
    OnboardingPage(
        step = STEP_SETUP,
        onBack = onBack,
        icon = Symbols.Tune,
        title = stringResource(R.string.onboarding_finish_title),
        subtitle = stringResource(R.string.onboarding_finish_subtitle),
        // With a headset already chosen there is nothing left to pick; otherwise the picker opens next.
        buttonText = stringResource(if (headsetName != null) R.string.onboarding_done else R.string.onboarding_finish),
        buttonTag = "onboarding_finish",
        onButton = onContinue,
    ) {
        // The one decision on this page, in the same row style as in Settings.
        RlmeCard(Modifier.fillMaxWidth()) {
            RlmeToggleRow(
                title = stringResource(R.string.settings_background_service),
                description = stringResource(
                    if (backgroundService) R.string.settings_background_service_enabled
                    else R.string.settings_background_service_disabled,
                ),
                checked = backgroundService,
                onCheckedChange = onBackgroundServiceChange,
                leadingContent = { Icon(Symbols.PowerSettingsNew, null) },
            )
        }
        HeadsetStyleChoice(headsetCardStyle, onHeadsetCardStyleChange, headsetName)
        // Only shown with the background service: without it there is no status notification.
        if (backgroundService) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.settings_notification_style),
                    style = MaterialTheme.typography.titleMediumEmphasized,
                )
                NotificationStyleChooser(
                    notificationCardStyle,
                    onNotificationCardStyleChange,
                    testTagPrefix = "onboarding_notification_style",
                    deviceName = headsetName,
                )
            }
        }
    }
}

/** Rings or the devices-list card, with a live preview on sample levels. Settings can change it later. */
@Composable
private fun HeadsetStyleChoice(cardStyle: Boolean, onChange: (Boolean) -> Unit, deviceName: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(R.string.onboarding_headset_style_title),
            style = MaterialTheme.typography.titleMediumEmphasized,
        )
        HeadsetStyleSegments(cardStyle, onChange, testTagPrefix = "onboarding_style")
        StylePreviewFrame(cardStyle, label = "headset style preview") { style ->
            HeadsetHeroCard(
                deviceName = deviceName ?: stringResource(R.string.preview_headset_name),
                connection = PREVIEW_CONNECTION,
                state = PREVIEW_STATE,
                cachedCaseBattery = null,
                showBattery = true,
                hasRememberedDevice = false,
                onReconnect = {},
                onSelectDevice = {},
                onOpenBatteryHistory = {},
                cardStyle = style,
                showConnectionStatus = false,
            )
        }
    }
}

private val PREVIEW_CONNECTION = TransportState.Ready("00:00:00:00:00:00")
private val PREVIEW_STATE = TlHeadsetState(
    leftBattery = BatteryState(level = 80, charging = false),
    rightBattery = BatteryState(level = 75, charging = false),
    caseBattery = BatteryState(level = 60, charging = false),
    // Matches the notification preview, so both show the same statuses.
    leftWear = WearState(inBox = false, inEar = true, needsSafeVolumeReminder = false),
    rightWear = WearState(inBox = false, inEar = true, needsSafeVolumeReminder = false),
    caseCoverClosed = true,
)

/** Completion is only emitted by the last screen, never by the welcome or permission result. */
@Composable
internal fun OnboardingFlow(
    step: Int,
    bluetoothPermissionGranted: Boolean,
    backgroundService: Boolean,
    onStepChange: (Int) -> Unit,
    onRequestPermission: () -> Unit,
    onBackgroundServiceChange: (Boolean) -> Unit,
    onComplete: () -> Unit,
    headsetCardStyle: Boolean = false,
    onHeadsetCardStyleChange: (Boolean) -> Unit = {},
    notificationCardStyle: Boolean = false,
    onNotificationCardStyleChange: (Boolean) -> Unit = {},
    headset: OnboardingHeadset = OnboardingHeadset(),
    headsetContent: @Composable (onBack: () -> Unit, onSkip: () -> Unit) -> Unit = { _, _ -> },
    imagesContent: @Composable (deviceName: String, onBack: () -> Unit, onFinish: () -> Unit) -> Unit = { _, _, _ -> },
) {
    val back = { onStepChange(STEP_WELCOME) }
    val toSetup = { onStepChange(STEP_SETUP) }
    val effectiveStep = onboardingEffectiveStep(step, bluetoothPermissionGranted, headset)
    when (effectiveStep) {
        STEP_WELCOME -> OnboardingScreen { onStepChange(STEP_BLUETOOTH) }
        STEP_BLUETOOTH -> BluetoothPermissionScreen(
            step = STEP_BLUETOOTH,
            onBack = back,
            onRequestPermission = onRequestPermission,
        )
        STEP_HEADSET -> headsetContent(back, toSetup)
        STEP_IMAGES -> imagesContent(checkNotNull(headset.name), back, toSetup)
        else -> OnboardingSetupScreen(
            backgroundService = backgroundService,
            onBackgroundServiceChange = onBackgroundServiceChange,
            onBack = back,
            onContinue = onComplete,
            headsetCardStyle = headsetCardStyle,
            onHeadsetCardStyleChange = onHeadsetCardStyleChange,
            notificationCardStyle = notificationCardStyle,
            onNotificationCardStyleChange = onNotificationCardStyleChange,
            headsetName = headset.name,
        )
    }
    BackHandler(enabled = effectiveStep > STEP_WELCOME, onBack = back)
}

/** Shared layout so every step reads the same: progress, icon, title, text, action. */
@Composable
internal fun OnboardingPage(
    step: Int?,
    onBack: (() -> Unit)?,
    icon: ImageVector,
    title: String,
    subtitle: String,
    buttonText: String,
    buttonTag: String,
    onButton: () -> Unit,
    buttonEnabled: Boolean = true,
    secondaryText: String? = null,
    secondaryTag: String = "",
    onSecondary: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit = {},
) {
    // These screens are shown outside the app scaffold: without their own surface they fall back to the
    // window background and the default black content color, which breaks the dark theme.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null) {
                        IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) {
                            Icon(Symbols.ArrowBack, stringResource(R.string.action_back))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (step != null) StepDots(current = step, count = ONBOARDING_STEPS)
                }
                Surface(
                    modifier = Modifier.size(72.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(40.dp))
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.headlineMediumEmphasized)
                    Text(subtitle, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                content()
                Button(
                    onClick = onButton,
                    enabled = buttonEnabled,
                    modifier = Modifier.fillMaxWidth().height(56.dp).testTag(buttonTag),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(buttonText)
                }
                if (secondaryText != null) {
                    OutlinedButton(
                        onClick = onSecondary,
                        modifier = Modifier.fillMaxWidth().height(56.dp).testTag(secondaryTag),
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(secondaryText)
                    }
                }
            }
        }
    }
}

@Composable
private fun StepDots(current: Int, count: Int) {
    val description = stringResource(R.string.onboarding_step, current + 1, count)
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics { contentDescription = description },
    ) {
        repeat(count) { index ->
            val width by animateDpAsState(if (index == current) 24.dp else 8.dp, label = "step dot")
            Box(
                Modifier
                    .width(width)
                    .height(8.dp)
                    .background(
                        if (index <= current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        CircleShape,
                    ),
            )
        }
    }
}

@Composable
internal fun OnboardingFeature(icon: ImageVector, title: String, detail: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Surface(
            modifier = Modifier.size(48.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMediumEmphasized)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
