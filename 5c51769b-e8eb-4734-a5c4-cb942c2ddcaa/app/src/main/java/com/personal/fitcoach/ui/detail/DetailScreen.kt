package com.personal.fitcoach.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.fitcoach.data.repo.ActivityDetail
import com.personal.fitcoach.domain.SourceId
import com.personal.fitcoach.domain.track.ActivityLabels
import com.personal.fitcoach.domain.track.KmSplit
import com.personal.fitcoach.domain.track.ZoneSummary
import com.personal.fitcoach.ui.components.EmptyState
import com.personal.fitcoach.ui.components.LoadingState
import com.personal.fitcoach.util.TimeFormat
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    onBack: () -> Unit,
    onAnalyseRun: () -> Unit,
    viewModel: DetailViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val activity = state.activity

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearMessage()
    }

    val title = if (activity == null) {
        "Activity"
    } else {
        ActivityLabels.title(state.draft.title, activity.customTitle, activity.type, activity.start)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        val modifier = Modifier
            .fillMaxSize()
            .padding(padding)
        when {
            state.loading -> LoadingState(message = "Loading activity", modifier = modifier)
            activity == null -> Column(
                modifier = modifier.verticalScroll(rememberScrollState())
            ) {
                EmptyState(
                    message = state.error ?: "Activity not found.",
                    modifier = Modifier.padding(16.dp)
                )
            }
            else -> DetailContent(
                state = state,
                activity = activity,
                viewModel = viewModel,
                onAnalyseRun = onAnalyseRun,
                modifier = modifier
            )
        }
    }
}

@Composable
private fun DetailContent(
    state: DetailUiState,
    activity: ActivityDetail,
    viewModel: DetailViewModel,
    onAnalyseRun: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "meta") { MetaLine(activity) }

        item(key = "analyse") {
            Button(
                onClick = {
                    viewModel.requestRunAnalysis()
                    onAnalyseRun()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Analyse this run")
            }
        }

        if (activity.route.size >= 2) {
            item(key = "map") { RouteMapCard(points = activity.route) }
        }

        val stats = buildStats(activity)
        if (stats.isNotEmpty()) {
            item(key = "stats") { StatGrid(stats) }
        }

        val splits = state.analysis.splits
        if (splits.isNotEmpty()) {
            item(key = "splits") { SplitsCard(splits) }
        }

        val charts = state.analysis.charts
        if (charts != null) {
            val chartModels = buildChartModels(charts)
            if (chartModels.isNotEmpty()) {
                item(key = "charts-title") {
                    Text("Charts", style = MaterialTheme.typography.titleMedium)
                }
                items(items = chartModels, key = { it.title }) { model ->
                    ChartCard(model)
                }
            }
        }

        val zones = state.analysis.zones
        if (zones != null && zones.totalMs > 0L) {
            item(key = "zones") {
                ZonesCard(
                    zones = zones,
                    maxHr = state.maxHr,
                    isOverride = state.maxHrIsOverride,
                    age = state.age
                )
            }
        }

        item(key = "notes") {
            NotesCard(
                draft = state.draft,
                dirty = state.noteDirty,
                saving = state.saving,
                justSaved = state.justSaved,
                defaultTitle = ActivityLabels.defaultTitle(activity.type, activity.start),
                onTitleChange = viewModel::onTitleChange,
                onNotesChange = viewModel::onNotesChange,
                onEffortChange = viewModel::onEffortChange,
                onEffortClear = viewModel::onEffortClear,
                onFeelingChange = viewModel::onFeelingChange,
                onShoesChange = viewModel::onShoesChange,
                onSave = viewModel::saveNote
            )
        }
    }
}

@Composable
private fun MetaLine(activity: ActivityDetail) {
    val sourceLabel = SourceId.entries.firstOrNull { it.key == activity.source }?.label ?: activity.source
    val parts = buildList {
        add(TimeFormat.dateTime(activity.start))
        add(sourceLabel)
        activity.deviceName?.takeIf { it.isNotBlank() }?.let { add(it) }
    }
    Text(
        text = parts.joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

private data class Stat(val label: String, val value: String)

private fun buildStats(activity: ActivityDetail): List<Stat> = buildList {
    val durationMs = activity.activeDurationMs?.takeIf { it > 0L } ?: (activity.end - activity.start)
    val totalMs = activity.end - activity.start
    activity.distanceM?.takeIf { it > 0.0 }?.let {
        add(Stat("Distance", ActivityLabels.formatDistanceKm(it)))
    }
    if (durationMs > 0L) add(Stat("Active time", TimeFormat.durationShort(durationMs)))
    if (totalMs > 0L && totalMs != durationMs) add(Stat("Total time", TimeFormat.durationShort(totalMs)))
    if (ActivityLabels.isCycling(activity.type)) {
        ActivityLabels.speedKmh(durationMs, activity.distanceM)?.let {
            add(Stat("Avg speed", ActivityLabels.formatSpeed(it)))
        }
    } else {
        ActivityLabels.paceSecPerKm(durationMs, activity.distanceM)?.let {
            add(Stat("Avg pace", ActivityLabels.formatPace(it)))
        }
    }
    activity.avgHr?.let { add(Stat("Avg HR", "${TimeFormat.decimal(it)} bpm")) }
    activity.maxHr?.let { add(Stat("Max HR", "${TimeFormat.decimal(it)} bpm")) }
    activity.calories?.let { add(Stat("Calories", "${TimeFormat.decimal(it)} kcal")) }
    activity.elevationGainM?.takeIf { it > 0.0 }?.let {
        add(Stat("Elevation gain", "${TimeFormat.decimal(it)} m"))
    }
    activity.avgCadence?.takeIf { it > 0.0 }?.let { cadence ->
        val unit = cadenceUnit(activity.type)
        add(
            Stat(
                "Avg cadence",
                if (unit.isEmpty()) TimeFormat.decimal(cadence) else "${TimeFormat.decimal(cadence)} $unit"
            )
        )
    }
}

private fun cadenceUnit(type: String): String = when {
    ActivityLabels.isCycling(type) -> "rpm"
    ActivityLabels.isRunOrWalkType(type) -> "spm"
    else -> ""
}

@Composable
private fun StatGrid(stats: List<Stat>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        stats.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pair.forEach { stat ->
                    StatCell(stat, Modifier.weight(1f))
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StatCell(stat: Stat, modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = stat.label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = stat.value,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SplitsCard(splits: List<KmSplit>) {
    val headerStyle = MaterialTheme.typography.labelSmall
    val headerColor = MaterialTheme.colorScheme.onSurfaceVariant
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Splits", style = MaterialTheme.typography.titleMedium)
            Row(modifier = Modifier.fillMaxWidth()) {
                Text("Km", style = headerStyle, color = headerColor, modifier = Modifier.weight(1.0f))
                Text("Pace", style = headerStyle, color = headerColor, modifier = Modifier.weight(1.2f))
                Text("Avg HR", style = headerStyle, color = headerColor, modifier = Modifier.weight(1.0f))
                Text("Elev", style = headerStyle, color = headerColor, modifier = Modifier.weight(1.0f))
            }
            HorizontalDivider()
            splits.forEach { split ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = splitLabel(split),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1.0f)
                    )
                    Text(
                        text = ActivityLabels.formatPace(split.paceSecPerKm).removeSuffix(" /km"),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1.2f)
                    )
                    Text(
                        text = split.avgHr?.let { TimeFormat.decimal(it) } ?: "–",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1.0f)
                    )
                    Text(
                        text = split.elevationChangeM?.let { formatElevation(it) } ?: "–",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1.0f)
                    )
                }
            }
            Text(
                text = "Avg HR in bpm. Elevation change in metres. Pauses are not counted.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun splitLabel(split: KmSplit): String =
    if (split.isPartial) {
        String.format(Locale.UK, "%.2f km", split.distanceM / 1000.0)
    } else {
        "${split.index} km"
    }

private fun formatElevation(meters: Double): String =
    if (meters > 0.0) {
        String.format(Locale.UK, "+%.0f m", meters)
    } else {
        String.format(Locale.UK, "%.0f m", meters)
    }

@Composable
private fun ZonesCard(
    zones: ZoneSummary,
    maxHr: Int,
    isOverride: Boolean,
    age: Int
) {
    val zoneColors = listOf(
        Color(0xFF64B5F6),
        Color(0xFF4CAF50),
        Color(0xFFFFC107),
        Color(0xFFFF9800),
        Color(0xFFE53935)
    )
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Heart rate zones", style = MaterialTheme.typography.titleMedium)
            Text(
                text = if (isOverride) {
                    "Max HR $maxHr bpm (set in Settings)"
                } else {
                    "Max HR $maxHr bpm (estimate from age $age: 220 − age)"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            zones.zones.forEachIndexed { index, zone ->
                val fraction = if (zones.totalMs > 0L) {
                    (zone.durationMs.toFloat() / zones.totalMs).coerceIn(0f, 1f)
                } else {
                    0f
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Z${zone.zone}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.width(22.dp)
                    )
                    Text(
                        text = "${zone.lowerPct}–${zone.upperPct}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(52.dp)
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(14.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fraction)
                                .clip(RoundedCornerShape(7.dp))
                                .background(zoneColors[index])
                        )
                    }
                    Column(
                        modifier = Modifier.width(64.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        Text(
                            text = TimeFormat.durationShort(zone.durationMs),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = "${zones.percent(index).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (zones.belowFirstZoneMs > 0L) {
                Text(
                    text = "Below 50% of max HR: ${TimeFormat.durationShort(zones.belowFirstZoneMs)} (not in a zone)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotesCard(
    draft: NoteDraft,
    dirty: Boolean,
    saving: Boolean,
    justSaved: Boolean,
    defaultTitle: String,
    onTitleChange: (String) -> Unit,
    onNotesChange: (String) -> Unit,
    onEffortChange: (Int) -> Unit,
    onEffortClear: () -> Unit,
    onFeelingChange: (String) -> Unit,
    onShoesChange: (String) -> Unit,
    onSave: () -> Unit
) {
    val feelings = listOf("Great", "Good", "Okay", "Tired", "Bad")
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Your notes", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = draft.title,
                onValueChange = onTitleChange,
                label = { Text("Title") },
                placeholder = { Text(defaultTitle) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = draft.notes,
                onValueChange = onNotesChange,
                label = { Text("Notes") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Effort",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = draft.effort?.let { "$it / 10" } ?: "Not set",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (draft.effort != null) {
                    TextButton(onClick = onEffortClear) { Text("Clear") }
                }
            }
            Slider(
                value = (draft.effort ?: 5).toFloat(),
                onValueChange = { onEffortChange(it.roundToInt().coerceIn(1, 10)) },
                valueRange = 1f..10f,
                steps = 8,
                modifier = Modifier.fillMaxWidth()
            )
            Text("Feeling", style = MaterialTheme.typography.bodyMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                feelings.forEach { feeling ->
                    FilterChip(
                        selected = draft.feeling == feeling,
                        onClick = { onFeelingChange(feeling) },
                        label = { Text(feeling) }
                    )
                }
                val custom = draft.feeling?.takeIf { it !in feelings }
                if (custom != null) {
                    FilterChip(
                        selected = true,
                        onClick = { onFeelingChange(custom) },
                        label = { Text(custom) }
                    )
                }
            }
            OutlinedTextField(
                value = draft.shoes,
                onValueChange = onShoesChange,
                label = { Text("Shoes") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onSave,
                    enabled = dirty && !saving,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (saving) "Saving..." else "Save")
                }
                if (justSaved && !dirty) {
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "Saved",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}
