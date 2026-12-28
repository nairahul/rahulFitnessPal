package com.personal.fitcoach.ui.feed

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DirectionsBike
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Hiking
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pool
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.fitcoach.domain.SourceId
import com.personal.fitcoach.domain.sync.ActivityRow
import com.personal.fitcoach.domain.track.ActivityLabels
import com.personal.fitcoach.util.TimeFormat
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val chipDateFormat = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.UK)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(
    onOpenDetail: (Long) -> Unit,
    onOpenDebug: () -> Unit,
    viewModel: FeedViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val snackbarHostState = remember { SnackbarHostState() }
    var showCustomRange by rememberSaveable { mutableStateOf(false) }

    val healthConnectLauncher = rememberLauncherForActivityResult(
        contract = PermissionController.createRequestPermissionResultContract()
    ) { granted -> viewModel.onHealthConnectPermissionResult(granted) }

    LaunchedEffect(state.pendingHealthConnectPermissions) {
        val missing = state.pendingHealthConnectPermissions ?: return@LaunchedEffect
        healthConnectLauncher.launch(missing)
    }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearMessage()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("RahulFitnessPal") },
                actions = {
                    IconButton(onClick = onOpenDebug) {
                        Icon(Icons.Default.BugReport, contentDescription = "Debug report")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        FeedList(
            state = state,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            onSync = { viewModel.sync(activity) },
            onOpenSamsungHealth = {
                if (!openSamsungHealth(context)) {
                    viewModel.showMessage("Samsung Health is not installed.")
                }
            },
            onOpenDetail = onOpenDetail,
            onTypeFilter = viewModel::setTypeFilter,
            onDateFilter = viewModel::setDateFilter,
            onOpenCustomRange = { showCustomRange = true },
            onLoadMore = viewModel::loadMore
        )
    }

    if (showCustomRange) {
        DateRangeDialog(
            initial = state.dateFilter as? DateFilter.Custom,
            onDismiss = { showCustomRange = false },
            onApply = { filter ->
                viewModel.setDateFilter(filter)
                showCustomRange = false
            }
        )
    }
}

@Composable
private fun FeedList(
    state: FeedUiState,
    modifier: Modifier,
    onSync: () -> Unit,
    onOpenSamsungHealth: () -> Unit,
    onOpenDetail: (Long) -> Unit,
    onTypeFilter: (String?) -> Unit,
    onDateFilter: (DateFilter) -> Unit,
    onOpenCustomRange: () -> Unit,
    onLoadMore: () -> Unit
) {
    val listState = rememberLazyListState()
    val shouldLoadMore by remember(state.hasMore) {
        derivedStateOf {
            if (!state.hasMore) {
                false
            } else {
                val info = listState.layoutInfo
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 4
            }
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) onLoadMore()
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "sync") {
            SyncCard(
                state = state,
                onSync = onSync,
                onOpenSamsungHealth = onOpenSamsungHealth
            )
        }
        item(key = "filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TypeFilterRow(
                    types = state.types,
                    selected = state.typeFilter,
                    onSelect = onTypeFilter
                )
                DateFilterRow(
                    filter = state.dateFilter,
                    onSelect = onDateFilter,
                    onOpenCustom = onOpenCustomRange
                )
                val custom = state.dateFilter as? DateFilter.Custom
                if (custom != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Dates: ${custom.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { onDateFilter(DateFilter.All) }) { Text("Clear") }
                    }
                }
            }
        }
        item(key = "title") {
            Text("Recent activities", style = MaterialTheme.typography.titleMedium)
        }
        if (state.activities.isEmpty()) {
            item(key = "empty") {
                Text(
                    text = when {
                        state.syncing -> "Reading history..."
                        state.hasActiveFilter -> "No activities match these filters."
                        state.hasSynced -> "No activities stored yet."
                        else -> "No activities yet. Press Sync to read your history."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(items = state.activities, key = { it.id }) { row ->
                ActivityCard(
                    row = row,
                    thumbnailPath = state.thumbnails[row.id],
                    onClick = { onOpenDetail(row.id) }
                )
            }
            if (state.hasMore) {
                item(key = "load-more") {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
    }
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
                label = { Text(RecordParsersBridge.pretty(type)) }
            )
        }
    }
}

@Composable
private fun DateFilterRow(
    filter: DateFilter,
    onSelect: (DateFilter) -> Unit,
    onOpenCustom: () -> Unit
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "any") {
            FilterChip(
                selected = filter is DateFilter.All,
                onClick = { onSelect(DateFilter.All) },
                label = { Text("Any time") }
            )
        }
        items(items = listOf(7, 30, 90), key = { it }) { days ->
            FilterChip(
                selected = filter is DateFilter.LastDays && filter.days == days,
                onClick = { onSelect(DateFilter.LastDays(days)) },
                label = { Text("$days days") }
            )
        }
        item(key = "custom") {
            FilterChip(
                selected = filter is DateFilter.Custom,
                onClick = onOpenCustom,
                label = { Text("Custom…") }
            )
        }
    }
}

/** Small bridge so the screen does not depend on the sync parser directly. */
private object RecordParsersBridge {
    fun pretty(type: String): String =
        com.personal.fitcoach.domain.sync.RecordParsers.prettyType(type)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateRangeDialog(
    initial: DateFilter.Custom?,
    onDismiss: () -> Unit,
    onApply: (DateFilter.Custom) -> Unit
) {
    val zone = remember { ZoneId.systemDefault() }
    val pickerState = rememberDateRangePickerState(
        initialSelectedStartDateMillis = initial?.let { toPickerMillis(it.fromMs, zone) },
        initialSelectedEndDateMillis = initial?.let { toPickerMillis(it.toMs - 1, zone) }
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val startMillis = pickerState.selectedStartDateMillis ?: return@TextButton
                    val endMillis = pickerState.selectedEndDateMillis ?: startMillis
                    val fromDate = Instant.ofEpochMilli(startMillis).atZone(ZoneOffset.UTC).toLocalDate()
                    val toDate = Instant.ofEpochMilli(endMillis).atZone(ZoneOffset.UTC).toLocalDate()
                    val fromMs = fromDate.atStartOfDay(zone).toInstant().toEpochMilli()
                    val toMs = toDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val label = "${chipDateFormat.format(fromDate)} – ${chipDateFormat.format(toDate)}"
                    onApply(DateFilter.Custom(fromMs = fromMs, toMs = toMs, label = label))
                },
                enabled = pickerState.selectedStartDateMillis != null
            ) { Text("Apply") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    ) {
        DateRangePicker(
            state = pickerState,
            showModeToggle = false,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )
    }
}

private fun toPickerMillis(epochMs: Long, zone: ZoneId): Long =
    Instant.ofEpochMilli(epochMs)
        .atZone(zone)
        .toLocalDate()
        .atStartOfDay(ZoneOffset.UTC)
        .toInstant()
        .toEpochMilli()

@Composable
private fun SyncCard(
    state: FeedUiState,
    onSync: () -> Unit,
    onOpenSamsungHealth: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onSync,
                enabled = !state.syncing,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Sync, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (state.syncing) "Syncing..." else "Sync")
            }
            if (state.syncing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = state.progress.ifBlank { "Syncing" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = "Last sync: " + (state.lastSyncMs?.let { TimeFormat.dateTime(it) } ?: "Never"),
                style = MaterialTheme.typography.bodyMedium
            )
            if (state.hasSynced) {
                Text(
                    text = buildString {
                        append("Last run: ${state.added} added, ${state.updated} updated")
                        if (state.removed > 0) append(", ${state.removed} removed")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (state.errors.isNotEmpty()) {
                Text(
                    text = "Errors",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium
                )
                state.errors.forEach { error ->
                    Text(
                        text = "· $error",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            OutlinedButton(onClick = onOpenSamsungHealth, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.OpenInNew, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Open Samsung Health")
            }
            Text(
                text = "Hint: sync your watch there first.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ActivityCard(
    row: ActivityRow,
    thumbnailPath: String?,
    onClick: () -> Unit
) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = iconForType(row.type),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = ActivityLabels.title(row.noteTitle, row.customTitle, row.type, row.start),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    text = TimeFormat.dateTime(row.start),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val durationMs = row.activeDurationMs ?: (row.end - row.start)
                val primary = buildList {
                    row.distanceM?.takeIf { it > 0.0 }?.let { add(ActivityLabels.formatDistanceKm(it)) }
                    if (durationMs > 0L) add(TimeFormat.durationShort(durationMs))
                }
                if (primary.isNotEmpty()) {
                    Text(
                        text = primary.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                val secondary = buildList {
                    if (ActivityLabels.isCycling(row.type)) {
                        ActivityLabels.speedKmh(durationMs, row.distanceM)?.let { add(ActivityLabels.formatSpeed(it)) }
                    } else {
                        ActivityLabels.paceSecPerKm(durationMs, row.distanceM)?.let { add(ActivityLabels.formatPace(it)) }
                    }
                    row.avgHr?.let { add("${TimeFormat.decimal(it)} bpm") }
                }
                if (secondary.isNotEmpty()) {
                    Text(
                        text = secondary.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (thumbnailPath != null) {
                val bitmap = remember(thumbnailPath) { decodeThumbnail(thumbnailPath) }
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = "Route thumbnail",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(76.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                }
            }
        }
    }
}

private fun decodeThumbnail(path: String): ImageBitmap? =
    try {
        BitmapFactory.decodeFile(path)?.asImageBitmap()
    } catch (_: Throwable) {
        null
    }

private fun iconForType(type: String): ImageVector {
    val t = type.uppercase()
    return when {
        t.contains("BIK") || t.contains("CYCL") -> Icons.Default.DirectionsBike
        t.contains("SWIM") -> Icons.Default.Pool
        t.contains("WALK") -> Icons.Default.DirectionsWalk
        t.contains("HIK") -> Icons.Default.Hiking
        t.contains("RUN") || t.contains("TREADMILL") -> Icons.Default.DirectionsRun
        t.contains("YOGA") || t.contains("PILATES") || t.contains("STRETCH") -> Icons.Default.SelfImprovement
        else -> Icons.Default.FitnessCenter
    }
}

private fun openSamsungHealth(context: Context): Boolean {
    val intent = context.packageManager.getLaunchIntentForPackage("com.sec.android.app.shealth")
        ?: return false
    return try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (t: Throwable) {
        false
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
