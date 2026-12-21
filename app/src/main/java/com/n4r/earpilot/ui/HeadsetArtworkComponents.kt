@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.n4r.earpilot.ui

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import java.time.format.DateTimeFormatter
import java.time.ZoneId
import java.time.LocalDate
import java.time.Instant
import com.n4r.earpilot.companion.batteryRingTone
import com.n4r.earpilot.companion.BatteryRingTone
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.protocol.EarbudPlacement
import com.n4r.earpilot.protocol.BatteryState
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.transport.*
import com.n4r.earpilot.artwork.HeadsetArtwork
import com.n4r.earpilot.artwork.HeadsetArtworkCatalog
import com.n4r.earpilot.artwork.ArtworkFraming
import com.n4r.earpilot.artwork.HeadsetArtworkBitmapDecoder
import com.n4r.earpilot.artwork.HeadsetImageSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun rememberHeadsetArtwork(deviceName: String?): HeadsetArtwork? {
    val context = LocalContext.current
    val revision by HeadsetArtworkCatalog.revision.collectAsStateWithLifecycle()
    return remember(context, deviceName, revision) {
        HeadsetArtworkCatalog.forDevice(context, deviceName)
    }
}

@Composable
internal fun HeadsetArtworkImage(
    source: HeadsetImageSource,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    framing: ArtworkFraming = ArtworkFraming.CONTENT,
) {
    val resources = LocalResources.current
    val cachedFile = remember(source.cachedFilePath) {
        source.cachedFilePath?.let(::File)?.takeIf(File::isFile)
    }
    // Bundled artwork is small; centring it synchronously avoids a visible jump.
    val bundledBitmap = remember(resources, source.drawableRes, cachedFile, framing) {
        if (cachedFile != null) {
            null
        } else {
            source.drawableRes?.let { resId ->
                HeadsetArtworkBitmapDecoder.decodeResource(resources, resId, ARTWORK_MAX_DECODE_SIZE_PX, framing)
                    ?.asImageBitmap()
            }
        }
    }
    val cacheKey = cachedFile?.let { "${it.absolutePath}:${it.length()}:${it.lastModified()}" }
    val imageBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = cacheKey, key2 = framing) {
        value = cachedFile?.let { file ->
            withContext(Dispatchers.IO) {
                HeadsetArtworkBitmapDecoder.decode(
                    filePath = file.absolutePath,
                    maxCanvasSizePx = ARTWORK_MAX_DECODE_SIZE_PX,
                    framing = framing,
                )?.asImageBitmap()
            }
        }
    }
    val bitmap = imageBitmap ?: bundledBitmap
    when {
        bitmap != null -> Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
        )
        source.drawableRes != null -> Image(
            painter = painterResource(source.drawableRes),
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
        )
        else -> Spacer(modifier)
    }
}

private const val ARTWORK_MAX_DECODE_SIZE_PX = 1024

@Composable
internal fun HeadsetHeroCard(
    deviceName: String,
    connection: TransportState,
    state: TlHeadsetState,
    cachedCaseBattery: BatteryState?,
    showBattery: Boolean,
    hasRememberedDevice: Boolean,
    onReconnect: () -> Unit,
    onSelectDevice: () -> Unit,
    onOpenBatteryHistory: () -> Unit,
    compactLayout: Boolean = false,
    /** When the shown levels were last received; used while not connected. */
    lastUpdatedMillis: Long? = null,
    /** Earbud levels from the battery history, shown when the live state is empty (app restarted). */
    lastKnownLeft: BatteryState? = null,
    lastKnownRight: BatteryState? = null,
    /** Off when the top bar already shows the name (the headset switcher). */
    showName: Boolean = true,
    /** One device photo with battery bars, as on the devices list, instead of battery rings. */
    cardStyle: Boolean = false,
    /** Off on the main screen: the top bar and the connection card already say it. */
    showConnectionStatus: Boolean = true,
    /** Off when the screen lists battery history elsewhere (the Tools card). */
    showBatteryHistoryLink: Boolean = true,
    /**
     * The app is reconnecting on its own and live values are about to arrive: the levels are
     * not called "last known", since that note would vanish a moment later and shift the screen.
     */
    reconnecting: Boolean = false,
) {
    // With neither name nor status above, the battery block starts right at the top.
    val headerShown = showName || showConnectionStatus
    val artwork = rememberHeadsetArtwork(deviceName)
    // Placement, lid and charging are live sensor readings: without a connection only the
    // last known levels are shown, dimmed and dated.
    val live = connection is TransportState.Ready
    fun shown(battery: BatteryState?) = if (live) battery else battery?.copy(charging = false)
    val leftBattery = shown(state.leftBatteryShown ?: lastKnownLeft.takeUnless { live })
    val rightBattery = shown(state.rightBatteryShown ?: lastKnownRight.takeUnless { live })
    val leftStatus = state.leftWear?.placement?.takeIf { live }
    val rightStatus = state.rightWear?.placement?.takeIf { live }
    val lidClosed = if (live) state.caseCoverClosed else state.caseLidClosedWhenDisconnected
    val largeText = LocalDensity.current.fontScale >= 1.2f
    val visibleCaseBattery = shown(displayCaseBattery(state.caseBattery, cachedCaseBattery))
    val leftLabel = stringResource(R.string.battery_left)
    val caseLabel = stringResource(R.string.battery_case)
    val rightLabel = stringResource(R.string.battery_right)
    Column(
        Modifier.fillMaxWidth().padding(top = if (compactLayout || !headerShown) 0.dp else 8.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (compactLayout) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (showName) {
                        Text(
                            deviceName,
                            style = MaterialTheme.typography.titleLargeEmphasized,
                        )
                    }
                    if (showConnectionStatus) HeadsetConnectionStatus(connection, MaterialTheme.typography.bodyMedium)
                }
                if (hasRememberedDevice && showBatteryHistoryLink) {
                    IconButton(onClick = onOpenBatteryHistory, shapes = IconButtonDefaults.shapes()) {
                        Icon(
                            Symbols.ShowChart,
                            contentDescription = stringResource(R.string.battery_history),
                        )
                    }
                }
            }
        } else {
            if (showName) {
                Text(
                    deviceName,
                    style = MaterialTheme.typography.headlineSmallEmphasized,
                )
            }
            if (showConnectionStatus) HeadsetConnectionStatus(connection, MaterialTheme.typography.bodyLarge)
        }
        if (showBattery || hasRememberedDevice) {
            if (!compactLayout && headerShown) Spacer(Modifier.height(8.dp))
            val batteryCard: @Composable () -> Unit = {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        DeviceModelArtwork(artwork = artwork, contentDescription = deviceName, closedCase = !live)
                        DeviceBatteryBars(
                            stale = !live,
                            left = leftBattery,
                            case = visibleCaseBattery,
                            right = rightBattery,
                            statuses = listOf(
                                leftStatus?.let { placementText(it) },
                                lidClosed?.let { stringResource(if (it) R.string.case_lid_closed_short else R.string.case_lid_open_short) },
                                rightStatus?.let { placementText(it) },
                            ),
                            reserveStatusLine = true,
                        )
                    }
                }
            }
            if (cardStyle) {
                batteryCard()
            } else if (compactLayout || largeText) {
                CompactBatterySummary(
                    left = leftBattery,
                    case = visibleCaseBattery,
                    right = rightBattery,
                    leftStatus = leftStatus?.let { placementText(it) },
                    caseStatus = lidClosed?.let { caseLidText(it) },
                    rightStatus = rightStatus?.let { placementText(it) },
                )
            } else Box(Modifier.fillMaxWidth()) {
                // An invisible card reserves its height, so the controls below the rings sit
                // where they do in the card view and switching styles does not move them;
                // the rings are centred in that space.
                Box(Modifier.alpha(0f).clearAndSetSemantics {}) { batteryCard() }
                Row(
                    Modifier.fillMaxWidth().align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    BatteryRing(
                        leftLabel,
                        leftBattery,
                        Symbols.Earbuds,
                        artwork?.leftEarbud,
                        Modifier.weight(1f),
                        status = leftStatus?.let { placementText(it) },
                        stale = !live,
                        reserveStatusLine = true,
                    )
                    if (visibleCaseBattery != null) {
                        BatteryRing(
                            caseLabel,
                            visibleCaseBattery,
                            Symbols.Inventory2,
                            artwork?.closedCase,
                            Modifier.weight(1f),
                            status = lidClosed?.let { caseLidText(it) },
                            stale = !live,
                            reserveStatusLine = true,
                        )
                    }
                    BatteryRing(
                        rightLabel,
                        rightBattery,
                        Symbols.Earbuds,
                        artwork?.rightEarbud,
                        Modifier.weight(1f),
                        status = rightStatus?.let { placementText(it) },
                        stale = !live,
                        reserveStatusLine = true,
                    )
                }
            }
            if (!live && !reconnecting && hasRememberedDevice && listOf(leftBattery, visibleCaseBattery, rightBattery).any { it != null }) {
                Text(
                    lastUpdatedMillis?.let { stringResource(R.string.overview_last_known, formatLastKnownTime(it)) }
                        ?: stringResource(R.string.overview_last_known_undated),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (hasRememberedDevice && !compactLayout && showBatteryHistoryLink) {
                TextButton(
                    onClick = onOpenBatteryHistory,
                    shapes = ButtonDefaults.shapes(shape = MaterialTheme.shapes.extraLarge),
                ) {
                    Icon(Symbols.ShowChart, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.battery_history))
                }
            }
        }
    }
}

@Composable
private fun HeadsetConnectionStatus(
    connection: TransportState,
    textStyle: androidx.compose.ui.text.TextStyle,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (connection is TransportState.Connecting || connection is TransportState.Reconnecting) {
            LoadingIndicator(Modifier.size(20.dp))
        } else {
            Icon(
                if (connection is TransportState.Ready) Symbols.CheckCircle
                else Symbols.BluetoothDisabled,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = if (connection is TransportState.Ready) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedContent(
            targetState = connection.deviceStatusLabel(),
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "connection status",
        ) { label ->
            Text(
                label,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = textStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CompactBatterySummary(
    left: BatteryState?,
    case: BatteryState?,
    right: BatteryState?,
    leftStatus: String?,
    caseStatus: String?,
    rightStatus: String?,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactBatterySummaryItem(
                stringResource(R.string.battery_left),
                left,
                Symbols.Earbuds,
                Modifier.weight(1f),
                status = leftStatus,
            )
            CompactBatterySummaryItem(
                stringResource(R.string.battery_case),
                case,
                Symbols.Inventory2,
                Modifier.weight(1f),
                status = caseStatus,
            )
            CompactBatterySummaryItem(
                stringResource(R.string.battery_right),
                right,
                Symbols.Earbuds,
                Modifier.weight(1f),
                status = rightStatus,
            )
        }
    }
}

@Composable
private fun CompactBatterySummaryItem(
    label: String,
    battery: BatteryState?,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    status: String? = null,
) {
    val levelDescription = battery?.let {
        stringResource(
            if (it.charging) R.string.battery_level_charging_description
            else R.string.battery_level_description,
            label,
            it.level,
        )
    } ?: stringResource(R.string.battery_unknown_description, label)
    val batteryDescription = listOfNotNull(levelDescription, status).joinToString(", ")
    Column(
        modifier = modifier.semantics {
            contentDescription = batteryDescription
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        AnimatedContent(
            targetState = battery?.level,
            transitionSpec = { levelTransition() },
            label = "$label level",
        ) { level ->
            Text(
                level?.let { "$it%${if (battery?.charging == true) " ⚡" else ""}" } ?: "—",
                style = MaterialTheme.typography.titleMediumEmphasized,
                maxLines = 1,
            )
        }
        status?.let {
            // Large text needs two lines for "Вне кейса" in a third of the width.
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }
}

internal fun displayCaseBattery(
    live: BatteryState?,
    cached: BatteryState?,
): BatteryState? = live?.takeUnless { it.level == 0 }
    ?: cached?.takeUnless { it.level == 0 }

@Composable
private fun BatteryRing(
    label: String,
    battery: BatteryState?,
    deviceIcon: ImageVector,
    deviceArtwork: HeadsetImageSource?,
    modifier: Modifier = Modifier,
    /** Where the earbud is (in ear, in case) or whether the case lid is open. */
    status: String? = null,
    /** A last known value without a connection: dimmed and without a status badge. */
    stale: Boolean = false,
    /** Keeps the status line's height while there is no status, so its arrival moves nothing. */
    reserveStatusLine: Boolean = false,
) {
    val level = battery?.level?.coerceIn(0, 100)
    val batteryDescription = level?.let {
        stringResource(
            if (battery?.charging == true) R.string.battery_level_charging_description
            else R.string.battery_level_description,
            label,
            it,
        )
    } ?: stringResource(R.string.battery_unknown_description, label)
    // The ring fills from empty the first time it is shown, then follows level changes.
    // Saved state keeps it from refilling whenever the card scrolls back into view.
    var filled by rememberSaveable { mutableStateOf(false) }
    val progress = remember { Animatable(if (filled) (level ?: 0) / 100f else 0f) }
    LaunchedEffect(level) {
        progress.animateTo(
            targetValue = (level ?: 0) / 100f,
            animationSpec = if (filled) {
                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
            } else {
                tween(durationMillis = 900, easing = FastOutSlowInEasing)
            },
        )
        if (level != null) filled = true
    }
    val tone = level?.takeUnless { stale }?.let { batteryRingTone(it, battery.charging) }
    val ringColor by animateColorAsState(
        targetValue = if (stale) MaterialTheme.colorScheme.outline else batteryToneColor(battery),
        label = "$label ring colour",
    )
    Column(
        modifier = modifier.semantics {
            contentDescription = listOfNotNull(batteryDescription, status).joinToString(", ")
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(92.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { progress.value },
                modifier = Modifier.size(86.dp),
                color = ringColor,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                strokeWidth = 7.dp,
                strokeCap = StrokeCap.Round,
            )
            Surface(
                modifier = Modifier.size(70.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.primary,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (deviceArtwork != null) {
                        HeadsetArtworkImage(
                            source = deviceArtwork,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(70.dp),
                            framing = ArtworkFraming.RING,
                        )
                    } else {
                        Icon(deviceIcon, null, Modifier.size(38.dp))
                    }
                }
            }
            val badge = when {
                tone == BatteryRingTone.CHARGING -> Symbols.Bolt
                tone?.showsWarning == true -> Symbols.PriorityHigh
                else -> null
            }
            AnimatedContent(
                targetState = badge,
                transitionSpec = { (scaleIn() + fadeIn()) togetherWith (scaleOut() + fadeOut()) },
                modifier = Modifier.align(Alignment.BottomEnd),
                label = "$label badge",
            ) { icon ->
                if (icon != null) RingBadge(icon, ringColor) else Spacer(Modifier.size(26.dp))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedContent(
                targetState = level,
                transitionSpec = { levelTransition() },
                label = "$label level",
            ) { value ->
                Text(
                    text = "$label: ${value?.let { "$it%" } ?: "—"}",
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    maxLines = 1,
                )
            }
            AnimatedContent(
                targetState = status,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "$label status",
            ) { value ->
                if (value != null || reserveStatusLine) {
                    Text(
                        text = value.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        minLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun placementText(placement: EarbudPlacement): String = stringResource(
    when (placement) {
        EarbudPlacement.IN_EAR -> R.string.controls_wear_in_ear
        EarbudPlacement.IN_CASE -> R.string.controls_wear_in_case
        EarbudPlacement.OUT_OF_CASE -> R.string.controls_wear_outside_case
    },
)

@Composable
internal fun caseLidText(closed: Boolean): String =
    stringResource(if (closed) R.string.case_lid_closed else R.string.case_lid_open)

@Composable
private fun TransportState.deviceStatusLabel() = when (this) {
    TransportState.Disconnected -> stringResource(R.string.headset_status_disconnected)
    is TransportState.BluetoothOff -> stringResource(R.string.devices_bluetooth_off)
    is TransportState.Connecting -> stringResource(R.string.headset_status_connecting)
    is TransportState.Reconnecting -> stringResource(R.string.headset_status_reconnecting, attempt)
    is TransportState.Connected -> stringResource(R.string.headset_status_preparing)
    is TransportState.Ready -> stringResource(R.string.headset_status_active)
    is TransportState.Error -> stringResource(R.string.headset_status_error)
}

/** Status badge in the lower-right corner of a ring, outlined so it reads over the track. */
@Composable
private fun RingBadge(icon: ImageVector, color: Color) {
    Surface(
        shape = CircleShape,
        color = color,
        contentColor = if (color.luminance() > 0.5f) Color(0xFF1B1B1F) else Color.White,
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.surface),
        modifier = Modifier.size(26.dp),
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, Modifier.size(16.dp)) }
    }
}

/** Same meaning as the rings: amber when low, red when critical, blue on the charger. */
@Composable
internal fun batteryToneColor(battery: BatteryState?): Color =
    when (battery?.let { batteryRingTone(it.level, it.charging) }) {
        null -> MaterialTheme.colorScheme.outlineVariant
        BatteryRingTone.NORMAL -> MaterialTheme.colorScheme.primary
        BatteryRingTone.LOW -> colorResource(R.color.widget_battery_low)
        BatteryRingTone.CRITICAL -> colorResource(R.color.widget_battery_critical)
        BatteryRingTone.CHARGING -> colorResource(R.color.widget_battery_charging)
    }

/** Time today, otherwise date and time. */
@Composable
private fun formatLastKnownTime(millis: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    val time = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val today = time.toLocalDate() == LocalDate.now()
    return DateTimeFormatter.ofPattern(if (today) "HH:mm" else "d MMM, HH:mm", locale).format(time)
}
