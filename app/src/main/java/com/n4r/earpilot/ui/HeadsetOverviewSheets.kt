@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.n4r.earpilot.ui

import androidx.annotation.StringRes
import com.n4r.earpilot.protocol.AncMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.viewmodel.MainViewModel
import com.n4r.earpilot.viewmodel.PageData
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.n4r.earpilot.R
import com.n4r.earpilot.protocol.AncCycle
import com.n4r.earpilot.protocol.CustomEqProfile
import com.n4r.earpilot.protocol.EqPreset
import com.n4r.earpilot.protocol.FeatureSwitch
import com.n4r.earpilot.protocol.TlHeadsetState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AncCycleBottomSheet(
    state: TlHeadsetState,
    busy: Boolean,
    onDismiss: () -> Unit,
    onRead: () -> Unit,
    onSelect: (AncCycle) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        AncCycleContent(
            state = state,
            busy = busy,
            onRead = onRead,
            onSelect = onSelect,
            showTitle = true,
            modifier = Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        )
    }
}

/** The ANC cycle choice, in a sheet or, in list-detail, as a page beside the list. */
@Composable
internal fun AncCycleContent(
    state: TlHeadsetState,
    busy: Boolean,
    onRead: () -> Unit,
    onSelect: (AncCycle) -> Unit,
    showTitle: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (showTitle) {
                    Text(stringResource(R.string.headset_anc_cycle_title), style = MaterialTheme.typography.headlineSmall)
                }
                Text(
                    state.ancCycle?.let { localizedAncCycle(it) }
                        ?: stringResource(R.string.anc_cycle_not_read),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onRead, enabled = !busy, shapes = IconButtonDefaults.shapes()) {
                if (busy) LoadingIndicator(Modifier.size(24.dp))
                else Icon(Symbols.Refresh, stringResource(R.string.anc_cycle_read))
            }
        }
        AncCycle.entries.forEach { cycle ->
            AncCycleRow(
                cycle = cycle,
                selected = state.ancCycle == cycle,
                enabled = !busy && state.ancCycleType != null,
                onClick = { onSelect(cycle) },
            )
        }
    }
}
/** The modes of a cycle with the same icons as the noise control buttons. */
@Composable
private fun AncCycleRow(
    cycle: AncCycle,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val description = localizedAncCycle(cycle)
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { RadioButton(selected = selected, onClick = null, enabled = enabled) },
        // Icons on one line show the cycle at a glance; the names wrap freely below.
        headlineContent = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                cycle.modes.forEachIndexed { index, mode ->
                    if (index > 0) {
                        Icon(
                            Symbols.ArrowForward,
                            null,
                            Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(mode.controlIcon(), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
        },
        supportingContent = { Text(description) },
        modifier = Modifier
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description },
    )
}

/** Modes a touch-and-hold cycle switches through, in order. */
internal val AncCycle.modes: List<AncMode>
    get() = when (this) {
        AncCycle.ALL -> listOf(AncMode.NOISE_CANCELLATION, AncMode.TRANSPARENCY, AncMode.OFF)
        AncCycle.TRANSPARENCY_OFF -> listOf(AncMode.TRANSPARENCY, AncMode.OFF)
        AncCycle.NOISE_CANCELLATION_TRANSPARENCY -> listOf(AncMode.NOISE_CANCELLATION, AncMode.TRANSPARENCY)
        AncCycle.NOISE_CANCELLATION_OFF -> listOf(AncMode.NOISE_CANCELLATION, AncMode.OFF)
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EqPresetBottomSheet(
    state: TlHeadsetState,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSelect: (EqPreset) -> Unit,
    customLoading: Boolean,
    onReadCustom: () -> Unit,
    onSaveCustom: (CustomEqProfile) -> Unit,
    onDeleteCustom: (CustomEqProfile) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        EqPresetContent(
            state = state,
            busy = busy,
            onSelect = onSelect,
            customLoading = customLoading,
            onReadCustom = onReadCustom,
            onSaveCustom = onSaveCustom,
            onDeleteCustom = onDeleteCustom,
            showTitle = true,
            modifier = Modifier
                .heightIn(max = 680.dp)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        )
    }
}

/** Sound profile presets and the custom equalizer, in a sheet or as a list-detail page. */
@Composable
internal fun EqPresetContent(
    state: TlHeadsetState,
    busy: Boolean,
    onSelect: (EqPreset) -> Unit,
    customLoading: Boolean,
    onReadCustom: () -> Unit,
    onSaveCustom: (CustomEqProfile) -> Unit,
    onDeleteCustom: (CustomEqProfile) -> Unit,
    showTitle: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showTitle) {
            Text(stringResource(R.string.sound_profile), style = MaterialTheme.typography.headlineSmall)
        }
        Text(
            state.eqPreset?.localizedTitle()
                ?: state.activeCustomEq()?.name
                ?: stringResource(R.string.eq_preset_not_read),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        EqPreset.entries.forEach { preset ->
            RlmeRadioRow(
                title = preset.localizedTitle(),
                selected = state.eqPreset == preset,
                enabled = !busy && state.capabilities?.equalizer != false,
                onClick = { onSelect(preset) },
            )
        }
        if (state.capabilities?.customEqualizer == true) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            CustomEqualizerCard(
                state = state,
                busy = busy,
                loading = customLoading,
                onRead = onReadCustom,
                onSave = onSaveCustom,
                onDelete = onDeleteCustom,
            )
        }
    }
}

@Composable
internal fun ActiveTransparencySettings(
    enabled: Boolean,
    voiceEnhancement: Boolean?,
    windProtection: Boolean?,
    onVoiceEnhancementChanged: (Boolean) -> Unit,
    onWindProtectionChanged: (Boolean) -> Unit,
) {
    RlmeSegmentedGroup {
        if (voiceEnhancement != null) item {
            RlmeToggleRow(
                title = stringResource(R.string.voice_enhancement_title),
                description = stringResource(R.string.voice_enhancement_description),
                checked = voiceEnhancement,
                enabled = enabled,
                onCheckedChange = onVoiceEnhancementChanged,
                leadingContent = { Icon(Symbols.RecordVoiceOver, null, tint = MaterialTheme.colorScheme.primary) },
            )
        }
        if (windProtection != null) item {
            RlmeToggleRow(
                title = stringResource(R.string.wind_protection_title),
                description = stringResource(R.string.wind_protection_description),
                checked = windProtection,
                enabled = enabled,
                onCheckedChange = onWindProtectionChanged,
                leadingContent = { Icon(Symbols.Air, null, tint = MaterialTheme.colorScheme.primary) },
            )
        }
    }
}

@Composable
internal fun SpatialAudioRows(
    state: TlHeadsetState,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val spatialEnabled = state.featureSwitches[FeatureSwitch.SPATIAL_AUDIO.id]
    if (spatialEnabled != null) {
        RlmeToggleRow(
            title = stringResource(R.string.spatial_audio),
            description = stringResource(R.string.spatial_audio_detail),
            checked = spatialEnabled,
            enabled = !busy,
            onCheckedChange = onToggle,
            leadingContent = { Icon(Symbols.SpatialAudio, null, tint = MaterialTheme.colorScheme.primary) },
        )
    }
}

@Composable
internal fun FeatureToggleRow(
    feature: FeatureSwitch,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    RlmeToggleRow(
        title = stringResource(feature.titleRes),
        description = stringResource(feature.descriptionRes),
        checked = checked,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
        leadingContent = { Icon(Symbols.HighQuality, null, tint = MaterialTheme.colorScheme.primary) },
    )
}

/** User-facing name of a headset feature; the enum itself carries no display text. */
@get:StringRes
internal val FeatureSwitch.titleRes: Int
    get() = when (this) {
        FeatureSwitch.PARTY_MODE -> R.string.feature_party_title
        FeatureSwitch.GAME_MODE -> R.string.feature_game_title
        FeatureSwitch.WEAR_DETECTION -> R.string.feature_wear_title
        FeatureSwitch.POWER_SAVING -> R.string.feature_power_saving_title
        FeatureSwitch.PERSONALIZED_HEARING -> R.string.feature_personal_hearing_title
        FeatureSwitch.AUTO_ANSWER -> R.string.feature_auto_answer_title
        FeatureSwitch.DUAL_CONNECTION -> R.string.feature_dual_connection_title
        FeatureSwitch.AI_MIC_STATE -> R.string.feature_ai_mic_title
        FeatureSwitch.HI_RES_AUDIO -> R.string.hi_res_audio
        FeatureSwitch.ENHANCE_VOICE -> R.string.feature_enhance_voice_title
        FeatureSwitch.ANTI_WIND_NOISE -> R.string.feature_anti_wind_title
        FeatureSwitch.PERSONALIZED_NOISE -> R.string.feature_personalized_noise_title
        FeatureSwitch.DYNAMIC_BASS -> R.string.feature_dynamic_bass_title
        FeatureSwitch.SPATIAL_AUDIO -> R.string.feature_spatial_audio_title
        FeatureSwitch.VIRTUAL_BASS -> R.string.feature_virtual_bass_title
        FeatureSwitch.FIND_PHONE -> R.string.feature_find_phone_title
    }

@get:StringRes
internal val FeatureSwitch.descriptionRes: Int
    get() = when (this) {
        FeatureSwitch.PARTY_MODE -> R.string.feature_party_description
        FeatureSwitch.GAME_MODE -> R.string.feature_game_description
        FeatureSwitch.WEAR_DETECTION -> R.string.feature_wear_description
        FeatureSwitch.POWER_SAVING -> R.string.feature_power_saving_description
        FeatureSwitch.PERSONALIZED_HEARING -> R.string.feature_personal_hearing_description
        FeatureSwitch.AUTO_ANSWER -> R.string.feature_auto_answer_description
        FeatureSwitch.DUAL_CONNECTION -> R.string.feature_dual_connection_description
        FeatureSwitch.AI_MIC_STATE -> R.string.feature_ai_mic_description
        FeatureSwitch.HI_RES_AUDIO -> R.string.hi_res_audio_detail
        FeatureSwitch.ENHANCE_VOICE -> R.string.feature_enhance_voice_description
        FeatureSwitch.ANTI_WIND_NOISE -> R.string.feature_anti_wind_description
        FeatureSwitch.PERSONALIZED_NOISE -> R.string.feature_personalized_noise_description
        FeatureSwitch.DYNAMIC_BASS -> R.string.feature_dynamic_bass_description
        FeatureSwitch.SPATIAL_AUDIO -> R.string.feature_spatial_audio_description
        FeatureSwitch.VIRTUAL_BASS -> R.string.feature_virtual_bass_description
        FeatureSwitch.FIND_PHONE -> R.string.feature_find_phone_description
    }

@Composable
internal fun EqPreset.localizedTitle(): String = when (this) {
    EqPreset.NATURE_BALANCE -> stringResource(R.string.eq_natural_balance)
    EqPreset.BASS_BOOST -> stringResource(R.string.eq_bass_boost)
    EqPreset.CLEAR_VOCALS -> stringResource(R.string.eq_clear_vocals)
    EqPreset.CLEAR_BASS -> stringResource(R.string.eq_clear_bass)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PersonalizedNoiseModeSheet(
    state: TlHeadsetState,
    busy: Boolean,
    onDismiss: () -> Unit,
    onUseSavedProfile: () -> Unit,
    onStartCalibration: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.personalized_anc_sheet_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                stringResource(R.string.personalized_anc_sheet_text),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Card(
                onClick = onUseSavedProfile,
                enabled = !busy && state.personalizedNoiseProfileExists == true,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(stringResource(R.string.personalized_anc_use_saved), style = MaterialTheme.typography.bodyLargeEmphasized) },
                    supportingContent = {
                        Text(
                            when (state.personalizedNoiseProfileExists) {
                                true -> stringResource(R.string.personalized_anc_profile_found)
                                false -> stringResource(R.string.personalized_anc_profile_missing)
                                null -> stringResource(
                                    if (busy) R.string.personalized_anc_profile_checking
                                    else R.string.personalized_anc_profile_unchecked,
                                )
                            },
                        )
                    },
                    leadingContent = { Icon(Symbols.CheckCircle, null, tint = MaterialTheme.colorScheme.primary) },
                    trailingContent = { Icon(Symbols.ChevronRight, null) },
                )
            }
            Card(
                onClick = onStartCalibration,
                enabled = !busy,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                shape = MaterialTheme.shapes.extraLarge,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(stringResource(R.string.personalized_anc_calibrate), style = MaterialTheme.typography.bodyLargeEmphasized) },
                    supportingContent = { Text(stringResource(R.string.personalized_anc_calibrate_text)) },
                    leadingContent = { Icon(Symbols.Tune, null, tint = MaterialTheme.colorScheme.onSecondaryContainer) },
                    trailingContent = { Icon(Symbols.ChevronRight, null) },
                )
            }
        }
    }
}

@Composable
internal fun FeatureChangeDialog(
    feature: FeatureSwitch,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Symbols.Tune, null) },
        title = {
            Text(
                stringResource(
                    if (enabled) R.string.feature_enable_title else R.string.feature_disable_title,
                    localizedOverviewFeatureTitle(feature),
                ),
            )
        },
        text = {
            Text(
                stringResource(
                    R.string.feature_change_text,
                    localizedOverviewFeatureDescription(feature),
                ),
            )
        },
        confirmButton = {
            Button(onClick = onConfirm, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(if (enabled) R.string.action_enable else R.string.action_disable))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) } },
    )
}


/** List-detail page for the sound profile: the content of [EqPresetBottomSheet]. */
@Composable
internal fun SoundProfilePage(vm: MainViewModel) {
    val state by vm.tlState.collectAsStateWithLifecycle()
    val busy by vm.commandBusy.collectAsStateWithLifecycle()
    EqPresetContent(
        state = state,
        busy = busy,
        onSelect = vm::setEqPreset,
        customLoading = rememberPageLoad(
            vm,
            PageData.CUSTOM_EQ,
            state.capabilities?.customEqualizer == true && !state.customEqQueried,
        ),
        onReadCustom = vm::requestCustomEqualizers,
        onSaveCustom = vm::saveCustomEqualizer,
        onDeleteCustom = vm::deleteCustomEqualizer,
        showTitle = false,
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
    )
}

/** List-detail page for the ANC cycle: the content of [AncCycleBottomSheet]. */
@Composable
internal fun AncCyclePage(vm: MainViewModel) {
    val state by vm.tlState.collectAsStateWithLifecycle()
    val busy by vm.commandBusy.collectAsStateWithLifecycle()
    AncCycleContent(
        state = state,
        busy = busy,
        onRead = vm::requestNoiseControl,
        onSelect = vm::setAncCycle,
        showTitle = false,
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
    )
}
