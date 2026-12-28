package com.personal.fitcoach.ui.progress

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.fitcoach.domain.progress.GoalStatus
import com.personal.fitcoach.domain.progress.LoadWarning
import com.personal.fitcoach.domain.progress.Period
import com.personal.fitcoach.domain.progress.PeriodAggregate
import com.personal.fitcoach.domain.progress.RecordKind
import com.personal.fitcoach.domain.progress.RunningRecord
import com.personal.fitcoach.domain.progress.RunningRecords
import com.personal.fitcoach.domain.sync.RecordParsers
import com.personal.fitcoach.domain.track.ActivityLabels
import com.personal.fitcoach.domain.track.SeriesPoint
import com.personal.fitcoach.ui.components.ErrorState
import com.personal.fitcoach.ui.components.LoadingState
import com.personal.fitcoach.util.TimeFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val dayFormat = DateTimeFormatter.ofPattern("dd MMM", Locale.UK)
private val monthFormat = DateTimeFormatter.ofPattern("MMM yy", Locale.UK)
private val dateFormat = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.UK)

private val zoneColors = listOf(
    Color(0xFF64B5F6),
    Color(0xFF4CAF50),
    Color(0xFFFFC107),
    Color(0xFFFF9800),
    Color(0xFFE53935)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProgressScreen(
    onOpenDetail: (Long) -> Unit,
    viewModel: ProgressViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { viewModel.refresh() }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = { TopAppBar(title = { Text("Progress") }) }
    ) { padding ->
        val modifier = Modifier
            .fillMaxSize()
            .padding(padding)
        when {
            state.loading -> LoadingState(message = "Loading progress", modifier = modifier)
            state.error != null -> Column(
                modifier = modifier.verticalScroll(rememberScrollState())
            ) {
                ErrorState(message = state.error!!, onRetry = viewModel::refresh)
            }
            else -> ProgressContent(state, viewModel, onOpenDetail, modifier)
        }
    }
}

@Composable
private fun ProgressContent(
    state: ProgressUiState,
    viewModel: ProgressViewModel,
    onOpenDetail: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        state.warning?.let { warning ->
            item(key = "warning") { LoadWarningCard(warning) }
        }
        state.goal?.let { goal ->
            item(key = "goal") { GoalCard(goal) }
        }

        item(key = "volume-title") {
            Text("Volume", style = MaterialTheme.typography.titleMedium)
        }
        item(key = "volume-filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = state.period == Period.WEEK,
                        onClick = { viewModel.setPeriod(Period.WEEK) },
                        label = { Text("Weekly") }
                    )
                    FilterChip(
                        selected = state.period == Period.MONTH,
                        onClick = { viewModel.setPeriod(Period.MONTH) },
                        label = { Text("Monthly") }
                    )
                }
                TypeFilterRow(
                    types = state.types,
                    selected = state.selectedType,
                    onSelect = viewModel::setType
                )
            }
        }

        val buckets = state.volumeSeries
        item(key = "bar-distance") {
            BarChartCard(
                title = "Distance",
                unit = "km",
                bars = buckets.map { aggregate ->
                    BarDatum(
                        label = bucketLabel(aggregate, state.period),
                        value = (aggregate.distanceM / 1000.0).toFloat(),
                        valueText = String.format(Locale.UK, "%.1f km", aggregate.distanceM / 1000.0)
                    )
                }
            )
        }
        item(key = "bar-duration") {
            BarChartCard(
                title = "Active time",
                unit = "hours",
                bars = buckets.map { aggregate ->
                    BarDatum(
                        label = bucketLabel(aggregate, state.period),
                        value = (aggregate.activeDurationMs / 3_600_000.0).toFloat(),
                        valueText = String.format(Locale.UK, "%.1f h", aggregate.activeDurationMs / 3_600_000.0)
                    )
                }
            )
        }
        item(key = "bar-count") {
            BarChartCard(
                title = "Activities",
                unit = "count",
                bars = buckets.map { aggregate ->
                    BarDatum(
                        label = bucketLabel(aggregate, state.period),
                        value = aggregate.count.toFloat(),
                        valueText = aggregate.count.toString()
                    )
                }
            )
        }

        item(key = "records") {
            RecordsCard(state.records, onOpenDetail)
        }

        item(key = "trends-title") {
            Text("Trends", style = MaterialTheme.typography.titleMedium)
        }
        item(key = "trend-pace") { HrZonePaceChart(state) }
        item(key = "trend-resting-hr") { RestingHrChart(state) }
        item(key = "trend-sleep") { SleepChart(state) }
    }
}

private fun bucketLabel(aggregate: PeriodAggregate, period: Period): String =
    if (period == Period.WEEK) {
        aggregate.start.format(dayFormat)
    } else {
        aggregate.start.format(monthFormat)
    }

@Composable
private fun TypeFilterRow(
    types: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "all") {
            FilterChip(
                selected = selected == null,
                onClick = { onSelect(null) },
                label = { Text("All") }
            )
        }
        items(items = types, key = { it }) { type ->
            FilterChip(
                selected = selected == type,
                onClick = { onSelect(if (selected == type) null else type) },
                label = { Text(RecordParsers.prettyType(type)) }
            )
        }
    }
}

@Composable
private fun LoadWarningCard(warning: LoadWarning) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Running distance is up ${warning.percentOver}% this week",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Text(
                text = String.format(
                    Locale.UK,
                    "This week: %.1f km. Average of the previous 4 weeks: %.1f km.",
                    warning.thisWeekKm,
                    warning.previousAverageKm
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Text(
                text = "A fast jump in running distance can cause injury. Add distance slowly.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

@Composable
private fun GoalCard(goal: GoalStatus) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Weekly run goal", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = String.format(Locale.UK, "%.1f", goal.currentWeekKm),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = String.format(Locale.UK, "/ %.1f km", goal.goalKm),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LinearProgressIndicator(
                progress = { goal.fraction.toFloat() },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = if (goal.achieved) {
                    "Goal met this week."
                } else {
                    String.format(Locale.UK, "%.1f km to go.", goal.remainingKm)
                },
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                text = when {
                    goal.streakWeeks == 0 -> "Streak: no met weeks yet."
                    goal.streakWeeks == 1 -> "Streak: 1 week in a row."
                    else -> "Streak: ${goal.streakWeeks} weeks in a row."
                },
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = "Change the goal in Settings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RecordsCard(records: RunningRecords, onOpenDetail: (Long) -> Unit) {
    val kinds = RecordKind.entries
    val ordered = records.ordered()
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text("Running records", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Tap a record to open the run.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            ordered.forEachIndexed { index, record ->
                val kind = kinds[index]
                if (index > 0) HorizontalDivider()
                if (record == null) {
                    RecordRow(
                        title = kind.label,
                        value = "No data yet",
                        detail = null,
                        onClick = null
                    )
                } else {
                    RecordRow(
                        title = kind.label,
                        value = recordValue(kind, record),
                        detail = recordDetail(kind, record),
                        onClick = { onOpenDetail(record.activityId) }
                    )
                }
            }
        }
    }
}

private fun recordValue(kind: RecordKind, record: RunningRecord): String = when (kind) {
    RecordKind.LONGEST_DISTANCE ->
        record.meters?.let { ActivityLabels.formatDistanceKm(it) } ?: "–"
    RecordKind.LONGEST_DURATION ->
        record.durationMs?.let { TimeFormat.durationShort(it) } ?: "–"
    RecordKind.FASTEST_1K, RecordKind.FASTEST_5K, RecordKind.FASTEST_10K ->
        record.paceSecPerKm?.let { ActivityLabels.formatPace(it) } ?: "–"
}

private fun recordDetail(kind: RecordKind, record: RunningRecord): String {
    val date = Instant.ofEpochMilli(record.activityStartMs)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()
        .format(dateFormat)
    return when (kind) {
        RecordKind.FASTEST_1K, RecordKind.FASTEST_5K, RecordKind.FASTEST_10K -> {
            val distance = record.meters?.let { ActivityLabels.formatDistanceKm(it) } ?: ""
            val duration = record.durationMs?.let { TimeFormat.durationShort(it) } ?: ""
            "$distance in $duration · $date"
        }
        else -> date
    }
}

@Composable
private fun RecordRow(
    title: String,
    value: String,
    detail: String?,
    onClick: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (detail != null) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (onClick != null) {
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HrZonePaceChart(state: ProgressUiState) {
    val weekIndex = state.trendWeeks.withIndex().associate { it.value to it.index.toFloat() }
    val lines = (1..5).map { zone ->
        val points = state.hrZonePace
            .filter { it.zone == zone }
            .mapNotNull { point ->
                weekIndex[point.weekStart]?.let { SeriesPoint(it, point.paceSecPerKm.toFloat()) }
            }
        LineSeries(label = "Z$zone", color = zoneColors[zone - 1], points = points)
    }
    LineChartCard(
        title = "Run pace by heart rate zone",
        unit = "min/km",
        lines = lines,
        xCount = state.trendWeeks.size.coerceAtLeast(2),
        xStartLabel = state.trendWeeks.firstOrNull()?.format(dayFormat) ?: "",
        xEndLabel = state.trendWeeks.lastOrNull()?.format(dayFormat) ?: "",
        formatY = { ActivityLabels.formatPaceShort(it.toDouble()) },
        caption = "Runs grouped by average heart rate zone (max HR ${state.maxHr} bpm). " +
            "Zones: 50–60, 60–70, 70–80, 80–90 and 90–100 %.",
        showLegend = true
    )
}

@Composable
private fun RestingHrChart(state: ProgressUiState) {
    val weekIndex = state.trendWeeks.withIndex().associate { it.value to it.index.toFloat() }
    val points = state.restingHr.mapNotNull { point ->
        weekIndex[point.weekStart]?.let { SeriesPoint(it, point.value.toFloat()) }
    }
    LineChartCard(
        title = "Resting heart rate",
        unit = "bpm",
        lines = listOf(LineSeries("Resting HR", MaterialTheme.colorScheme.primary, points)),
        xCount = state.trendWeeks.size.coerceAtLeast(2),
        xStartLabel = state.trendWeeks.firstOrNull()?.format(dayFormat) ?: "",
        xEndLabel = state.trendWeeks.lastOrNull()?.format(dayFormat) ?: "",
        formatY = { it.roundToInt().toString() },
        caption = "Weekly average of the days that have a resting heart rate."
    )
}

@Composable
private fun SleepChart(state: ProgressUiState) {
    val weekIndex = state.trendWeeks.withIndex().associate { it.value to it.index.toFloat() }
    val points = state.sleepHours.mapNotNull { point ->
        weekIndex[point.weekStart]?.let { SeriesPoint(it, point.value.toFloat()) }
    }
    LineChartCard(
        title = "Sleep",
        unit = "h / night",
        lines = listOf(LineSeries("Sleep", MaterialTheme.colorScheme.secondary, points)),
        xCount = state.trendWeeks.size.coerceAtLeast(2),
        xStartLabel = state.trendWeeks.firstOrNull()?.format(dayFormat) ?: "",
        xEndLabel = state.trendWeeks.lastOrNull()?.format(dayFormat) ?: "",
        formatY = { String.format(Locale.UK, "%.1f", it) },
        caption = "Weekly average sleep per night, grouped by the day you woke up."
    )
}
