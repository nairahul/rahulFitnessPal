package com.personal.fitcoach.ui.feed

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.personal.fitcoach.data.repo.ActivityRepository
import com.personal.fitcoach.data.repo.SyncEngine
import com.personal.fitcoach.data.thumbs.RouteThumbnailStore
import com.personal.fitcoach.domain.SourceId
import com.personal.fitcoach.domain.sync.ActivityRow
import com.personal.fitcoach.domain.sync.FitnessStore
import com.personal.fitcoach.domain.sync.SyncState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject

/** Date range filter of the Feed. */
sealed interface DateFilter {
    data object All : DateFilter
    data class LastDays(val days: Int) : DateFilter
    data class Custom(val fromMs: Long, val toMs: Long, val label: String) : DateFilter

    /** Returns [fromMs, toMs) for the query. Null means no limit on that side. */
    fun range(nowMs: Long, zone: ZoneId): Pair<Long?, Long?> = when (this) {
        All -> null to null
        is LastDays -> {
            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            val from = today.minusDays(days - 1L).atStartOfDay(zone).toInstant().toEpochMilli()
            from to null
        }
        is Custom -> fromMs to toMs
    }
}

data class FeedUiState(
    val syncing: Boolean = false,
    val progress: String = "",
    /** Health Connect permissions the screen must request with its ActivityResultLauncher. */
    val pendingHealthConnectPermissions: Set<String>? = null,
    val syncStates: List<SyncState> = emptyList(),
    val activities: List<ActivityRow> = emptyList(),
    val types: List<String> = emptyList(),
    val typeFilter: String? = null,
    val dateFilter: DateFilter = DateFilter.All,
    val limit: Int = PAGE_SIZE,
    val hasMore: Boolean = false,
    /** Activity id to thumbnail file path (only for activities with a route). */
    val thumbnails: Map<Long, String> = emptyMap(),
    val message: String? = null
) {
    val lastSyncMs: Long? get() = syncStates.mapNotNull { it.lastSuccessMs }.maxOrNull()
    val added: Int get() = syncStates.sumOf { it.lastAdded }
    val updated: Int get() = syncStates.sumOf { it.lastUpdated }
    val removed: Int get() = syncStates.sumOf { it.lastRemoved }
    val errors: List<String>
        get() = syncStates
            .filter { it.lastError?.isNotBlank() == true }
            .map { "${sourceLabel(it.source)}: ${it.lastError}" }
    val hasSynced: Boolean get() = syncStates.any { it.historyDone }
    val hasActiveFilter: Boolean get() = typeFilter != null || dateFilter != DateFilter.All

    private fun sourceLabel(key: String): String =
        SourceId.entries.firstOrNull { it.key == key }?.label ?: key

    companion object {
        const val PAGE_SIZE = 20
    }
}

@HiltViewModel
class FeedViewModel @Inject constructor(
    private val syncEngine: SyncEngine,
    private val store: FitnessStore,
    private val repository: ActivityRepository,
    private val thumbnailStore: RouteThumbnailStore
) : ViewModel() {

    private data class Query(val type: String?, val fromMs: Long?, val toMs: Long?, val limit: Int)
    private data class FeedPage(val rows: List<ActivityRow>, val limit: Int)
    private data class Local(
        val syncing: Boolean = false,
        val progress: String = "",
        val pendingHealthConnectPermissions: Set<String>? = null,
        val typeFilter: String? = null,
        val dateFilter: DateFilter = DateFilter.All,
        val message: String? = null
    )

    private val local = MutableStateFlow(Local())
    private val query = MutableStateFlow(Query(null, null, null, FeedUiState.PAGE_SIZE))
    private val thumbs = MutableStateFlow<Map<Long, String>>(emptyMap())
    private val requestedThumbs = MutableStateFlow<Set<Long>>(emptySet())
    private var permissionResult: CompletableDeferred<Set<String>>? = null

    private val feedFlow: Flow<FeedPage> = query.flatMapLatest { q ->
        repository.observeFeed(q.type, q.fromMs, q.toMs, q.limit)
            .map { rows -> FeedPage(rows, q.limit) }
    }

    val uiState: StateFlow<FeedUiState> = combine(
        store.observeSyncStates(),
        repository.observeTypes(),
        feedFlow,
        local,
        thumbs
    ) { states, types, page, l, thumbMap ->
        FeedUiState(
            syncing = l.syncing,
            progress = l.progress,
            pendingHealthConnectPermissions = l.pendingHealthConnectPermissions,
            syncStates = states,
            activities = page.rows,
            types = types,
            typeFilter = l.typeFilter,
            dateFilter = l.dateFilter,
            limit = page.limit,
            hasMore = page.rows.size >= page.limit,
            thumbnails = thumbMap,
            message = l.message
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FeedUiState())

    init {
        // Make a route thumbnail for each new activity of the current page.
        viewModelScope.launch {
            feedFlow.collect { page ->
                val missing = page.rows.filter { it.hasRoute && it.id !in requestedThumbs.value }
                if (missing.isEmpty()) return@collect
                requestedThumbs.update { ids -> ids + missing.map { it.id } }
                launch(Dispatchers.IO) {
                    for (row in missing) {
                        val path = try {
                            thumbnailStore.thumbnailPath(row.id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            null
                        }
                        if (path != null) {
                            thumbs.update { map -> map + (row.id to path) }
                        }
                    }
                }
            }
        }
    }

    /** Runs one sync. Samsung Health may show its own permission popup; Health Connect does not. */
    fun sync(activity: Activity?) {
        if (local.value.syncing) return
        permissionResult = null
        viewModelScope.launch {
            local.update {
                it.copy(
                    syncing = true,
                    progress = "Starting",
                    pendingHealthConnectPermissions = null,
                    message = null
                )
            }
            try {
                val summary = syncEngine.sync(
                    activity = activity,
                    onProgress = { text -> local.update { it.copy(progress = text) } },
                    requestHealthConnect = { permissions ->
                        val deferred = CompletableDeferred<Set<String>>()
                        permissionResult = deferred
                        local.update { it.copy(pendingHealthConnectPermissions = permissions) }
                        val granted = deferred.await()
                        local.update { it.copy(pendingHealthConnectPermissions = null) }
                        granted
                    }
                )
                val text = buildString {
                    append("Sync done: ${summary.added} added, ${summary.updated} updated")
                    if (summary.removed > 0) append(", ${summary.removed} removed")
                    if (summary.errors.isNotEmpty()) append(". Errors: ${summary.errors.size}")
                }
                local.update { it.copy(syncing = false, progress = "", message = text) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                local.update {
                    it.copy(
                        syncing = false,
                        progress = "",
                        message = "Sync failed: ${t.message ?: t.javaClass.simpleName}"
                    )
                }
            } finally {
                local.update {
                    it.copy(syncing = false, progress = "", pendingHealthConnectPermissions = null)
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

    fun setTypeFilter(type: String?) {
        local.update { it.copy(typeFilter = type) }
        requery()
    }

    fun setDateFilter(filter: DateFilter) {
        local.update { it.copy(dateFilter = filter) }
        requery()
    }

    /** Loads the next page when the list is near its end. */
    fun loadMore() {
        val current = query.value
        if (current.limit > uiState.value.activities.size) return
        query.update { it.copy(limit = it.limit + FeedUiState.PAGE_SIZE) }
    }

    private fun requery() {
        val l = local.value
        val (fromMs, toMs) = l.dateFilter.range(System.currentTimeMillis(), ZoneId.systemDefault())
        query.update { it.copy(type = l.typeFilter, fromMs = fromMs, toMs = toMs, limit = FeedUiState.PAGE_SIZE) }
    }

    fun showMessage(text: String) {
        local.update { it.copy(message = text) }
    }

    fun clearMessage() {
        local.update { it.copy(message = null) }
    }
}
