package com.personal.fitcoach.ui.detail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.personal.fitcoach.domain.track.ActivityCharts
import com.personal.fitcoach.domain.track.ActivityLabels
import com.personal.fitcoach.domain.track.SeriesPoint
import java.util.Locale
import kotlin.math.roundToInt

data class ChartModel(
    val title: String,
    val unit: String,
    val points: List<SeriesPoint>,
    val xIsDistance: Boolean,
    val formatY: (Float) -> String
)

/** Charts with fewer than two points are left out. */
fun buildChartModels(charts: ActivityCharts): List<ChartModel> = buildList {
    if (charts.pace.size >= 2) {
        add(
            ChartModel("Pace", "min/km", charts.pace, charts.xIsDistance) {
                ActivityLabels.formatPaceShort(it.toDouble())
            }
        )
    }
    if (charts.heartRate.size >= 2) {
        add(
            ChartModel("Heart rate", "bpm", charts.heartRate, charts.xIsDistance) {
                it.roundToInt().toString()
            }
        )
    }
    if (charts.elevation.size >= 2) {
        add(
            ChartModel("Elevation", "m", charts.elevation, charts.xIsDistance) {
                it.roundToInt().toString()
            }
        )
    }
    if (charts.cadence.size >= 2) {
        add(
            ChartModel("Cadence", "", charts.cadence, charts.xIsDistance) {
                it.roundToInt().toString()
            }
        )
    }
}

@Composable
fun ChartCard(model: ChartModel) {
    val lineColor = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val yMin = model.points.minOf { it.y }
    val yMax = model.points.maxOf { it.y }
    val xMin = model.points.minOf { it.x }
    val xMax = model.points.maxOf { it.x }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(model.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (model.unit.isNotEmpty()) {
                    Text(
                        text = model.unit,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = model.formatY(yMax),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = model.formatY(yMin),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
            ) {
                val pad = 6.dp.toPx()
                val width = size.width
                val height = size.height
                val spanX = (xMax - xMin).takeIf { it > 0f } ?: 1f
                val spanY = (yMax - yMin).takeIf { it > 0f } ?: 1f
                for (i in 0..2) {
                    val y = pad + (height - 2f * pad) * i / 2f
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(width, y),
                        strokeWidth = 1f
                    )
                }
                fun px(x: Float): Float = pad + (x - xMin) / spanX * (width - 2f * pad)
                fun py(y: Float): Float = pad + (1f - (y - yMin) / spanY) * (height - 2f * pad)
                val path = Path()
                model.points.forEachIndexed { index, point ->
                    val x = px(point.x)
                    val y = py(point.y)
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = lineColor,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (xMin > 0f) String.format(Locale.UK, "%.1f", xMin) else "0",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (model.xIsDistance) {
                        String.format(Locale.UK, "%.2f km", xMax)
                    } else {
                        String.format(Locale.UK, "%.1f min", xMax)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
