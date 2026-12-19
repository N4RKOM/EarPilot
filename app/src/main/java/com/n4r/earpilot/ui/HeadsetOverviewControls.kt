package com.n4r.earpilot.ui

import com.n4r.earpilot.viewmodel.PageData
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.Dp
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.n4r.earpilot.R
import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.AncCycle
import com.n4r.earpilot.protocol.AncStrength
import com.n4r.earpilot.protocol.FeatureSwitch
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.PersonalizedNoiseAction
import com.n4r.earpilot.transport.*
import com.n4r.earpilot.viewmodel.MainViewModel

@Composable
internal fun localizedAncCycle(cycle: AncCycle): String = stringResource(
    when (cycle) {
        AncCycle.ALL -> R.string.headset_anc_cycle_all
        AncCycle.TRANSPARENCY_OFF -> R.string.headset_anc_cycle_transparency_off
        AncCycle.NOISE_CANCELLATION_TRANSPARENCY -> R.string.headset_anc_cycle_anc_transparency
        AncCycle.NOISE_CANCELLATION_OFF -> R.string.headset_anc_cycle_anc_off
    },
)

@Composable
internal fun HeadsetOverviewDialogs(
    vm: MainViewModel,
    state: TlHeadsetState,
    busy: Boolean,
    dialogs: HeadsetOverviewDialogState,
) {
    dialogs.pendingProtocolConfirmation?.let { selectedFamily ->
        ProtocolConfirmationDialog(
            family = selectedFamily,
            onDismiss = { dialogs.pendingProtocolConfirmation = null },
            onConfirm = {
                dialogs.pendingProtocolConfirmation = null
                when (selectedFamily) {
                    ProtocolFamily.TL_OPPO_V1 -> vm.confirmAndProbeTl()
                    ProtocolFamily.WM_SIMPLE_SPP -> vm.confirmAndAuthenticateWm()
                    else -> Unit
                }
            },
        )
    }
    if (dialogs.showAncCycleSheet) {
        AncCycleBottomSheet(
            state = state,
            busy = busy,
            onDismiss = { dialogs.showAncCycleSheet = false },
            onRead = vm::requestNoiseControl,
            onSelect = { cycle ->
                dialogs.showAncCycleSheet = false
                vm.setAncCycle(cycle)
            },
        )
    }
    if (dialogs.showEqPresetSheet) {
        EqPresetBottomSheet(
            state = state,
            busy = busy,
            onDismiss = { dialogs.showEqPresetSheet = false },
            onSelect = { preset ->
                dialogs.showEqPresetSheet = false
                vm.setEqPreset(preset)
            },
            customLoading = rememberPageLoad(
                vm,
                PageData.CUSTOM_EQ,
                state.capabilities?.customEqualizer == true && !state.customEqQueried,
            ),
            onReadCustom = vm::requestCustomEqualizers,
            onSaveCustom = vm::saveCustomEqualizer,
            onDeleteCustom = vm::deleteCustomEqualizer,
        )
    }
    if (dialogs.showDeviceFeaturesSheet) {
        DeviceFeaturesBottomSheet(
            features = headsetPagePresentation(state).visibleFeatures,
            busy = busy,
            loading = rememberPageLoad(vm, PageData.FEATURE_SWITCHES, state.featureSwitches.isEmpty()),
            onDismiss = { dialogs.showDeviceFeaturesSheet = false },
            onChange = { feature, enabled ->
                dialogs.pendingDeviceFeatureChange = feature to enabled
            },
        )
    }
    dialogs.pendingDeviceFeatureChange?.let { (feature, enabled) ->
        FeatureChangeDialog(
            feature = feature,
            enabled = enabled,
            onDismiss = { dialogs.pendingDeviceFeatureChange = null },
            onConfirm = {
                dialogs.pendingDeviceFeatureChange = null
                vm.setFeatureSwitch(feature, enabled)
            },
        )
    }
    dialogs.pendingWindProtection?.let { enabled ->
        AlertDialog(
            onDismissRequest = { dialogs.pendingWindProtection = null },
            icon = { Icon(Symbols.Air, null) },
            title = {
                Text(
                    stringResource(
                        if (enabled) R.string.wind_protection_enable_title
                        else R.string.wind_protection_disable_title,
                    ),
                )
            },
            text = { Text(stringResource(R.string.wind_protection_dialog_text)) },
            confirmButton = {
                Button(onClick = {
                    dialogs.pendingWindProtection = null
                    vm.setFeatureSwitch(FeatureSwitch.ANTI_WIND_NOISE, enabled)
                },
                    shapes = ButtonDefaults.shapes(),) { Text(stringResource(R.string.action_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { dialogs.pendingWindProtection = null }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
    dialogs.pendingSoundFeatureChange?.let { (feature, enabled) ->
        FeatureChangeDialog(
            feature = feature,
            enabled = enabled,
            onDismiss = { dialogs.pendingSoundFeatureChange = null },
            onConfirm = {
                dialogs.pendingSoundFeatureChange = null
                vm.setFeatureSwitch(feature, enabled)
            },
        )
    }
    if (dialogs.showPersonalizedNoiseSheet) {
        PersonalizedNoiseModeSheet(
            state = state,
            busy = busy,
            onDismiss = { dialogs.showPersonalizedNoiseSheet = false },
            onUseSavedProfile = {
                dialogs.showPersonalizedNoiseSheet = false
                vm.setPersonalizedNoise(PersonalizedNoiseAction.APPLY_EXISTING)
            },
            onStartCalibration = {
                dialogs.showPersonalizedNoiseSheet = false
                vm.setPersonalizedNoise(PersonalizedNoiseAction.START_TEST)
            },
        )
    }
}
@Composable
internal fun NoiseControlSelector(
    selectedMode: AncMode?,
    enabled: Boolean,
    onSelect: (AncMode) -> Unit,
    compactLayout: Boolean,
) {
    val largeText = LocalDensity.current.fontScale >= 1.2f
    Column(verticalArrangement = Arrangement.spacedBy(if (compactLayout) 8.dp else 12.dp)) {
        Text(
            stringResource(R.string.section_noise_control),
            style = MaterialTheme.typography.titleLargeEmphasized,
        )
        if (largeText) {
            Column(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AncMode.entries.forEach { mode ->
                    val selected = mode == selectedMode
                    val modeTitle = mode.controlTitle()
                    val colors = ancControlColors(selected)
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = colors.container,
                        contentColor = colors.content,
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = selected,
                                // No ripple: the colour and shape change already confirm the tap.
                                interactionSource = null,
                                indication = null,
                                enabled = enabled,
                                role = Role.RadioButton,
                                onClick = { onSelect(mode) },
                            ),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(mode.controlIcon(), contentDescription = null)
                            Text(
                                modeTitle,
                                style = if (selected) MaterialTheme.typography.titleMediumEmphasized else MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                }
            }
        } else Row(
            // M3 Expressive connected button group: one capsule, 2dp seams, the checked
            // segment morphs to a full pill.
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        ) {
            val modes = AncMode.entries
            modes.forEachIndexed { index, mode ->
                val selected = mode == selectedMode
                val modeTitle = mode.controlTitle()
                // The label sits under its button, outside the capsule.
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compactLayout) 4.dp else 8.dp),
                ) {
                    ToggleButton(
                        checked = selected,
                        onCheckedChange = { onSelect(mode) },
                        enabled = enabled,
                        shapes = when (index) {
                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                            modes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (compactLayout) 56.dp else 72.dp)
                            .semantics {
                                role = Role.RadioButton
                                contentDescription = modeTitle
                            },
                    ) {
                        Icon(mode.controlIcon(), contentDescription = null)
                    }
                    Text(
                        text = modeTitle,
                        style = if (selected) MaterialTheme.typography.labelMediumEmphasized else MaterialTheme.typography.labelMedium,
                        maxLines = 2,
                        textAlign = TextAlign.Center,
                        // The button already announces the title.
                        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
                    )
                }
            }
        }
    }
}

@Composable
internal fun ActiveAncSettings(
    state: TlHeadsetState,
    enabled: Boolean,
    onStrengthSelected: (AncStrength) -> Unit,
    onPersonalizedNoiseChanged: (Boolean) -> Unit,
) {
    val showPersonalizedNoise = state.capabilities?.personalizedNoiseCalibration == true ||
        state.featureSwitches.containsKey(FeatureSwitch.PERSONALIZED_NOISE.id)
    val personalizedNoiseEnabled = state.featureSwitches[FeatureSwitch.PERSONALIZED_NOISE.id] == true ||
        state.personalizedNoiseCalibrating
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.anc_strength_title), style = MaterialTheme.typography.titleMedium)
                AncStrengthSelector(
                    selected = state.ancStrength,
                    enabled = enabled,
                    onSelect = onStrengthSelected,
                )
                state.ancStrength?.let { strength ->
                    val description = localizedAncStrengthDescription(strength)
                    Text(
                        state.ancSmartLevel?.let { level ->
                            stringResource(R.string.anc_strength_smart_current, description, localizedAncStrengthTitle(level))
                        } ?: description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (showPersonalizedNoise) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                RlmeToggleRow(
                    title = stringResource(R.string.personalized_anc_title),
                    description = when {
                        state.personalizedNoiseCalibrating -> stringResource(R.string.personalized_anc_calibrating)
                        personalizedNoiseEnabled -> stringResource(R.string.personalized_anc_enabled)
                        state.personalizedNoiseCalibrationResult != null ->
                            localizedPersonalizedNoiseResult(state.personalizedNoiseCalibrationResult)
                        state.personalizedNoiseProfileExists == true -> stringResource(R.string.personalized_anc_profile_available)
                        else -> stringResource(R.string.personalized_anc_description)
                    },
                    checked = personalizedNoiseEnabled,
                    enabled = enabled,
                    onCheckedChange = onPersonalizedNoiseChanged,
                    leadingContent = { Icon(Symbols.Person, null, tint = MaterialTheme.colorScheme.primary) },
                )
            }
        }
    }
}

/**
 * Noise cancellation strength as level tiles: each fixed level shows how strong it is with
 * filled bars, Smart shows its own symbol. The checked tile morphs from a pill to a rounded
 * square, like the mode buttons above it. With large text the tiles wrap two to a row.
 */
@Composable
private fun AncStrengthSelector(
    selected: AncStrength?,
    enabled: Boolean,
    onSelect: (AncStrength) -> Unit,
) {
    val perRow = if (LocalDensity.current.fontScale >= 1.2f) 2 else AncStrength.entries.size
    Column(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AncStrength.entries.chunked(perRow).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { strength ->
                    val checked = strength == selected
                    val title = localizedAncStrengthTitle(strength)
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ToggleButton(
                            checked = checked,
                            onCheckedChange = { onSelect(strength) },
                            enabled = enabled,
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .semantics {
                                    role = Role.RadioButton
                                    contentDescription = title
                                },
                        ) {
                            when (val level = strength.level) {
                                null -> Icon(Symbols.AutoAwesome, contentDescription = null)
                                else -> StrengthLevelBars(level)
                            }
                        }
                        Text(
                            text = title,
                            style = if (checked) MaterialTheme.typography.labelMediumEmphasized else MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.sp),
                            textAlign = TextAlign.Center,
                            // The button already announces the title.
                            modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
                        )
                    }
                }
            }
        }
    }
}

/** How many of the three bars a fixed strength fills; null for Smart, which adapts. */
private val AncStrength.level: Int?
    get() = when (this) {
        AncStrength.MILD -> 1
        AncStrength.MODERATE -> 2
        AncStrength.MAX -> 3
        AncStrength.SMART -> null
    }

private val STRENGTH_BAR_HEIGHTS = listOf(8.dp, 13.dp, 18.dp)

@Composable
private fun StrengthLevelBars(level: Int) {
    val color = LocalContentColor.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        STRENGTH_BAR_HEIGHTS.forEachIndexed { index, height ->
            Box(
                Modifier
                    .size(width = 5.dp, height = height)
                    .background(
                        color = if (index < level) color else color.copy(alpha = 0.3f),
                        shape = RoundedCornerShape(50),
                    ),
            )
        }
    }
}

private data class AncControlColors(val container: Color, val content: Color)

@Composable
private fun ancControlColors(selected: Boolean): AncControlColors {
    val spec = spring<Color>(stiffness = Spring.StiffnessMediumLow)
    val container by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        animationSpec = spec,
        label = "ANC container",
    )
    val content by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = spec,
        label = "ANC content",
    )
    return AncControlColors(container, content)
}

@Composable
internal fun AncMode.controlIcon(): ImageVector = when (this) {
    AncMode.NOISE_CANCELLATION -> Symbols.GraphicEq
    AncMode.OFF -> Symbols.PowerSettingsNew
    AncMode.TRANSPARENCY -> Symbols.Hearing
}

@Composable
internal fun AncMode.controlTitle(): String = when (this) {
    AncMode.NOISE_CANCELLATION -> stringResource(R.string.anc_noise_cancellation)
    AncMode.OFF -> stringResource(R.string.anc_off)
    AncMode.TRANSPARENCY -> stringResource(R.string.anc_transparency)
}

@Composable
internal fun HeadsetNavigationRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    description: String,
    onClick: () -> Unit,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(title, style = MaterialTheme.typography.bodyLargeEmphasized) },
        supportingContent = { Text(description) },
        leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Icon(Symbols.ChevronRight, null) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
internal fun SoundProfileRow(state: TlHeadsetState, enabled: Boolean, onClick: () -> Unit) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(stringResource(R.string.sound_profile), style = MaterialTheme.typography.bodyLargeEmphasized) },
        supportingContent = {
            Text(
                state.eqPreset?.localizedTitle()
                    ?: state.activeCustomEq()?.name
                    ?: stringResource(
                        if (state.eqPresetRawValue != null) R.string.sound_profile_unknown
                        else R.string.sound_profile_select,
                    ),
            )
        },
        leadingContent = { Icon(Symbols.Equalizer, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Icon(Symbols.ChevronRight, null) },
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
    )
}

@Composable
internal fun PersonalHearingRow(state: TlHeadsetState, onClick: () -> Unit) {
    HeadsetNavigationRow(
        icon = Symbols.Hearing,
        title = stringResource(R.string.personal_hearing),
        description = when (state.featureSwitches[FeatureSwitch.PERSONALIZED_HEARING.id]) {
            true -> stringResource(R.string.personal_hearing_enabled)
            false -> stringResource(R.string.personal_hearing_disabled)
            null -> stringResource(R.string.personal_hearing_summary)
        },
        onClick = onClick,
    )
}
