package com.n4r.earpilot.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.n4r.earpilot.R
import com.n4r.earpilot.repository.BatteryHistoryPoint
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/**
 * While connected a point is stored at least every ~45 min (30 min deduplication plus the
 * 15 min battery refresh); a longer silence means the headset was not connected.
 */
internal const val HISTORY_GAP_MILLIS = 75L * 60L * 1_000L

/** A period the component was recorded as charging (for earbuds: lying in the case). */
internal data class ChargingSpan(val startMillis: Long, val endMillis: Long)

/** Runs of points without a connection gap; each run is drawn as one line. */
internal fun historySegments(
    points: List<BatteryHistoryPoint>,
    maxGapMillis: Long = HISTORY_GAP_MILLIS,
): List<List<BatteryHistoryPoint>> {
    val segments = mutableListOf<MutableList<BatteryHistoryPoint>>()
    points.forEach { point ->
        val current = segments.lastOrNull()
        if (current == null || point.timestampMillis - current.last().timestampMillis > maxGapMillis) {
            segments += mutableListOf(point)
        } else {
            current += point
        }
    }
    return segments
}

/**
 * Periods the component was charging.
 *
 * Earbuds report nothing about charging in the case, and closing the lid drops the
 * Bluetooth link, so a level that is higher after a pause is charging during that pause.
 * A charging point otherwise lasts until the next point; the latest one, or one followed
 * by a gap, is only trusted for [maxGapMillis], since nothing is known after the link ended.
 */
internal fun chargingSpans(
    points: List<BatteryHistoryPoint>,
    windowEndMillis: Long,
    maxGapMillis: Long = HISTORY_GAP_MILLIS,
): List<ChargingSpan> {
    val spans = mutableListOf<ChargingSpan>()
    points.forEachIndexed { index, point ->
        val next = points.getOrNull(index + 1)
        val end = when {
            next != null && (next.level > point.level || point.charging && next.charging) ->
                next.timestampMillis.coerceAtMost(windowEndMillis)
            !point.charging -> return@forEachIndexed
            else -> {
                val limit = minOf(point.timestampMillis + maxGapMillis, windowEndMillis)
                next?.timestampMillis?.coerceAtMost(limit) ?: limit
            }
        }
        if (end <= point.timestampMillis) return@forEachIndexed
        val previous = spans.lastOrNull()
        if (previous != null && previous.endMillis >= point.timestampMillis) {
            spans[spans.lastIndex] = previous.copy(endMillis = maxOf(previous.endMillis, end))
        } else {
            spans += ChargingSpan(point.timestampMillis, end)
        }
    }
    return spans
}

/** Index of the point closest in time to [timestampMillis]. */
internal fun nearestPointIndex(points: List<BatteryHistoryPoint>, timestampMillis: Long): Int? =
    points.indices.minByOrNull { abs(points[it].timestampMillis - timestampMillis) }

@Composable
internal fun BatteryHistoryChart(
    points: List<BatteryHistoryPoint>,
    windowStart: Long,
    windowEnd: Long,
    lineColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val gridColor = colors.outlineVariant
    val chargingColor = colors.tertiary
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val bubbleStyle = MaterialTheme.typography.labelMediumEmphasized.copy(color = colors.inverseOnSurface)
    val bubbleColor = colors.inverseSurface
    val textMeasurer = rememberTextMeasurer()
    val haptics = LocalHapticFeedback.current
    val locale = LocalConfiguration.current.locales[0]
    val formatter = remember(locale, windowEnd - windowStart) {
        DateTimeFormatter.ofPattern(
            if (windowEnd - windowStart > DAY_MILLIS) "EEE HH:mm" else "HH:mm",
            locale,
        )
    }
    val chargingLabel = stringResource(R.string.battery_history_point_charging)
    val chartDescription = stringResource(R.string.battery_history_chart_description)
    val description = remember(points, chartDescription) {
        chartDescription + points.joinToString { "${it.level}%" }
    }
    val segments = remember(points) { historySegments(points) }
    val spans = remember(points, windowEnd) { chargingSpans(points, windowEnd) }
    // A new range or new data invalidates the selected point.
    var selected by remember(points, windowStart) { mutableStateOf<Int?>(null) }

    fun select(x: Float, width: Float, toggle: Boolean) {
        val time = windowStart + ((x / width).coerceIn(0f, 1f) * (windowEnd - windowStart)).toLong()
        val index = nearestPointIndex(points, time)
        val next = if (toggle && index == selected) null else index
        if (next != null && next != selected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        selected = next
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(color = colors.surfaceContainerLowest, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
            Canvas(
                modifier
                    .padding(10.dp)
                    .pointerInput(points, windowStart, windowEnd) {
                        detectTapGestures { select(it.x, size.width.toFloat(), toggle = true) }
                    }
                    // Horizontal only, so the page keeps scrolling vertically over the chart.
                    .pointerInput(points, windowStart, windowEnd) {
                        detectHorizontalDragGestures(
                            onDragStart = { select(it.x, size.width.toFloat(), toggle = false) },
                        ) { change, _ -> select(change.position.x, size.width.toFloat(), toggle = false) }
                    }
                    .semantics { contentDescription = description },
            ) {
                val width = size.width.coerceAtLeast(1f)
                val height = size.height.coerceAtLeast(1f)
                val duration = (windowEnd - windowStart).coerceAtLeast(1L).toFloat()
                fun x(time: Long) = ((time - windowStart) / duration).coerceIn(0f, 1f) * width
                fun y(level: Int) = height - level.coerceIn(0, 100) / 100f * height
                fun position(point: BatteryHistoryPoint) = Offset(x(point.timestampMillis), y(point.level))

                spans.forEach { span ->
                    val start = x(span.startMillis)
                    drawRect(
                        color = chargingColor.copy(alpha = 0.14f),
                        topLeft = Offset(start, 0f),
                        size = Size((x(span.endMillis) - start).coerceAtLeast(2.dp.toPx()), height),
                    )
                }
                listOf(100, 50, 0).forEach { level ->
                    drawLine(gridColor, Offset(0f, y(level)), Offset(width, y(level)), strokeWidth = 1.dp.toPx())
                }
                listOf(100, 50).forEach { level ->
                    drawText(textMeasurer, "$level%", Offset(2.dp.toPx(), y(level) + 2.dp.toPx()), labelStyle)
                }

                // A connection gap is dashed: the level in between is unknown. A rise over
                // the gap means the earbuds charged in the closed case.
                segments.zipWithNext().forEach { (before, after) ->
                    val charged = after.first().level > before.last().level
                    drawLine(
                        color = (if (charged) chargingColor else lineColor).copy(alpha = 0.45f),
                        start = position(before.last()),
                        end = position(after.first()),
                        strokeWidth = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                    )
                }
                segments.forEach { segment ->
                    if (segment.size == 1) return@forEach
                    val path = Path()
                    segment.forEachIndexed { index, point ->
                        val offset = position(point)
                        if (index == 0) path.moveTo(offset.x, offset.y) else path.lineTo(offset.x, offset.y)
                    }
                    drawPath(path, lineColor, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
                }
                // Dense week data turns dots into noise; the line carries it alone.
                if (points.size <= MAX_DOTS) {
                    points.forEach { point ->
                        drawCircle(
                            color = if (point.charging) chargingColor else lineColor,
                            radius = 3.dp.toPx(),
                            center = position(point),
                        )
                    }
                } else {
                    // A lone point between gaps would otherwise be invisible.
                    segments.filter { it.size == 1 }.forEach { drawCircle(lineColor, 3.dp.toPx(), position(it.first())) }
                }

                selected?.let { points.getOrNull(it) }?.let { point ->
                    val center = position(point)
                    drawLine(
                        color = colors.onSurfaceVariant.copy(alpha = 0.6f),
                        start = Offset(center.x, 0f),
                        end = Offset(center.x, height),
                        strokeWidth = 1.dp.toPx(),
                    )
                    drawCircle(colors.surfaceContainerLowest, 7.dp.toPx(), center)
                    drawCircle(if (point.charging) chargingColor else lineColor, 5.dp.toPx(), center)
                    val time = formatter.format(Instant.ofEpochMilli(point.timestampMillis).atZone(ZoneId.systemDefault()))
                    val text = listOfNotNull("${point.level}%", time, chargingLabel.takeIf { point.charging })
                        .joinToString(" · ")
                    drawBubble(text, center, bubbleStyle, bubbleColor, textMeasurer)
                }
            }
        }
        if (spans.isNotEmpty() || segments.size > 1) {
            ChartLegend(
                chargingColor = chargingColor.takeIf { spans.isNotEmpty() },
                gapColor = lineColor.takeIf { segments.size > 1 },
            )
        }
    }
}

internal fun DrawScope.drawBubble(
    text: String,
    anchor: Offset,
    style: TextStyle,
    color: Color,
    measurer: androidx.compose.ui.text.TextMeasurer,
) {
    val layout = measurer.measure(text, style)
    val padX = 8.dp.toPx()
    val padY = 4.dp.toPx()
    val bubble = Size(layout.size.width + padX * 2, layout.size.height + padY * 2)
    val gap = 10.dp.toPx()
    val maxLeft = (size.width - bubble.width).coerceAtLeast(0f)
    val above = anchor.y - gap - bubble.height
    val left: Float
    val top: Float
    if (above >= 0f) {
        left = (anchor.x - bubble.width / 2).coerceIn(0f, maxLeft)
        top = above
    } else {
        // Close to the top edge: beside the point, not below it, where it would hide the line.
        val right = anchor.x + gap
        left = (if (right + bubble.width <= size.width) right else anchor.x - gap - bubble.width).coerceIn(0f, maxLeft)
        top = (anchor.y - bubble.height / 2).coerceIn(0f, (size.height - bubble.height).coerceAtLeast(0f))
    }
    drawRoundRect(color, Offset(left, top), bubble, CornerRadius(bubble.height / 2))
    drawText(layout, topLeft = Offset(left + padX, top + padY))
}

@Composable
private fun ChartLegend(chargingColor: Color?, gapColor: Color?) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        chargingColor?.let {
            LegendItem(stringResource(R.string.battery_history_legend_charging)) {
                Canvas(Modifier.size(12.dp)) {
                    drawRoundRect(it.copy(alpha = 0.3f), cornerRadius = CornerRadius(3.dp.toPx()))
                }
            }
        }
        gapColor?.let {
            LegendItem(stringResource(R.string.battery_history_legend_gap)) {
                Canvas(Modifier.size(width = 16.dp, height = 12.dp)) {
                    drawLine(
                        it.copy(alpha = 0.6f),
                        Offset(0f, size.height / 2),
                        Offset(size.width, size.height / 2),
                        strokeWidth = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
                    )
                }
            }
        }
    }
}

@Composable
private fun LegendItem(label: String, swatch: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(contentAlignment = Alignment.Center) { swatch() }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private const val MAX_DOTS = 48
private const val DAY_MILLIS = 24L * 60L * 60L * 1_000L
