@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.n4r.earpilot.ui

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
import kotlinx.coroutines.delay
import androidx.compose.ui.layout.onSizeChanged
import com.n4r.earpilot.viewmodel.ProtocolSetupState
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import com.n4r.earpilot.protocol.headsetFirmware
import com.n4r.earpilot.viewmodel.PageData
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.scenario.ScenarioStore
import com.n4r.earpilot.companion.HeadsetCompanionStore
import com.n4r.earpilot.companion.forDevice
import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.AncStrength
import com.n4r.earpilot.protocol.FeatureSwitch
import com.n4r.earpilot.protocol.DynamicBassState
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.PersonalizedNoiseAction
import com.n4r.earpilot.protocol.WmNoiseMode
import com.n4r.earpilot.protocol.WmHeadsetState
import com.n4r.earpilot.protocol.AirohaHeadsetState
import com.n4r.earpilot.protocol.BatteryState
import com.n4r.earpilot.transport.*
import com.n4r.earpilot.viewmodel.MainViewModel
import kotlin.math.roundToInt

@Composable
internal fun ProtocolConfirmationDialog(
    family: ProtocolFamily,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val isTl = family == ProtocolFamily.TL_OPPO_V1
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(if (isTl) Symbols.Headphones else Symbols.Security, null) },
        title = { Text(stringResource(R.string.protocol_confirm_title, family.title)) },
        text = {
            Text(
                if (isTl) {
                    stringResource(R.string.protocol_confirm_tl_text)
                } else {
                    stringResource(R.string.protocol_confirm_wm_text)
                },
            )
        },
        confirmButton = { Button(onClick = onConfirm, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun DynamicBassRows(
    state: TlHeadsetState,
    busy: Boolean,
    loading: Boolean,
    onToggle: (Boolean) -> Unit,
    onSetLevel: (Int, Int?) -> Unit,
) {
    val bass = state.dynamicBass
    val haptics = LocalHapticFeedback.current
    var draftLevel by remember(bass?.currentValue) { mutableFloatStateOf((bass?.currentValue ?: 0).toFloat()) }
    val enabled = state.featureSwitches[FeatureSwitch.DYNAMIC_BASS.id]
    if (enabled != null) {
        RlmeToggleRow(
            title = stringResource(R.string.dynamic_bass),
            description = if (enabled && bass != null) {
                stringResource(R.string.dynamic_bass_level, draftLevel.roundToInt())
            } else {
                stringResource(R.string.dynamic_bass_detail)
            },
            checked = enabled,
            enabled = !busy,
            onCheckedChange = onToggle,
            leadingContent = { Icon(Symbols.GraphicEq, null, tint = MaterialTheme.colorScheme.primary) },
        )
    } else {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            headlineContent = { Text(stringResource(R.string.dynamic_bass), style = MaterialTheme.typography.bodyLargeEmphasized) },
            supportingContent = { Text(stringResource(R.string.dynamic_bass_unavailable)) },
            leadingContent = { Icon(Symbols.GraphicEq, null, tint = MaterialTheme.colorScheme.primary) },
        )
    }
    if (enabled == true) {
        Column(
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (bass == null) {
                    // Not read yet (or the read failed): the top bar refresh retries.
                    if (loading) LoadingRow()
                } else if (state.dynamicBassBands.size > 1) {
                    state.dynamicBassBands.forEachIndexed { index, band ->
                        DynamicBassBandSlider(
                            band = band,
                            index = index + 1,
                            busy = busy,
                            onSetLevel = { level -> onSetLevel(level, band.type) },
                        )
                    }
                } else {
                    Slider(
                        value = draftLevel,
                        onValueChange = { newValue ->
                            if (newValue.roundToInt() != draftLevel.roundToInt()) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            draftLevel = newValue
                        },
                        onValueChangeFinished = { onSetLevel(draftLevel.roundToInt(), null) },
                        valueRange = bass.minValue.toFloat()..bass.maxValue.toFloat(),
                        steps = (bass.maxValue - bass.minValue - 1).coerceAtLeast(0),
                        enabled = !busy && bass.maxValue > bass.minValue,
                    )
                    Row(Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(R.string.dynamic_bass_low),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            stringResource(R.string.dynamic_bass_high),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
        }
    }
}

private fun dynamicBassBandLabel(type: Int?): Int? = when (type) {
    1 -> R.string.dynamic_bass_band_low
    2 -> R.string.dynamic_bass_band_mid
    3 -> R.string.dynamic_bass_band_high
    else -> null
}

@Composable
private fun DynamicBassBandSlider(
    band: DynamicBassState,
    index: Int,
    busy: Boolean,
    onSetLevel: (Int) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var draft by remember(band.currentValue) { mutableFloatStateOf(band.currentValue.toFloat()) }
    val title = dynamicBassBandLabel(band.type)?.let { stringResource(it) }
        ?: stringResource(R.string.dynamic_bass_band_n, index)
    Column {
        Row(Modifier.fillMaxWidth()) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.weight(1f))
            Text(
                stringResource(R.string.dynamic_bass_level, draft.roundToInt()),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = draft,
            onValueChange = { newValue ->
                if (newValue.roundToInt() != draft.roundToInt()) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                draft = newValue
            },
            onValueChangeFinished = { onSetLevel(draft.roundToInt()) },
            valueRange = band.minValue.toFloat()..band.maxValue.toFloat(),
            steps = (band.maxValue - band.minValue - 1).coerceAtLeast(0),
            enabled = !busy && band.maxValue > band.minValue,
        )
    }
}

@Composable
internal fun localizedPersonalizedNoiseResult(result: Int): String = stringResource(
    when (result) {
        0 -> R.string.personalized_anc_result_saved
        1 -> R.string.personalized_anc_result_not_silent
        2 -> R.string.personalized_anc_result_fit
        3 -> R.string.personalized_anc_result_wind
        4 -> R.string.personalized_anc_result_still
        5 -> R.string.personalized_anc_result_audio
        else -> R.string.personalized_anc_result_unknown
    },
)

@Composable
internal fun localizedAncStrengthTitle(strength: AncStrength): String = stringResource(
    when (strength) {
        AncStrength.MAX -> R.string.anc_strength_max
        AncStrength.MILD -> R.string.anc_strength_mild
        AncStrength.MODERATE -> R.string.anc_strength_moderate
        AncStrength.SMART -> R.string.anc_strength_smart
    },
)

@Composable
internal fun localizedAncStrengthDescription(strength: AncStrength): String = stringResource(
    when (strength) {
        AncStrength.MAX -> R.string.anc_strength_max_description
        AncStrength.MILD -> R.string.anc_strength_mild_description
        AncStrength.MODERATE -> R.string.anc_strength_moderate_description
        AncStrength.SMART -> R.string.anc_strength_smart_description
    },
)

@Composable
internal fun localizedOverviewFeatureTitle(feature: FeatureSwitch): String = stringResource(
    when (feature) {
        FeatureSwitch.HI_RES_AUDIO -> R.string.hi_res_audio
        FeatureSwitch.ENHANCE_VOICE -> R.string.voice_enhancement_title
        FeatureSwitch.ANTI_WIND_NOISE -> R.string.wind_protection_title
        FeatureSwitch.DYNAMIC_BASS -> R.string.dynamic_bass
        FeatureSwitch.SPATIAL_AUDIO -> R.string.spatial_audio
        FeatureSwitch.PERSONALIZED_HEARING -> R.string.hearing_title
        FeatureSwitch.PERSONALIZED_NOISE -> R.string.personalized_anc_title
        FeatureSwitch.DUAL_CONNECTION -> R.string.controls_connections_title
        else -> R.string.controls_features_title
    },
)

@Composable
internal fun localizedOverviewFeatureDescription(feature: FeatureSwitch): String = stringResource(
    when (feature) {
        FeatureSwitch.HI_RES_AUDIO -> R.string.hi_res_audio_detail
        FeatureSwitch.ENHANCE_VOICE -> R.string.voice_enhancement_description
        FeatureSwitch.ANTI_WIND_NOISE -> R.string.wind_protection_description
        FeatureSwitch.DYNAMIC_BASS -> R.string.dynamic_bass_detail
        FeatureSwitch.SPATIAL_AUDIO -> R.string.spatial_audio_detail
        FeatureSwitch.PERSONALIZED_HEARING -> R.string.hearing_description
        FeatureSwitch.PERSONALIZED_NOISE -> R.string.personalized_anc_description
        FeatureSwitch.DUAL_CONNECTION -> R.string.controls_connections_description
        else -> R.string.controls_features_note
    },
)

@Composable
private fun WmOverviewCard(
    state: WmHeadsetState,
    busy: Boolean,
    onRefresh: () -> Unit,
    onNoiseModeChanged: (WmNoiseMode) -> Unit,
    onGameModeChanged: (Boolean) -> Unit,
) {
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("WM / SimpleSpp", style = MaterialTheme.typography.titleLarge)
                    Text(
                stringResource(if (state.authenticated) R.string.wm_authenticated else R.string.wm_auth_waiting),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onRefresh, enabled = !busy, shapes = IconButtonDefaults.shapes()) {
                    Icon(Symbols.Refresh, stringResource(R.string.action_refresh_settings))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                CompactBatteryValue(stringResource(R.string.earbud_left), state.leftBattery)
                CompactBatteryValue(stringResource(R.string.battery_case), state.caseBattery)
                CompactBatteryValue(stringResource(R.string.earbud_right), state.rightBattery)
            }
            Text(stringResource(R.string.section_noise_control), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(WmNoiseMode.NOISE_CANCELLATION, WmNoiseMode.OFF, WmNoiseMode.TRANSPARENCY).forEach { mode ->
                    FilterChip(
                        selected = state.noiseMode == mode,
                        onClick = { onNoiseModeChanged(mode) },
                        label = { Text(localizedWmNoiseMode(mode)) },
                        enabled = !busy && state.authenticated,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            state.gameMode?.let { enabled ->
                RlmeToggleRow(
                    title = stringResource(R.string.feature_game_title),
                    description = stringResource(R.string.overview_game_mode_description),
                    checked = enabled,
                    enabled = !busy,
                    onCheckedChange = onGameModeChanged,
                )
            }
            state.firmware?.let {
                Text(stringResource(R.string.overview_firmware_version, it), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun AirohaOverviewCard(
    state: AirohaHeadsetState,
    busy: Boolean,
    onRefresh: () -> Unit,
    onGameModeChanged: (Boolean) -> Unit,
) {
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("LD / Airoha RACE", style = MaterialTheme.typography.titleLarge)
                    Text(
                        when (state.agentIsRight) {
                            true -> stringResource(R.string.airoha_agent_right)
                            false -> stringResource(R.string.airoha_agent_left)
                            null -> stringResource(R.string.airoha_agent_unknown)
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onRefresh, enabled = !busy, shapes = IconButtonDefaults.shapes()) {
                    Icon(Symbols.Refresh, stringResource(R.string.action_refresh_settings))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                val left = if (state.agentIsRight == true) state.partnerBattery else state.agentBattery
                val right = if (state.agentIsRight == true) state.agentBattery else state.partnerBattery
                CompactBatteryValue(stringResource(R.string.earbud_left), left)
                CompactBatteryValue(stringResource(R.string.earbud_right), right)
            }
            state.gameMode?.let { enabled ->
                RlmeToggleRow(
                    title = stringResource(R.string.feature_game_title),
                    description = stringResource(R.string.overview_game_mode_description),
                    checked = enabled,
                    enabled = !busy,
                    onCheckedChange = onGameModeChanged,
                )
            }
        }
    }
}

@Composable
private fun CompactBatteryValue(label: String, value: Int?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Symbols.BatteryStd, null, tint = MaterialTheme.colorScheme.primary)
        Text(value?.let { "$it%" } ?: "—", style = MaterialTheme.typography.titleMedium)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun HeadsetOverviewPage(
    vm: MainViewModel,
    connection: TransportState,
    listState: LazyListState,
    onSelectDevice: () -> Unit,
    onOpenPage: (Page) -> Unit,
    // Set when this is the list pane of list-detail: the page open beside it, which is
    // highlighted, and rows that would open a sheet open a page there instead.
    selectedPage: Page? = null,
) {
    val context = LocalContext.current
    val uiPreferences by UiPreferences.state.collectAsStateWithLifecycle()
    val state by vm.tlState.collectAsStateWithLifecycle()
    val wmState by vm.wmState.collectAsStateWithLifecycle()
    val airohaState by vm.airohaState.collectAsStateWithLifecycle()
    val family by vm.protocolFamily.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val busy by vm.commandBusy.collectAsStateWithLifecycle()
    val protocolSetup by vm.protocolSetup.collectAsStateWithLifecycle()
    val devices by vm.devices.collectAsStateWithLifecycle()
    val rememberedAddress by vm.rememberedDeviceAddress.collectAsStateWithLifecycle()
    val cachedCaseBattery = remember(context, rememberedAddress) {
        HeadsetCompanionStore.read(context)
            .forDevice(rememberedAddress)
            .caseBattery
            ?.let { BatteryState(level = it.level, charging = it.charging) }
    }
    val dialogs = remember { HeadsetOverviewDialogState() }
    val history by vm.batteryHistory.collectAsStateWithLifecycle()
    // History of the selected headset only, never another device's levels.
    val ownHistory = history.takeIf { it.deviceAddress.equals(rememberedAddress, ignoreCase = true) }
    val deviceName = devices.firstOrNull { it.address.equals(rememberedAddress, ignoreCase = true) }?.name
        ?: lastKnownHeadsetName(rememberedAddress)
        ?: rememberedAddress?.let { stringResource(R.string.devices_default_name) }
        ?: stringResource(R.string.headset_not_selected)
    val ready = connection is TransportState.Ready
    val restoringSession by vm.restoringRememberedHeadset.collectAsStateWithLifecycle()
    // The first sync after connecting normally sets sessionSynchronized; this cap keeps the
    // loading card from staying up if that sync fails without the setup reporting it.
    val tlConnected = ready && state.protocolDetected
    var syncWaitExpired by remember { mutableStateOf(false) }
    LaunchedEffect(tlConnected) {
        syncWaitExpired = false
        if (tlConnected) {
            delay(SETTINGS_SYNC_WAIT_MS)
            syncWaitExpired = true
        }
    }
    val presentation = headsetOverviewPresentation(
        ready = ready,
        family = family,
        state = state,
        restoring = restoringSession &&
            connection !is TransportState.BluetoothOff &&
            protocolSetup !is ProtocolSetupState.Failed,
        settingsLoaded = state.sessionSynchronized ||
            protocolSetup is ProtocolSetupState.Ready ||
            protocolSetup is ProtocolSetupState.Failed ||
            syncWaitExpired,
    )
    var heroHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val windowSize = LocalWindowInfo.current.containerSize
    val windowWidth = with(density) { windowSize.width.toDp() }
    val windowHeight = with(density) { windowSize.height.toDp() }
    val compactOverview = usesCompactHeadsetOverview(
        widthDp = windowWidth.value,
        heightDp = windowHeight.value,
        fontScale = density.fontScale,
    )

    // Settings that replace the loading card fade and rise into place; any other change of
    // content shows at once. A new animation starts each time the content changes.
    val lastContent = remember { object { var value: HeadsetOverviewContent? = null } }
    val settingsReveal = remember(presentation.content) {
        val revealing = presentation.content == HeadsetOverviewContent.TL &&
            lastContent.value == HeadsetOverviewContent.LOADING
        Animatable(if (revealing) 0f else 1f)
    }
    SideEffect { lastContent.value = presentation.content }
    val revealSpec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    LaunchedEffect(settingsReveal) { settingsReveal.animateTo(1f, revealSpec) }

    val topPadding = 8.dp
    val bottomPadding = if (compactOverview) 8.dp else 16.dp
    val itemSpacing = if (compactOverview) 12.dp else 16.dp
    CompositionLocalProvider(LocalSettingsReveal provides { settingsReveal.value }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val viewportHeight = maxHeight
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    start = headsetOverviewHorizontalPadding(windowWidth.value).dp,
                    end = headsetOverviewHorizontalPadding(windowWidth.value).dp,
                    // The card follows the top bar closely; the name is already in the bar.
                    top = topPadding,
                    bottom = bottomPadding,
                ),
                verticalArrangement = Arrangement.spacedBy(itemSpacing),
            ) {
                item(key = "hero") {
                    Box(Modifier.onSizeChanged { heroHeightPx = it.height }) {
                        HeadsetHeroCard(
                            deviceName = deviceName,
                            connection = connection,
                            state = state,
                            cachedCaseBattery = cachedCaseBattery,
                            showBattery = presentation.showBattery,
                            hasRememberedDevice = rememberedAddress != null,
                            onReconnect = vm::reconnectNow,
                            onSelectDevice = onSelectDevice,
                            onOpenBatteryHistory = { onOpenPage(Page.BATTERY_HISTORY) },
                            compactLayout = compactOverview,
                            lastUpdatedMillis = ownHistory
                                ?.let { listOfNotNull(it.left.lastOrNull(), it.case.lastOrNull(), it.right.lastOrNull()) }
                                ?.maxOfOrNull { it.timestampMillis },
                            lastKnownLeft = ownHistory?.left?.lastOrNull()?.let { BatteryState(it.level, charging = false) },
                            lastKnownRight = ownHistory?.right?.lastOrNull()?.let { BatteryState(it.level, charging = false) },
                            showName = false,
                            cardStyle = uiPreferences.headsetCardStyle,
                            showConnectionStatus = false,
                            // With the full controls, battery history is a row in Tools instead; the
                            // not-connected screen keeps to the connection card.
                            showBatteryHistoryLink = presentation.content == HeadsetOverviewContent.WM ||
                                presentation.content == HeadsetOverviewContent.AIROHA,
                            reconnecting = presentation.content == HeadsetOverviewContent.LOADING,
                        )
                    }
                }
                when (presentation.content) {
                    HeadsetOverviewContent.LOADING -> item(key = "loading") {
                        // Fills the rest of the screen, so the settings appear in its place at once.
                        val heroHeight = with(density) { heroHeightPx.toDp() }
                        OverviewLoadingCard(
                            loadingSettings = tlConnected,
                            modifier = Modifier
                                .animateItem()
                                .height(
                                    (viewportHeight - topPadding - bottomPadding - itemSpacing - heroHeight)
                                        .coerceAtLeast(LOADING_CARD_MIN_HEIGHT),
                                ),
                        )
                    }
                    HeadsetOverviewContent.WM -> {
                        wmOverviewItems(vm, wmState, busy)
                        scenarioToolItems(onOpenPage, selectedPage)
                    }
                    HeadsetOverviewContent.AIROHA -> {
                        airohaOverviewItems(vm, airohaState, busy)
                        scenarioToolItems(onOpenPage, selectedPage)
                    }
                    HeadsetOverviewContent.INACTIVE -> {
                        inactiveOverviewItems(
                            connection = connection,
                            hasRememberedDevice = rememberedAddress != null,
                            onReconnect = vm::reconnectNow,
                            onSelectDevice = onSelectDevice,
                            ready = ready,
                            mode = mode,
                            advancedMode = uiPreferences.advancedMode,
                            busy = busy,
                            protocolSetup = protocolSetup,
                            onRetryProtocolSetup = vm::retryProtocolSetup,
                            onConfirmProtocol = { dialogs.pendingProtocolConfirmation = it },
                        )
                        scenarioToolItems(onOpenPage, selectedPage)
                    }
                    HeadsetOverviewContent.TL -> tlOverviewItems(
                        vm = vm,
                        state = state,
                        busy = busy,
                        presentation = presentation,
                        dialogs = dialogs,
                        advancedMode = uiPreferences.advancedMode,
                        onOpenPage = onOpenPage,
                        compactLayout = compactOverview,
                        selectedPage = selectedPage,
                    )
                }
            }
        }
    }

    HeadsetOverviewDialogs(vm, state, busy, dialogs)
}

/** Progress of the settings appearing after the loading card, 0 to 1 (may overshoot). */
private val LocalSettingsReveal = staticCompositionLocalOf<() -> Float> { { 1f } }

/** How far the settings rise as they appear. */
private val SETTINGS_REVEAL_DISTANCE = 24.dp

/**
 * An overview item that joins the settings' appearance after the loading card. Read in the
 * draw phase, so the animation does not recompose the items.
 */
internal fun LazyListScope.revealItem(key: Any? = null, content: @Composable () -> Unit) {
    item(key) {
        val progress = LocalSettingsReveal.current
        val distance = with(LocalDensity.current) { SETTINGS_REVEAL_DISTANCE.toPx() }
        Box(
            Modifier.graphicsLayer {
                val value = progress()
                alpha = value.coerceIn(0f, 1f)
                translationY = (1f - value) * distance
            },
        ) { content() }
    }
}

/** How long the settings wait for the first sync after connecting before showing anyway. */
private const val SETTINGS_SYNC_WAIT_MS = 4_000L
private val LOADING_CARD_MIN_HEIGHT = 200.dp

/** In place of the settings while the app reconnects and reads them. */
@Composable
private fun OverviewLoadingCard(loadingSettings: Boolean, modifier: Modifier = Modifier) {
    RlmeCard(modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            LoadingIndicator(Modifier.size(64.dp))
            AnimatedContent(
                targetState = loadingSettings,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "overview loading",
            ) { settings ->
                Text(
                    stringResource(
                        if (settings) R.string.overview_loading_settings else R.string.overview_loading_connecting,
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

internal enum class HeadsetOverviewContent {
    WM,
    AIROHA,
    INACTIVE,
    /** Reconnecting to a known headset, or reading its settings: a loading card instead. */
    LOADING,
    TL,
}

internal data class HeadsetOverviewPresentation(
    val content: HeadsetOverviewContent,
    val showBattery: Boolean,
    val showAncCycle: Boolean,
    val showEqualizer: Boolean,
    val showDynamicBass: Boolean,
    val showSpatialAudio: Boolean,
    val showCustomEqualizer: Boolean,
    val showPersonalHearing: Boolean,
    val showHiResAudio: Boolean,
) {
    val showSoundSettings: Boolean
        get() = showEqualizer || showDynamicBass || showSpatialAudio ||
            showCustomEqualizer || showPersonalHearing || showHiResAudio

    val showSoundSelections: Boolean
        get() = showEqualizer || showCustomEqualizer || showPersonalHearing
}

internal fun headsetOverviewPresentation(
    ready: Boolean,
    family: ProtocolFamily,
    state: TlHeadsetState,
    /**
     * The app is reconnecting to a remembered, already set up headset on its own: a loading card
     * stands in for the settings, instead of the not-connected and setup cards flashing by.
     */
    restoring: Boolean = false,
    /** The connected TL headset's settings have been read (or waiting for them gave up). */
    settingsLoaded: Boolean = true,
): HeadsetOverviewPresentation {
    val tlConnected = ready && state.protocolDetected
    val content = when {
        ready && family == ProtocolFamily.WM_SIMPLE_SPP -> HeadsetOverviewContent.WM
        ready && family == ProtocolFamily.LD_AIROHA_RACE -> HeadsetOverviewContent.AIROHA
        tlConnected && settingsLoaded -> HeadsetOverviewContent.TL
        tlConnected -> HeadsetOverviewContent.LOADING
        restoring && family != ProtocolFamily.UNKNOWN -> HeadsetOverviewContent.LOADING
        else -> HeadsetOverviewContent.INACTIVE
    }
    return HeadsetOverviewPresentation(
        content = content,
        showBattery = state.capabilities?.battery == true ||
            listOf(state.leftBattery, state.rightBattery, state.caseBattery).any { it != null },
        showAncCycle = state.capabilities?.noiseControl == true || state.ancCycleRawValue != null,
        showEqualizer = state.capabilities?.equalizer == true || state.eqPresetRawValue != null,
        showDynamicBass = state.capabilities?.supportsDynamicBassRead == true ||
            state.featureSwitches.containsKey(FeatureSwitch.DYNAMIC_BASS.id),
        showSpatialAudio = state.capabilities?.spatialAudioModes == true ||
            state.featureSwitches.containsKey(FeatureSwitch.SPATIAL_AUDIO.id),
        showCustomEqualizer = state.capabilities?.customEqualizer == true,
        showPersonalHearing = state.capabilities?.nativeHearingProfile == true ||
            state.featureSwitches.containsKey(FeatureSwitch.PERSONALIZED_HEARING.id),
        showHiResAudio = state.featureSwitches.containsKey(FeatureSwitch.HI_RES_AUDIO.id),
    )
}

@Stable
internal class HeadsetOverviewDialogState {
    var pendingWindProtection by mutableStateOf<Boolean?>(null)
    var pendingSoundFeatureChange by mutableStateOf<Pair<FeatureSwitch, Boolean>?>(null)
    var showPersonalizedNoiseSheet by mutableStateOf(false)
    var showAncCycleSheet by mutableStateOf(false)
    var showEqPresetSheet by mutableStateOf(false)
    var showDeviceFeaturesSheet by mutableStateOf(false)
    var pendingDeviceFeatureChange by mutableStateOf<Pair<FeatureSwitch, Boolean>?>(null)
    var pendingProtocolConfirmation by mutableStateOf<ProtocolFamily?>(null)
}

private fun LazyListScope.wmOverviewItems(
    vm: MainViewModel,
    state: WmHeadsetState,
    busy: Boolean,
) {
    item {
        WmOverviewCard(
            state = state,
            busy = busy,
            onRefresh = vm::requestAll,
            onNoiseModeChanged = vm::setWmNoiseMode,
            onGameModeChanged = vm::setWmGameMode,
        )
    }
}

private fun LazyListScope.airohaOverviewItems(
    vm: MainViewModel,
    state: AirohaHeadsetState,
    busy: Boolean,
) {
    item {
        AirohaOverviewCard(
            state = state,
            busy = busy,
            onRefresh = vm::requestAirohaOverview,
            onGameModeChanged = vm::setAirohaGameMode,
        )
    }
}

/** What is going on without controls, in plain words, with the one action that helps. */
@Composable
private fun ConnectionStateCard(
    connection: TransportState,
    hasRememberedDevice: Boolean,
    onReconnect: () -> Unit,
    onSelectDevice: () -> Unit,
) {
    val connecting = connection is TransportState.Connecting ||
        connection is TransportState.Reconnecting ||
        connection is TransportState.Connected
    val (icon, title, text) = when {
        !hasRememberedDevice -> Triple(Symbols.Headphones, R.string.overview_no_headset_title, R.string.overview_no_headset_text)
        connection is TransportState.BluetoothOff ->
            Triple(Symbols.BluetoothDisabled, R.string.devices_bluetooth_off, R.string.devices_bluetooth_off_detail)
        connecting -> Triple(Symbols.BluetoothSearching, R.string.overview_connecting_title, R.string.overview_connecting_text)
        connection is TransportState.Error -> Triple(Symbols.ErrorOutline, R.string.overview_error_title, R.string.overview_error_text)
        else -> Triple(Symbols.LinkOff, R.string.overview_disconnected_title, R.string.overview_disconnected_text)
    }
    RlmeCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(title), style = MaterialTheme.typography.titleMediumEmphasized)
            }
            Text(stringResource(text), color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                !hasRememberedDevice -> Button(onClick = onSelectDevice, modifier = Modifier.fillMaxWidth(), shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.action_select_headset))
                }
                connection is TransportState.BluetoothOff -> OpenBluetoothSettingsButton(Modifier.fillMaxWidth())
                // The app is already trying; a button would only interrupt it.
                connecting -> LinearProgressIndicator(Modifier.fillMaxWidth())
                connection is TransportState.Error -> Button(onClick = onReconnect, modifier = Modifier.fillMaxWidth(), shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.action_retry_connection))
                }
                else -> Button(onClick = onReconnect, modifier = Modifier.fillMaxWidth(), shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.action_connect))
                }
            }
        }
    }
}

private fun LazyListScope.inactiveOverviewItems(
    connection: TransportState,
    hasRememberedDevice: Boolean,
    onReconnect: () -> Unit,
    onSelectDevice: () -> Unit,
    ready: Boolean,
    mode: TransportMode,
    advancedMode: Boolean,
    busy: Boolean,
    protocolSetup: com.n4r.earpilot.viewmodel.ProtocolSetupState,
    onRetryProtocolSetup: () -> Unit,
    onConfirmProtocol: (ProtocolFamily) -> Unit,
) {
    if (ready && mode == TransportMode.STANDARD_SPP) {
        item {
            ProtocolSetupCard(
                state = protocolSetup,
                onRetry = onRetryProtocolSetup,
            )
        }
    } else if (ready) {
        // Connected over a diagnostic transport (advanced mode): controls need Standard SPP.
        item {
            EmptyState(
                stringResource(R.string.controls_inactive_title),
                stringResource(R.string.controls_inactive_connection),
            )
        }
    } else {
        item { ConnectionStateCard(connection, hasRememberedDevice, onReconnect, onSelectDevice) }
    }
    if (ready && mode == TransportMode.STANDARD_SPP && advancedMode) {
        item {
            Text(
                stringResource(R.string.protocol_setup_manual_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            ProtocolSelectionButtons(
                busy = busy,
                onConfirmProtocol = onConfirmProtocol,
            )
        }
    }
}

@Composable
private fun ProtocolSelectionButtons(
    busy: Boolean,
    onConfirmProtocol: (ProtocolFamily) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(
            onClick = { onConfirmProtocol(ProtocolFamily.TL_OPPO_V1) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            shapes = ButtonDefaults.shapes(),
        ) {
            Icon(Symbols.Headphones, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.protocol_identify_tl))
        }
        OutlinedButton(
            onClick = { onConfirmProtocol(ProtocolFamily.WM_SIMPLE_SPP) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            shapes = ButtonDefaults.shapes(),
        ) {
            Icon(Symbols.Security, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.protocol_identify_wm))
        }
    }
}

private fun LazyListScope.tlOverviewItems(
    vm: MainViewModel,
    state: TlHeadsetState,
    busy: Boolean,
    presentation: HeadsetOverviewPresentation,
    dialogs: HeadsetOverviewDialogState,
    advancedMode: Boolean,
    onOpenPage: (Page) -> Unit,
    compactLayout: Boolean,
    selectedPage: Page?,
) {
    noiseControlItems(vm, state, busy, presentation, dialogs, compactLayout)
    soundSettingsItems(vm, state, busy, presentation, dialogs, onOpenPage, selectedPage)
    headsetNavigationItems(state, dialogs, advancedMode, presentation.showAncCycle, onOpenPage, selectedPage)
}

private fun LazyListScope.noiseControlItems(
    vm: MainViewModel,
    state: TlHeadsetState,
    busy: Boolean,
    presentation: HeadsetOverviewPresentation,
    dialogs: HeadsetOverviewDialogState,
    compactLayout: Boolean,
) {
    revealItem {
        NoiseControlSelector(
            selectedMode = state.ancMode,
            enabled = !busy,
            onSelect = vm::setAncMode,
            compactLayout = compactLayout,
        )
    }
    if (state.ancMode == AncMode.NOISE_CANCELLATION) {
        revealItem {
            ActiveAncSettings(
                state = state,
                enabled = !busy,
                onStrengthSelected = vm::setAncStrength,
                onPersonalizedNoiseChanged = { requested ->
                    handlePersonalizedNoiseChange(vm, state, dialogs, requested)
                },
            )
        }
    }
    val showTransparencySettings = state.ancMode == AncMode.TRANSPARENCY &&
        (
            state.featureSwitches.containsKey(FeatureSwitch.ENHANCE_VOICE.id) ||
                state.featureSwitches.containsKey(FeatureSwitch.ANTI_WIND_NOISE.id)
            )
    if (showTransparencySettings) {
        revealItem {
            ActiveTransparencySettings(
                enabled = !busy,
                voiceEnhancement = state.featureSwitches[FeatureSwitch.ENHANCE_VOICE.id],
                windProtection = state.featureSwitches[FeatureSwitch.ANTI_WIND_NOISE.id],
                onVoiceEnhancementChanged = { enabled ->
                    dialogs.pendingSoundFeatureChange = FeatureSwitch.ENHANCE_VOICE to enabled
                },
                onWindProtectionChanged = { enabled -> dialogs.pendingWindProtection = enabled },
            )
        }
    }
}

private fun handlePersonalizedNoiseChange(
    vm: MainViewModel,
    state: TlHeadsetState,
    dialogs: HeadsetOverviewDialogState,
    requested: Boolean,
) {
    when {
        requested -> {
            dialogs.showPersonalizedNoiseSheet = true
            if (state.personalizedNoiseProfileExists == null) {
                vm.requestPersonalizedNoiseProfile()
            }
        }
        state.personalizedNoiseCalibrating ->
            vm.setPersonalizedNoise(PersonalizedNoiseAction.CANCEL_TEST)
        else -> vm.setFeatureSwitch(FeatureSwitch.PERSONALIZED_NOISE, false)
    }
}

private fun LazyListScope.soundSettingsItems(
    vm: MainViewModel,
    state: TlHeadsetState,
    busy: Boolean,
    presentation: HeadsetOverviewPresentation,
    dialogs: HeadsetOverviewDialogState,
    onOpenPage: (Page) -> Unit,
    selectedPage: Page?,
) {
    if (!presentation.showSoundSettings) return
    revealItem {
        Text(
            stringResource(R.string.section_sound),
            style = MaterialTheme.typography.titleLargeEmphasized,
        )
    }
    revealItem {
        SoundSettingsCard(
            vm = vm,
            state = state,
            busy = busy,
            presentation = presentation,
            dialogs = dialogs,
            onOpenPage = onOpenPage,
            selectedPage = selectedPage,
        )
    }
}

/**
 * Opens [page] beside the list in list-detail, else the sheet with the same content:
 * a sheet over a two-pane window would leave the detail pane unused.
 */
private fun openPageOrSheet(selectedPage: Page?, page: Page, onOpenPage: (Page) -> Unit, showSheet: () -> Unit) {
    if (selectedPage != null) onOpenPage(page) else showSheet()
}

@Composable
private fun SoundSettingsCard(
    vm: MainViewModel,
    state: TlHeadsetState,
    busy: Boolean,
    presentation: HeadsetOverviewPresentation,
    dialogs: HeadsetOverviewDialogState,
    onOpenPage: (Page) -> Unit,
    selectedPage: Page?,
) {
    val showProfile = presentation.showSoundSelections &&
        (presentation.showEqualizer || presentation.showCustomEqualizer)
    val showHearing = presentation.showSoundSelections && presentation.showPersonalHearing
    val spatialKnown = state.featureSwitches[FeatureSwitch.SPATIAL_AUDIO.id] != null
    RlmeSegmentedGroup {
        if (showProfile) item(selected = selectedPage == Page.SOUND_PROFILE) {
            SoundProfileRow(
                state,
                enabled = !busy,
                onClick = {
                    openPageOrSheet(selectedPage, Page.SOUND_PROFILE, onOpenPage) { dialogs.showEqPresetSheet = true }
                },
            )
        }
        if (showHearing) item(selected = selectedPage == Page.PERSONALIZATION) {
            PersonalHearingRow(state, onClick = { onOpenPage(Page.PERSONALIZATION) })
        }
        if (presentation.showSpatialAudio && spatialKnown) item {
            SpatialAudioRows(
                state = state,
                busy = busy,
                onToggle = { enabled ->
                    dialogs.pendingSoundFeatureChange = FeatureSwitch.SPATIAL_AUDIO to enabled
                },
            )
        }
        if (presentation.showHiResAudio) item {
            FeatureToggleRow(
                feature = FeatureSwitch.HI_RES_AUDIO,
                checked = state.featureSwitches[FeatureSwitch.HI_RES_AUDIO.id] == true,
                enabled = !busy,
                onCheckedChange = { enabled ->
                    dialogs.pendingSoundFeatureChange = FeatureSwitch.HI_RES_AUDIO to enabled
                },
            )
        }
        if (presentation.showDynamicBass) item {
            DynamicBassRows(
                state = state,
                busy = busy,
                loading = rememberPageLoad(
                    vm,
                    PageData.DYNAMIC_BASS,
                    state.capabilities?.supportsDynamicBassRead == true &&
                        state.featureSwitches[FeatureSwitch.DYNAMIC_BASS.id] == true &&
                        state.dynamicBass == null,
                ),
                onToggle = { enabled ->
                    dialogs.pendingSoundFeatureChange = FeatureSwitch.DYNAMIC_BASS to enabled
                },
                onSetLevel = { level, type -> vm.setDynamicBassLevel(level, type) },
            )
        }
    }
}

private fun LazyListScope.headsetNavigationItems(
    state: TlHeadsetState,
    dialogs: HeadsetOverviewDialogState,
    advancedMode: Boolean,
    showAncCycle: Boolean,
    onOpenPage: (Page) -> Unit,
    selectedPage: Page?,
) {
    val tools = headsetToolPages(state.capabilities?.earFitTest == true, advancedMode)
    if (tools.isNotEmpty()) {
        revealItem { SectionTitle(stringResource(R.string.headset_tools)) }
        revealItem { HeadsetToolsCard(tools, onOpenPage, selectedPage) }
    }
    revealItem { SectionTitle(stringResource(R.string.headset_settings_section)) }
    revealItem {
        HeadsetSettingsNavigationCard(
            state = state,
            pages = headsetSettingsPages(),
            showAncCycle = showAncCycle,
            dialogs = dialogs,
            onOpenPage = onOpenPage,
            selectedPage = selectedPage,
        )
    }
}

/** Tools of the connected headset; battery history sits here rather than under the battery card. */
internal fun headsetToolPages(showEarFit: Boolean, advancedMode: Boolean): List<Page> =
    buildList {
        add(Page.FIND_EARBUDS)
        add(Page.SCENARIOS)
        add(Page.BATTERY_HISTORY)
        if (showEarFit) add(Page.EAR_FIT_TEST)
        if (advancedMode) add(Page.AUDIO_TEST)
    }

/** Scenarios are set up without a connection too, so layouts without the other tools keep this row. */
private fun LazyListScope.scenarioToolItems(onOpenPage: (Page) -> Unit, selectedPage: Page?) {
    revealItem { SectionTitle(stringResource(R.string.headset_tools)) }
    revealItem { HeadsetToolsCard(listOf(Page.SCENARIOS), onOpenPage, selectedPage) }
}

internal fun headsetSettingsPages(): List<Page> =
    listOf(Page.TOUCH, Page.CONNECTIONS, Page.FEATURES, Page.DEVICE_INFO)

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLargeEmphasized)
}

/** Rows of one group as an Expressive segmented list. */
@Composable
private fun NavigationGroupCard(rows: List<Pair<Boolean, @Composable () -> Unit>>) {
    RlmeSegmentedGroup { rows.forEach { (selected, row) -> item(selected, row) } }
}

@Composable
private fun HeadsetToolsCard(pages: List<Page>, onOpenPage: (Page) -> Unit, selectedPage: Page?) {
    NavigationGroupCard(
        pages.map { page ->
            if (page == Page.SCENARIOS) {
                return@map (page == selectedPage) to @Composable { ScenariosRow(onClick = { onOpenPage(page) }) }
            }
            (page == selectedPage) to @Composable {
                val (icon, title, description) = when (page) {
                    Page.FIND_EARBUDS -> Triple(Symbols.LocationSearching, R.string.page_find_earbuds, R.string.headset_find_earbuds_description)
                    Page.BATTERY_HISTORY -> Triple(Symbols.ShowChart, R.string.page_battery_history, R.string.headset_battery_history_description)
                    Page.EAR_FIT_TEST -> Triple(Symbols.Earbuds, R.string.page_ear_fit_test, R.string.headset_ear_fit_description)
                    else -> Triple(Symbols.GraphicEq, R.string.page_audio_test, R.string.headset_audio_test_description)
                }
                HeadsetNavigationRow(
                    icon = icon,
                    title = stringResource(title),
                    description = stringResource(description),
                    onClick = { onOpenPage(page) },
                )
            }
        },
    )
}

/** The scenarios row of the settings; it says what is missing when scenarios cannot run. */
@Composable
private fun ScenariosRow(onClick: () -> Unit) {
    val scenarios by ScenarioStore.scenarios.collectAsStateWithLifecycle()
    val gap = scenarioLocationGap(scenarios)
    HeadsetNavigationRow(
        icon = Symbols.AutoMode,
        title = stringResource(R.string.page_scenarios),
        description = stringResource(gap ?: R.string.settings_scenarios_detail),
        onClick = onClick,
    )
}

@Composable
private fun HeadsetSettingsNavigationCard(
    state: TlHeadsetState,
    pages: List<Page>,
    showAncCycle: Boolean,
    dialogs: HeadsetOverviewDialogState,
    onOpenPage: (Page) -> Unit,
    selectedPage: Page?,
) {
    // The touch-and-hold cycle sits right after touch controls: both set what a gesture does.
    val ancCycleRow: @Composable () -> Unit = {
        HeadsetNavigationRow(
            icon = Symbols.Autorenew,
            title = stringResource(R.string.headset_anc_cycle_title),
            description = state.ancCycle?.let { localizedAncCycle(it) }
                ?: if (state.ancCycleRawValue != null) {
                    stringResource(R.string.headset_anc_cycle_unknown)
                } else {
                    stringResource(R.string.headset_anc_cycle_select)
                },
            onClick = {
                openPageOrSheet(selectedPage, Page.ANC_CYCLE, onOpenPage) { dialogs.showAncCycleSheet = true }
            },
        )
    }
    NavigationGroupCard(
        pages.flatMap { page ->
            val row: @Composable () -> Unit = {
                when (page) {
                    Page.TOUCH -> HeadsetNavigationRow(
                        icon = Symbols.TouchApp,
                        title = stringResource(R.string.page_touch_controls),
                        description = stringResource(R.string.headset_touch_description),
                        onClick = { onOpenPage(Page.TOUCH) },
                    )
                    Page.CONNECTIONS -> HeadsetNavigationRow(
                        icon = Symbols.Devices,
                        title = stringResource(R.string.page_connections),
                        description = when (state.featureSwitches[FeatureSwitch.DUAL_CONNECTION.id]) {
                            true -> stringResource(R.string.headset_dual_connection_on)
                            false -> stringResource(R.string.headset_dual_connection_off)
                            null -> stringResource(R.string.headset_connections_description)
                        },
                        onClick = { onOpenPage(Page.CONNECTIONS) },
                    )
                    // Current state instead of a fixed explanation, like the rows above.
                    Page.FEATURES -> HeadsetNavigationRow(
                        icon = Symbols.Tune,
                        title = stringResource(R.string.page_device_features),
                        description = when (state.featureSwitches[FeatureSwitch.WEAR_DETECTION.id]) {
                            true -> stringResource(R.string.headset_wear_detection_on)
                            false -> stringResource(R.string.headset_wear_detection_off)
                            null -> stringResource(R.string.headset_features_description)
                        },
                        onClick = {
                            openPageOrSheet(selectedPage, Page.FEATURES, onOpenPage) {
                                dialogs.showDeviceFeaturesSheet = true
                            }
                        },
                    )
                    else -> HeadsetNavigationRow(
                        icon = Symbols.Info,
                        title = stringResource(R.string.page_device_info),
                        description = headsetFirmwareSummary(state)
                            ?.let { stringResource(R.string.headset_device_info_firmware, it) }
                            ?: stringResource(R.string.headset_device_info_description),
                        onClick = { onOpenPage(Page.DEVICE_INFO) },
                    )
                }
            }
            val entry = (page == selectedPage) to row
            if (page == Page.TOUCH && showAncCycle) {
                listOf(entry, (selectedPage == Page.ANC_CYCLE) to ancCycleRow)
            } else {
                listOf(entry)
            }
        },
    )
}

/** The headset firmware, the same value the original app shows. */
internal fun headsetFirmwareSummary(state: TlHeadsetState): String? = state.firmwareVersions.headsetFirmware()


@Composable
private fun localizedWmNoiseMode(mode: WmNoiseMode): String = stringResource(
    when (mode) {
        WmNoiseMode.NOISE_CANCELLATION -> R.string.anc_noise_cancellation
        WmNoiseMode.OFF -> R.string.anc_off
        WmNoiseMode.TRANSPARENCY -> R.string.anc_transparency
        WmNoiseMode.NONE -> R.string.status_unknown
    },
)
