package com.n4r.earpilot.ui

import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItem
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.n4r.earpilot.R
import com.n4r.earpilot.protocol.CustomEqProfile
import com.n4r.earpilot.protocol.TlHeadsetState

@Composable
internal fun CustomEqualizerCard(
    state: TlHeadsetState,
    busy: Boolean,
    loading: Boolean,
    onRead: () -> Unit,
    onSave: (CustomEqProfile) -> Unit,
    onDelete: (CustomEqProfile) -> Unit,
) {
    var editorProfile by remember { mutableStateOf<CustomEqProfile?>(null) }
    var pendingDelete by remember { mutableStateOf<CustomEqProfile?>(null) }
    val newProfileName = stringResource(
        R.string.eq_default_profile,
        customEqNextProfileIndex(state.customEqProfiles),
    )

    CustomEqualizerCardContent(
        state = state,
        busy = busy,
        loading = loading,
        onRead = onRead,
        onEdit = { editorProfile = it },
        onSelect = { onSave(it.copy(selected = true)) },
        onDeleteRequest = { pendingDelete = it },
        onAdd = {
            editorProfile = newCustomEqProfile(newProfileName)
        },
    )
    CustomEqualizerDialogs(
        editorProfile = editorProfile,
        pendingDelete = pendingDelete,
        onEditorDismiss = { editorProfile = null },
        onSave = { profile ->
            editorProfile = null
            onSave(profile)
        },
        onDeleteDismiss = { pendingDelete = null },
        onDelete = { profile ->
            pendingDelete = null
            onDelete(profile)
        },
    )
}

@Composable
private fun CustomEqualizerCardContent(
    state: TlHeadsetState,
    busy: Boolean,
    loading: Boolean,
    onRead: () -> Unit,
    onEdit: (CustomEqProfile) -> Unit,
    onSelect: (CustomEqProfile) -> Unit,
    onDeleteRequest: (CustomEqProfile) -> Unit,
    onAdd: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        CustomEqualizerHeader(busy = busy, onRead = onRead)
        CustomEqProfilesContent(
            activeEqId = state.activeCustomEq()?.eqId,
            loading = loading,
            queried = state.customEqQueried,
            profiles = state.customEqProfiles,
            busy = busy,
            onEdit = onEdit,
            onSelect = onSelect,
            onDeleteRequest = onDeleteRequest,
        )
        AddCustomEqProfileButton(
            enabled = customEqCreateEnabled(
                busy = busy,
                queried = state.customEqQueried,
                profileCount = state.customEqProfiles.size,
            ),
            onClick = onAdd,
        )
    }
}

@Composable
private fun CustomEqualizerHeader(
    busy: Boolean,
    onRead: () -> Unit,
) {
    Row(Modifier.padding(start = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.eq_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.eq_range),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onRead, enabled = !busy, shapes = IconButtonDefaults.shapes()) {
            Icon(Symbols.Refresh, stringResource(R.string.eq_refresh))
        }
    }
}

@Composable
private fun CustomEqProfilesContent(
    activeEqId: Int?,
    loading: Boolean,
    queried: Boolean,
    profiles: List<CustomEqProfile>,
    busy: Boolean,
    onEdit: (CustomEqProfile) -> Unit,
    onSelect: (CustomEqProfile) -> Unit,
    onDeleteRequest: (CustomEqProfile) -> Unit,
) {
    when {
        loading -> LoadingRow(Modifier.padding(horizontal = 16.dp))
        !queried -> Text(
            stringResource(R.string.eq_read_profiles),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        profiles.isEmpty() -> Text(
            stringResource(R.string.eq_empty),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        else -> profiles.forEach { profile ->
            CustomEqProfileItem(
                profile = profile,
                active = profile.eqId == activeEqId,
                busy = busy,
                onEdit = { onEdit(profile) },
                onSelect = { onSelect(profile) },
                onDeleteRequest = { onDeleteRequest(profile) },
            )
        }
    }
}

@Composable
private fun CustomEqProfileItem(
    profile: CustomEqProfile,
    active: Boolean,
    busy: Boolean,
    onEdit: () -> Unit,
    onSelect: () -> Unit,
    onDeleteRequest: () -> Unit,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { RadioButton(selected = active, onClick = null, enabled = !busy) },
        headlineContent = { Text(profile.name) },
        supportingContent = { Text(profile.gains.joinToString(" · ") { formatEqGain(it) }) },
        trailingContent = {
            Row {
                IconButton(onClick = onEdit, enabled = !busy, shapes = IconButtonDefaults.shapes()) {
                    Icon(Symbols.Edit, stringResource(R.string.eq_edit))
                }
                IconButton(onClick = onDeleteRequest, enabled = !busy, shapes = IconButtonDefaults.shapes()) {
                    Icon(Symbols.DeleteOutline, stringResource(R.string.action_delete))
                }
            }
        },
        modifier = Modifier.selectable(selected = active, enabled = !busy && !active, role = Role.RadioButton, onClick = onSelect),
    )
}

@Composable
private fun AddCustomEqProfileButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Symbols.Add, null, tint = MaterialTheme.colorScheme.primary) },
        headlineContent = {
            Text(
                stringResource(R.string.eq_add_profile),
                color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLargeEmphasized,
            )
        },
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
    )
}

/**
 * The active custom profile, if any. As in the original app a preset reported by the headset
 * wins: it answers with a value outside the presets while a custom profile is in use, and
 * the stored "selected" flag of a custom profile can lag behind a preset change.
 */
internal fun TlHeadsetState.activeCustomEq(): CustomEqProfile? =
    if (eqPreset != null) null else customEqProfiles.firstOrNull { it.selected }

internal fun customEqCreateEnabled(
    busy: Boolean,
    queried: Boolean,
    profileCount: Int,
): Boolean = !busy && queried && profileCount < 3

internal fun newCustomEqProfile(name: String): CustomEqProfile {
    return CustomEqProfile(
        selected = true,
        minValue = CustomEqProfile.DEFAULT_MIN,
        maxValue = CustomEqProfile.DEFAULT_MAX,
        eqId = 0,
        name = name,
        frequencies = CustomEqProfile.DEFAULT_FREQUENCIES,
        gains = List(CustomEqProfile.DEFAULT_FREQUENCIES.size) { 0 },
    )
}

internal fun customEqNextProfileIndex(profiles: List<CustomEqProfile>): Int =
    (1..3).firstOrNull { candidate ->
        profiles.none { it.name.endsWith(candidate.toString()) }
    } ?: (profiles.size + 1)

@Composable
private fun CustomEqualizerDialogs(
    editorProfile: CustomEqProfile?,
    pendingDelete: CustomEqProfile?,
    onEditorDismiss: () -> Unit,
    onSave: (CustomEqProfile) -> Unit,
    onDeleteDismiss: () -> Unit,
    onDelete: (CustomEqProfile) -> Unit,
) {
    editorProfile?.let { profile ->
        CustomEqEditorDialog(
            profile = profile,
            onDismiss = onEditorDismiss,
            onSave = onSave,
        )
    }
    pendingDelete?.let { profile ->
        DeleteCustomEqProfileDialog(
            profile = profile,
            onDismiss = onDeleteDismiss,
            onDelete = { onDelete(profile) },
        )
    }
}

@Composable
private fun DeleteCustomEqProfileDialog(
    profile: CustomEqProfile,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Symbols.Delete, null) },
        title = { Text(stringResource(R.string.eq_delete_title, profile.name)) },
        text = { Text(stringResource(R.string.eq_delete_text)) },
        confirmButton = {
            Button(onClick = onDelete, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_delete)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun CustomEqEditorDialog(
    profile: CustomEqProfile,
    onDismiss: () -> Unit,
    onSave: (CustomEqProfile) -> Unit,
) {
    var name by remember(profile) { mutableStateOf(profile.name) }
    val gains = remember(profile) { mutableStateListOf(*profile.gains.toTypedArray()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.eq_editor_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(30) },
                    label = { Text(stringResource(R.string.hearing_profile_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    profile.frequencies.forEachIndexed { index, frequency ->
                        EqBandSlider(
                            value = gains[index],
                            min = profile.minValue,
                            max = profile.maxValue,
                            frequencyLabel = localizedEqFrequency(frequency),
                            onValueChange = { gains[index] = it },
                        )
                    }
                }
                TextButton(
                    onClick = { gains.indices.forEach { gains[it] = 0.coerceIn(profile.minValue, profile.maxValue) } },
                    enabled = gains.any { it != 0 },
                    modifier = Modifier.align(Alignment.End),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Icon(Symbols.RestartAlt, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.eq_reset_flat))
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(profile.copy(name = name.trim(), selected = true, gains = gains.toList())) },
                enabled = name.isNotBlank(),
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.eq_save_select)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun localizedEqFrequency(value: Int): String = when {
    value >= 1_000 && value % 1_000 == 0 -> stringResource(R.string.eq_frequency_khz, value / 1_000)
    value >= 1_000 -> stringResource(R.string.eq_frequency_khz_decimal, value / 1_000f)
    else -> stringResource(R.string.eq_frequency_hz, value)
}

