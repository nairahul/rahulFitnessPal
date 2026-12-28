package com.personal.fitcoach.ui.debug

import android.app.Activity
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personal.fitcoach.data.report.ReportExporter
import com.personal.fitcoach.domain.FitnessDataSource
import com.personal.fitcoach.domain.PermissionState
import com.personal.fitcoach.domain.ProbeSnapshot
import com.personal.fitcoach.domain.SourceId
import com.personal.fitcoach.domain.SourceReport
import com.personal.fitcoach.domain.SourceStatus
import com.personal.fitcoach.domain.report.ReportJson
import com.personal.fitcoach.util.TimeFormat
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject

enum class DebugPhase { IDLE, LOADING, LOADED, ERROR }

data class DebugUiState(
    val phase: DebugPhase = DebugPhase.IDLE,
    val progress: String = "",
    val snapshot: ProbeSnapshot? = null,
    val error: String? = null,
    /** Health Connect permissions the screen must request with its ActivityResultLauncher. */
    val pendingHealthConnectPermissions: Set<String>? = null,
    val exporting: Boolean = false,
    val message: String? = null
)

@HiltViewModel
class DebugViewModel @Inject constructor(
    dataSources: Set<@JvmSuppressWildcards FitnessDataSource>,
    private val exporter: ReportExporter
) : ViewModel() {

    private val ordered: List<FitnessDataSource> = dataSources.sortedBy { it.id.ordinal }

    private val _uiState = MutableStateFlow(DebugUiState())
    val uiState: StateFlow<DebugUiState> = _uiState.asStateFlow()

    private var job: Job? = null
    private var permissionResult: CompletableDeferred<Set<String>>? = null

    /** Requests access where needed and reads the last [WINDOW_DAYS] days from every source. */
    fun load(activity: Activity?) {
        job?.cancel()
        permissionResult = null
        job = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    phase = DebugPhase.LOADING,
                    progress = "Starting",
                    error = null,
                    pendingHealthConnectPermissions = null
                )
            }
            try {
                val reports = mutableListOf<SourceReport>()
                for (source in ordered) {
                    _uiState.update { it.copy(progress = "Reading ${source.id.label} and asking for permissions") }
                    var report = source.probe(activity, WINDOW_DAYS)
                    if (report.status == SourceStatus.NEEDS_PERMISSION) {
                        val deferred = CompletableDeferred<Set<String>>()
                        permissionResult = deferred
                        _uiState.update { it.copy(pendingHealthConnectPermissions = report.missingPermissions) }
                        deferred.await()
                        _uiState.update {
                            it.copy(
                                pendingHealthConnectPermissions = null,
                                progress = "Reading ${source.id.label}"
                            )
                        }
                        report = source.probe(null, WINDOW_DAYS)
                        if (report.status == SourceStatus.NEEDS_PERMISSION) {
                            report = asRefused(report)
                        }
                    }
                    reports += report
                }
                val now = System.currentTimeMillis()
                val zone = ZoneId.systemDefault()
                val at = Instant.ofEpochMilli(now)
                val snapshot = ProbeSnapshot(
                    generatedAtMs = now,
                    zoneId = TimeFormat.zoneLabel(zone, at),
                    zoneOffsetMinutes = TimeFormat.offsetMinutes(zone, at),
                    days = WINDOW_DAYS,
                    reports = reports
                )
                _uiState.update {
                    it.copy(
                        phase = DebugPhase.LOADED,
                        snapshot = snapshot,
                        progress = "",
                        pendingHealthConnectPermissions = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        phase = DebugPhase.ERROR,
                        error = t.message ?: t.javaClass.simpleName,
                        progress = "",
                        pendingHealthConnectPermissions = null
                    )
                }
            }
        }
    }

    /** Called by the screen when the Health Connect permission screen returns. */
    fun onHealthConnectPermissionResult(granted: Set<String>) {
        val deferred = permissionResult ?: return
        permissionResult = null
        deferred.complete(granted)
    }

    /** Samsung Health only: opens the install or update screen when the SDK offers one. */
    fun openSamsungHealthResolution(activity: Activity) {
        val source = ordered.firstOrNull { it.id == SourceId.SAMSUNG_HEALTH } ?: return
        val opened = source.resolve(activity)
        _uiState.update {
            it.copy(
                message = if (opened) {
                    "Finish the Samsung Health screen, then press reload."
                } else {
                    "No Samsung Health screen is available for this problem."
                }
            )
        }
    }

    fun exportReport(uri: Uri) {
        val snapshot = _uiState.value.snapshot ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(exporting = true) }
            val content = ReportJson.encode(snapshot)
            val result = exporter.write(uri, content)
            _uiState.update {
                it.copy(
                    exporting = false,
                    message = result.fold(
                        onSuccess = { "Report saved (${content.length} characters)." },
                        onFailure = { error -> "Export failed: ${error.message ?: error.javaClass.simpleName}" }
                    )
                )
            }
        }
    }

    fun onExportCancelled() {
        _uiState.update { it.copy(message = "Export cancelled.") }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    /** After the Health Connect screen closes, anything still missing counts as refused. */
    private fun asRefused(report: SourceReport): SourceReport {
        val types = report.types.map { type ->
            if (type.permission == PermissionState.NOT_REQUESTED) {
                type.copy(permission = PermissionState.REFUSED, error = type.error ?: "Permission refused")
            } else {
                type
            }
        }
        val refused = types.filter { it.permission == PermissionState.REFUSED }
        return report.copy(
            status = SourceStatus.READY,
            statusTitle = "Permission refused for ${refused.size} of ${types.size} types",
            statusDetail = "Refused: ${refused.joinToString { it.label }}. Other types are not blocked.",
            missingPermissions = emptySet(),
            types = types
        )
    }

    companion object {
        const val WINDOW_DAYS = 30
    }
}
