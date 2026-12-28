package com.personal.fitcoach.ui.progress

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.personal.fitcoach.domain.progress.ProgressMath
import com.personal.fitcoach.domain.track.SeriesPoint

data class BarDatum(val label: String, val value: Float, val valueText: String)

data class LineSeries(val label: String, val color: Color, val points: List<SeriesPoint>)

/** Simple bar chart card for distance, active time and count. */
@Composable
fun BarChartCard(
    title: String,
    unit: String,
    bars: List<BarDatum>,
    modifier: Modifier = Modifier
) {
    val barColor = MaterialTheme.colorScheme.primary
    val emptyColor = MaterialTheme.colorScheme.surfaceVariant
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val maxValue = bars.maxOfOrNull { it.value } ?: 0f

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (unit.isNotEmpty()) {
                    Text(
                        text = unit,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (bars.isEmpty() || maxValue <= 0f) {
                Text(
                    text = "No data in this range.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val maxBar = bars.maxByOrNull { it.value }
                Text(
                    text = "Max: ${maxBar?.valueText ?: ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                ) {
                    val count = bars.size
                    val gap = 3.dp.toPx()
                    val slot = (size.width - gap * (count - 1).coerceAtLeast(0)) / count
                    val baseline = size.height - 2.dp.toPx()
                    for (i in 0..2) {
                        val y = baseline * i / 2f
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1f
                        )
                    }
                    bars.forEachIndexed { index, bar ->
                        val left = index * (slot + gap)
                        val fraction = (bar.value / maxValue).coerceIn(0f, 1f)
                        val barHeight = (baseline - 4.dp.toPx()) * fraction
                        if (bar.value > 0f) {
                            drawRoundRect(
                                color = barColor,
                                topLeft = Offset(left, baseline - barHeight),
                                size = Size(slot, barHeight),
                                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                            )
                        } else {
                            drawRoundRect(
                                color = emptyColor,
                                topLeft = Offset(left, baseline - 2.dp.toPx()),
                                size = Size(slot, 2.dp.toPx()),
                                cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                            )
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = bars.first().label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.weight(1f))
                    if (bars.size > 1) {
                        Text(
                            text = bars.last().label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/** Line chart card with one or more series over the same week axis. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LineChartCard(
    title: String,
    unit: String,
    lines: List<LineSeries>,
    xCount: Int,
    xStartLabel: String,
    xEndLabel: String,
    formatY: (Float) -> String,
    modifier: Modifier = Modifier,
    caption: String? = null,
    showLegend: Boolean = false
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val allPoints = lines.flatMap { it.points }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (unit.isNotEmpty()) {
                    Text(
                        text = unit,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (allPoints.isEmpty()) {
                Text(
                    text = "No data in the last ${ProgressMath.TREND_WEEKS} weeks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val yMin = allPoints.minOf { it.y }
                val yMax = allPoints.maxOf { it.y }
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = formatY(yMax),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = formatY(yMin),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp)
                ) {
                    val pad = 6.dp.toPx()
                    val width = size.width
                    val height = size.height
                    val spanY = (yMax - yMin).takeIf { it > 0f } ?: 1f
                    val spanX = (xCount - 1).coerceAtLeast(1).toFloat()
                    for (i in 0..2) {
                        val y = pad + (height - 2f * pad) * i / 2f
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(width, y),
                            strokeWidth = 1f
                        )
                    }
                    fun px(x: Float): Float = pad + x / spanX * (width - 2f * pad)
                    fun py(y: Float): Float = pad + (1f - (y - yMin) / spanY) * (height - 2f * pad)
                    for (line in lines) {
                        if (line.points.isEmpty()) continue
                        if (line.points.size == 1) {
                            val only = line.points.first()
                            drawCircle(
                                color = line.color,
                                radius = 4.dp.toPx(),
                                center = Offset(px(only.x), py(only.y))
                            )
                            continue
                        }
                        val sorted = line.points.sortedBy { it.x }
                        val path = Path()
                        sorted.forEachIndexed { index, point ->
                            if (index == 0) path.moveTo(px(point.x), py(point.y))
                            else path.lineTo(px(point.x), py(point.y))
                        }
                        drawPath(
                            path = path,
                            color = line.color,
                            style = Stroke(
                                width = 2.5.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                        for (point in sorted) {
                            drawCircle(
                                color = line.color,
                                radius = 2.5.dp.toPx(),
                                center = Offset(px(point.x), py(point.y))
                            )
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = xStartLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = xEndLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (showLegend) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (line in lines) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(line.color)
                                )
                                Text(line.label, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                if (caption != null) {
                    Text(
                        text = caption,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
