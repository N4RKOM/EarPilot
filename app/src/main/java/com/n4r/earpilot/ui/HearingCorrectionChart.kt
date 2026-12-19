package com.n4r.earpilot.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.n4r.earpilot.R
import kotlin.math.roundToInt

/** Index of the band closest to [x] on a chart of [width] with [count] evenly spread bands. */
internal fun hearingBandAt(x: Float, width: Float, count: Int): Int {
    if (count <= 1 || width <= 0f) return 0
    return ((x / width).coerceIn(0f, 1f) * (count - 1)).roundToInt()
}

/**
 * Correction strength per frequency for both ears: frequency across, strength up, the way
 * equalizers and audiograms are read. Tap or drag shows the values of a band.
 *
 * [left] and [right] hold one 0..1 strength per entry of [frequencies].
 */
@Composable
internal fun HearingCorrectionChart(
    frequencies: List<String>,
    left: List<Float>,
    right: List<Float>,
    leftColor: Color,
    rightColor: Color,
    description: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val haptics = LocalHapticFeedback.current
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val bubbleStyle = MaterialTheme.typography.labelMediumEmphasized.copy(color = colors.inverseOnSurface)
    val leftLabel = stringResource(R.string.earbud_left)
    val rightLabel = stringResource(R.string.earbud_right)
    var selected by remember(left, right) { mutableStateOf<Int?>(null) }
    fun select(x: Float, width: Float, toggle: Boolean) {
        val band = hearingBandAt(x, width, frequencies.size)
        val next = if (toggle && band == selected) null else band
        if (next != null && next != selected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        selected = next
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(200.dp)
                .pointerInput(frequencies) { detectTapGestures { select(it.x, size.width.toFloat(), toggle = true) } }
                .pointerInput(frequencies) {
                    detectHorizontalDragGestures(onDragStart = { select(it.x, size.width.toFloat(), toggle = false) }) { change, _ ->
                        select(change.position.x, size.width.toFloat(), toggle = false)
                    }
                }
                .semantics { contentDescription = description },
        ) {
            val axisLabelHeight = 18.dp.toPx()
            val inset = 12.dp.toPx()
            val plotTop = 8.dp.toPx()
            val plotBottom = size.height - axisLabelHeight
            val count = frequencies.size
            fun x(index: Int) = inset + (size.width - 2 * inset) * index / (count - 1).coerceAtLeast(1)
            fun y(strength: Float) = plotBottom - strength.coerceIn(0f, 1f) * (plotBottom - plotTop)

            listOf(0f, 0.5f, 1f).forEach { level ->
                drawLine(colors.outlineVariant, Offset(0f, y(level)), Offset(size.width, y(level)), strokeWidth = 1.dp.toPx())
            }
            frequencies.forEachIndexed { index, label ->
                val layout = measurer.measure(label, labelStyle)
                val left = (x(index) - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width)
                drawText(layout, topLeft = Offset(left, plotBottom + 4.dp.toPx()))
            }
            fun line(values: List<Float>, color: Color) {
                val path = Path()
                values.forEachIndexed { index, value ->
                    if (index == 0) path.moveTo(x(index), y(value)) else path.lineTo(x(index), y(value))
                }
                drawPath(path, color, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
                values.forEachIndexed { index, value -> drawCircle(color, 4.dp.toPx(), Offset(x(index), y(value))) }
            }
            line(left, leftColor)
            line(right, rightColor)

            selected?.let { index ->
                drawLine(colors.onSurfaceVariant.copy(alpha = 0.6f), Offset(x(index), plotTop), Offset(x(index), plotBottom), strokeWidth = 1.dp.toPx())
                val text = "${frequencies[index]} · $leftLabel ${(left[index] * 100).roundToInt()}% · " +
                    "$rightLabel ${(right[index] * 100).roundToInt()}%"
                drawBubble(text, Offset(x(index), plotTop + 4.dp.toPx()), bubbleStyle, colors.inverseSurface, measurer)
            }
        }
        Text(
            stringResource(R.string.hearing_chart_caption),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}
