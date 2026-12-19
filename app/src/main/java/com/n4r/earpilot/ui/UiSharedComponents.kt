@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.n4r.earpilot.ui

import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.AnimatedContentTransitionScope
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.n4r.earpilot.R
import com.n4r.earpilot.viewmodel.MainViewModel
import com.n4r.earpilot.viewmodel.PageData
import com.n4r.earpilot.transport.*
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun OpenBluetoothSettingsButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    FilledTonalButton(
        onClick = {
            context.startActivity(
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        },
        modifier = modifier,
        shapes = ButtonDefaults.shapes(shape = MaterialTheme.shapes.extraLarge),
    ) {
        Icon(Symbols.SettingsBluetooth, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.action_open_bluetooth_settings))
    }
}

/** Formats a positive [timestamp]; callers show their own text for a missing one. */
internal fun formatLocalDateTime(timestamp: Long): String {
    val value = LocalDateTime.ofInstant(Instant.ofEpochMilli(timestamp), ZoneId.systemDefault())
    return value.format(DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", Locale.getDefault()))
}


@Composable
internal fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * A single accessibility node for a labelled switch row.
 *
 * The row owns the toggle action; the visual [Switch] deliberately has no click handler so
 * TalkBack does not expose a second, unnamed focus target.
 */
@Composable
internal fun RlmeToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingContent: (@Composable () -> Unit)? = null,
) {
    val usesStackedSwitch = LocalDensity.current.fontScale >= 1.6f
    ListItem(
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
            disabledHeadlineColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        headlineContent = { Text(title) },
        supportingContent = {
            if (usesStackedSwitch) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(description)
                    Switch(
                        checked = checked,
                        enabled = enabled,
                        onCheckedChange = null,
                        modifier = Modifier.align(Alignment.End),
                    )
                }
            } else {
                Text(description)
            }
        },
        leadingContent = leadingContent,
        trailingContent = if (usesStackedSwitch) null else {
            {
                Switch(
                    checked = checked,
                    enabled = enabled,
                    onCheckedChange = null,
                )
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
    )
}

/** A labelled, single-focus radio row that remains readable with large system text. */
@Composable
internal fun RlmeRadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
    status: String? = null,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(title) },
        supportingContent = if (description != null || status != null) {
            {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (description != null) Text(description)
                    if (status != null) {
                        Text(
                            status,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        } else null,
        leadingContent = {
            RadioButton(
                selected = selected,
                enabled = enabled,
                onClick = null,
            )
        },
        modifier = modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            ),
    )
}

@Composable
internal fun TransportState.label() = when (this) {
    TransportState.Disconnected -> stringResource(R.string.devices_status_disconnected)
    is TransportState.BluetoothOff -> stringResource(R.string.devices_bluetooth_off)
    is TransportState.Connecting -> stringResource(R.string.transport_connecting_to, address)
    is TransportState.Reconnecting -> stringResource(R.string.transport_reconnecting_attempt, attempt)
    is TransportState.Connected -> stringResource(R.string.transport_connected_to, address)
    is TransportState.Ready -> stringResource(R.string.transport_ready, address)
    is TransportState.Error -> stringResource(R.string.headset_status_error)
}

/**
 * A rising level slides in from below and a falling one from above, so the direction of
 * the change is visible; the first known value just fades in.
 */
internal fun AnimatedContentTransitionScope<Int?>.levelTransition(): ContentTransform {
    val from = initialState
    val to = targetState
    if (from == null || to == null || from == to) return fadeIn() togetherWith fadeOut()
    val direction = if (to > from) 1 else -1
    return (slideInVertically { it * direction } + fadeIn()) togetherWith
        (slideOutVertically { -it * direction } + fadeOut()) using SizeTransform(clip = false)
}

/** The standard content card, the same as on the headset page. */
@Composable
internal fun RlmeCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        content = content,
    )
}

/**
 * Colours for a row whose content is inactive but still tappable (a paused scenario): the M3
 * disabled treatment, onSurface at 38%, instead of fading the whole row with alpha.
 */
@Composable
internal fun inactiveListItemColors(containerColor: Color = Color.Transparent): ListItemColors {
    val inactive = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    return ListItemDefaults.colors(
        containerColor = containerColor,
        contentColor = inactive,
        leadingContentColor = inactive,
        trailingContentColor = inactive,
        overlineContentColor = inactive,
        supportingContentColor = inactive,
    )
}

/** Collects the rows of a [RlmeSegmentedGroup]; a row may be added conditionally. */
internal class SegmentedGroupScope {
    val rows = mutableListOf<Pair<Boolean, @Composable () -> Unit>>()

    /** [selected] marks the row whose page is open beside the list (list-detail). */
    fun item(selected: Boolean = false, content: @Composable () -> Unit) {
        rows += selected to content
    }
}

/**
 * An M3 Expressive segmented list: every row sits in its own container, [ListItemDefaults.SegmentedGap]
 * apart, with large outer corners on the group and small inner ones, instead of one card with dividers.
 */
@Composable
internal fun RlmeSegmentedGroup(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    content: SegmentedGroupScope.() -> Unit,
) {
    val rows = SegmentedGroupScope().apply(content).rows
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        rows.forEachIndexed { index, (selected, row) ->
            RlmeSegment(
                index,
                rows.size,
                containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else containerColor,
            ) { row() }
        }
    }
}

/**
 * One row of a segmented list, for lists that cannot use [RlmeSegmentedGroup] (lazy lists):
 * the caller spaces segments [ListItemDefaults.SegmentedGap] apart.
 */
@Composable
internal fun RlmeSegment(
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = ListItemDefaults.segmentedShapes(index, count).shape,
        color = containerColor,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

/**
 * Reads [data] once when a page opens, if [needed]. Returns true while it is loading, so
 * the page shows a placeholder instead of asking the user to press "Read". The top bar
 * refresh re-reads everything later.
 */
@Composable
internal fun rememberPageLoad(vm: MainViewModel, data: PageData, needed: Boolean): Boolean {
    var loading by remember { mutableStateOf(needed) }
    // Keyed on [needed] too: a feature switched on later loads its data then. A failed load
    // leaves [needed] unchanged, so it is not retried in a loop.
    LaunchedEffect(data, needed) {
        if (needed) {
            loading = true
            vm.loadQuietly(data).join()
        }
        loading = false
    }
    return loading && needed
}

@Composable
internal fun LoadingRow(modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LoadingIndicator(Modifier.size(24.dp))
        Text(stringResource(R.string.state_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
