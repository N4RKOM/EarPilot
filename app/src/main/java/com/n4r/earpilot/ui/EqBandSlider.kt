package com.n4r.earpilot.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Gain for a touch at [y] on a slider of [height]: top is [max], bottom is [min]. */
internal fun eqGainAt(y: Float, height: Float, min: Int, max: Int): Int {
    if (height <= 0f || max <= min) return min
    val fraction = 1f - (y / height).coerceIn(0f, 1f)
    return (min + fraction * (max - min)).roundToInt().coerceIn(min, max)
}

internal fun formatEqGain(value: Int): String = when {
    value > 0 -> "+$value"
    value < 0 -> "−${-value}"
    else -> "0"
}

/**
 * One equalizer band as a vertical slider. The fill grows up or down from the 0 dB line,
 * so a flat band reads as empty rather than half full.
 */
@Composable
internal fun EqBandSlider(
    value: Int,
    min: Int,
    max: Int,
    frequencyLabel: String,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    trackHeight: Dp = 180.dp,
) {
    val haptics = LocalHapticFeedback.current
    val current by rememberUpdatedState(value)
    val onChange by rememberUpdatedState(onValueChange)
    val colors = MaterialTheme.colorScheme
    val gainText = formatEqGain(value)
    fun update(y: Float, height: Float) {
        val gain = eqGainAt(y, height, min, max)
        if (gain != current) {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            onChange(gain)
        }
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            gainText,
            style = MaterialTheme.typography.labelLargeEmphasized,
            color = if (value == 0) colors.onSurfaceVariant else colors.primary,
        )
        Canvas(
            Modifier
                .width(40.dp)
                .height(trackHeight)
                .pointerInput(min, max) { detectTapGestures { update(it.y, size.height.toFloat()) } }
                .pointerInput(min, max) {
                    detectVerticalDragGestures(onDragStart = { update(it.y, size.height.toFloat()) }) { change, _ ->
                        change.consume()
                        update(change.position.y, size.height.toFloat())
                    }
                }
                .semantics {
                    contentDescription = frequencyLabel
                    stateDescription = "$gainText dB"
                    progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), min.toFloat()..max.toFloat(), max - min - 1)
                    setProgress { target ->
                        val gain = target.roundToInt().coerceIn(min, max)
                        if (gain != current) onChange(gain)
                        true
                    }
                },
        ) {
            val trackWidth = 8.dp.toPx()
            val thumbRadius = 9.dp.toPx()
            // The thumb centre never leaves the canvas.
            val top = thumbRadius
            val bottom = size.height - thumbRadius
            fun y(gain: Int) = bottom - (gain - min).toFloat() / (max - min).coerceAtLeast(1) * (bottom - top)
            val x = size.width / 2f
            drawRoundRect(
                color = colors.secondaryContainer,
                topLeft = Offset(x - trackWidth / 2, top),
                size = Size(trackWidth, bottom - top),
                cornerRadius = CornerRadius(trackWidth / 2),
            )
            val zero = y(0.coerceIn(min, max))
            drawLine(colors.outline, Offset(x - 12.dp.toPx(), zero), Offset(x + 12.dp.toPx(), zero), strokeWidth = 1.5.dp.toPx())
            val thumb = y(value)
            drawRoundRect(
                color = colors.primary,
                topLeft = Offset(x - trackWidth / 2, minOf(zero, thumb)),
                size = Size(trackWidth, kotlin.math.abs(zero - thumb)),
                cornerRadius = CornerRadius(trackWidth / 2),
            )
            drawCircle(colors.surface, thumbRadius + 2.dp.toPx(), Offset(x, thumb))
            drawCircle(colors.primary, thumbRadius, Offset(x, thumb))
        }
        Text(frequencyLabel, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
    }
}
