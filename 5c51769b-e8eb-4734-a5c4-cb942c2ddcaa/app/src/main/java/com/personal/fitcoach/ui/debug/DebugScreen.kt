package com.personal.fitcoach.ui.debug

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.personal.fitcoach.domain.FieldUsage
import com.personal.fitcoach.domain.Highlight
import com.personal.fitcoach.domain.PermissionState
import com.personal.fitcoach.domain.ProbeSnapshot
import com.personal.fitcoach.domain.SourceId
import com.personal.fitcoach.domain.SourceReport
import com.personal.fitcoach.domain.SourceStatus
import com.personal.fitcoach.domain.TypeReport
import com.personal.fitcoach.ui.components.EmptyState
import com.personal.fitcoach.ui.components.ErrorState
import com.personal.fitcoach.ui.components.LoadingState
import com.personal.fitcoach.util.TimeFormat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

private val prettyJson = Json { prettyPrint = true }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugScreen(viewModel: DebugViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val snackbarHostState = remember { SnackbarHostState() }

    // Health Connect permissions are requested through its ActivityResult contract.
    val healthConnectLauncher = rememberLauncherForActivityResult(
        contract = PermissionController.createRequestPermissionResultContract()
    ) { granted -> viewModel.onHealthConnectPermissionResult(granted) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportReport(uri) else viewModel.onExportCancelled()
    }

    LaunchedEffect(Unit) {
        if (state.phase == DebugPhase.IDLE) viewModel.load(activity)
    }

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
                    IconButton(
                        onClick = {
                            exportLauncher.launch(
                                "rahulfitnesspal-report-${TimeFormat.fileStamp(System.currentTimeMillis())}.json"
                            )
                        },
                        enabled = state.snapshot != null && !state.exporting
                    ) {
                        Icon(Icons.Default.SaveAlt, contentDescription = "Export report")
                    }
                    IconButton(
                        onClick = { viewModel.load(activity) },
                        enabled = state.phase != DebugPhase.LOADING
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reload")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (state.phase) {
                DebugPhase.IDLE, DebugPhase.LOADING -> LoadingState(
                    message = state.progress.ifBlank { "Loading" }
                )

                DebugPhase.ERROR -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center
                ) {
                    ErrorState(
                        message = state.error ?: "Unknown error",
                        onRetry = { viewModel.load(activity) }
                    )
                }

                DebugPhase.LOADED -> {
                    val snapshot = state.snapshot
                    if (snapshot == null) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.Center
                        ) {
                            EmptyState(
                                message = "No report yet. Press reload to read data.",
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    } else {
                        SnapshotContent(
                            snapshot = snapshot,
                            exporting = state.exporting,
                            onExport = {
                                exportLauncher.launch(
                                    "rahulfitnesspal-report-${TimeFormat.fileStamp(System.currentTimeMillis())}.json"
                                )
                            },
                            onOpenSamsungHealth = { activity?.let { viewModel.openSamsungHealthResolution(it) } }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SnapshotContent(
    snapshot: ProbeSnapshot,
    exporting: Boolean,
    onExport: () -> Unit,
    onOpenSamsungHealth: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "overview") {
            OverviewCard(snapshot, exporting, onExport)
        }
        snapshot.reports.forEach { report ->
            item(key = "header-${report.source.key}") {
                SourceHeaderCard(report, onOpenSamsungHealth)
            }
            items(
                items = report.types,
                key = { "type-${report.source.key}-${it.key}" }
            ) { type ->
                TypeCard(report.source, type)
            }
        }
        item(key = "footer") {
            Text(
                text = "Times are shown in the phone's time zone. Sample records in the export have " +
                    "latitude and longitude set to 0 and name and birth date removed.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun OverviewCard(snapshot: ProbeSnapshot, exporting: Boolean, onExport: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Stage 1 debug check", style = MaterialTheme.typography.titleLarge)
            Text(
                "Window: last ${snapshot.days} days",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                "Generated: ${TimeFormat.dateTime(snapshot.generatedAtMs)}",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                "Phone time zone: ${snapshot.zoneId}",
                style = MaterialTheme.typography.bodyMedium
            )
            val refused = snapshot.refusedTypes
            if (refused.isNotEmpty()) {
                Text(
                    "Permission refused: ${refused.size} " +
                        (if (refused.size == 1) "type" else "types"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(onClick = onExport, enabled = !exporting) {
                Icon(Icons.Default.SaveAlt, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (exporting) "Exporting..." else "Export report")
            }
            Text(
                "Export saves a JSON file through the system file picker. It has one sample record " +
                    "per type with latitude and longitude set to 0 and name and birth date removed.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SourceHeaderCard(report: SourceReport, onOpenSamsungHealth: () -> Unit) {
    val refusedCount = report.types.count { it.permission == PermissionState.REFUSED }
    val problem = report.status != SourceStatus.READY || refusedCount > 0
    val container = if (problem) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    val content = if (problem) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (problem) Icons.Default.Warning else Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = content
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = report.source.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = content
                )
            }
            Text(
                text = report.statusTitle,
                style = MaterialTheme.typography.titleSmall,
                color = content
            )
            report.statusDetail?.let {
                Text(text = it, style = MaterialTheme.typography.bodySmall, color = content)
            }
            if (report.canResolve) {
                Spacer(Modifier.height(4.dp))
                Button(onClick = onOpenSamsungHealth) { Text("Open Samsung Health") }
            }
        }
    }
}

@Composable
private fun TypeCard(source: SourceId, type: TypeReport) {
    var expanded by rememberSaveable(source.key, type.key) { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(type.label, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = summaryLine(type),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                PermissionChip(type.permission)
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand"
                )
            }
            if (expanded) {
                HorizontalDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TypeDetails(type)
                }
            }
        }
    }
}

private fun summaryLine(type: TypeReport): String = when {
    type.permission == PermissionState.REFUSED -> "Permission refused"
    !type.readSupported && type.permission == PermissionState.GRANTED -> "Permission only"
    type.error != null -> "Error"
    type.recordCount == null -> "Not read"
    type.recordCount == 0 -> "No records in window"
    type.recordCount == 1 -> "1 record"
    else -> "${type.recordCount} records"
}

@Composable
private fun TypeDetails(type: TypeReport) {
    if (!type.readSupported) {
        Text(
            text = type.note ?: "No read call exists for this type.",
            style = MaterialTheme.typography.bodySmall
        )
        return
    }
    if (type.permission == PermissionState.REFUSED || type.permission == PermissionState.NOT_REQUESTED) {
        Text(
            text = type.error ?: "Permission not granted",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
        type.note?.let { NoteText(it) }
        return
    }
    type.error?.let {
        Text(
            text = "Read failed: $it",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
    }
    type.note?.let { NoteText(it) }

    val count = type.recordCount ?: 0
    if (count == 0) {
        EmptyState("No records in the last 30 days.")
        return
    }

    Text("Records: $count", style = MaterialTheme.typography.bodyMedium)
    type.firstStartMs?.let {
        Text("First: ${TimeFormat.dateTime(it)}", style = MaterialTheme.typography.bodyMedium)
    }
    type.lastEndMs?.let {
        Text("Last: ${TimeFormat.dateTime(it)}", style = MaterialTheme.typography.bodyMedium)
    }

    if (type.highlights.isNotEmpty()) {
        SectionTitle("Latest exercise session")
        type.highlights.forEach { highlight -> HighlightRow(highlight) }
    }

    SectionTitle("Source device")
    if (type.devices.isEmpty()) {
        EmptyState("Not available. The source gives no device for this type.")
    } else {
        type.devices.forEach { device ->
            Text("· $device", style = MaterialTheme.typography.bodyMedium)
        }
    }

    SectionTitle("Populated fields (${type.fields.size})")
    if (type.fields.isEmpty()) {
        EmptyState("No populated fields.")
    } else {
        type.fields.forEach { field -> FieldRow(field) }
    }

    type.sample?.let { sample ->
        SectionTitle("Sample record (sanitized): ${sample.label}")
        val pretty = remember(sample.json) { prettyJson.encodeToString(JsonObject.serializer(), sample.json) }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 320.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
        ) {
            Text(
                text = pretty,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(8.dp)
            )
        }
    }
}

@Composable
private fun NoteText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun HighlightRow(highlight: Highlight) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = highlight.label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = highlight.value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun FieldRow(field: FieldUsage) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = field.path,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = field.populated.toString(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PermissionChip(state: PermissionState) {
    val container: Color
    val content: Color
    when (state) {
        PermissionState.GRANTED -> {
            container = MaterialTheme.colorScheme.secondaryContainer
            content = MaterialTheme.colorScheme.onSecondaryContainer
        }
        PermissionState.REFUSED -> {
            container = MaterialTheme.colorScheme.errorContainer
            content = MaterialTheme.colorScheme.onErrorContainer
        }
        else -> {
            container = MaterialTheme.colorScheme.surfaceVariant
            content = MaterialTheme.colorScheme.onSurfaceVariant
        }
    }
    Surface(color = container, shape = RoundedCornerShape(50)) {
        Text(
            text = state.label,
            style = MaterialTheme.typography.labelSmall,
            color = content,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
