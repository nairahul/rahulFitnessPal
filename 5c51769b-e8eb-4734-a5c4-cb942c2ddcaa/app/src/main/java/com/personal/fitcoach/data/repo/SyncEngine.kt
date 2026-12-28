package com.personal.fitcoach.data.repo

import android.app.Activity
import com.personal.fitcoach.domain.sync.FitnessStore
import com.personal.fitcoach.domain.sync.SyncImporter
import com.personal.fitcoach.domain.sync.SyncSource
import com.personal.fitcoach.domain.sync.SyncState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs one sync over all sources (Samsung Health first, then Health Connect).
 *
 * First run: reads all history in 30-day windows back from today, and stops after 12 empty
 * windows in a row. Later runs: the sources use change reading where the type supports it,
 * otherwise they re-read from 30 days before the last successful sync.
 *
 * A failure of one source is stored in sync_state and does not block the other source.
 */
@Singleton
class SyncEngine @Inject constructor(
    sources: Set<@JvmSuppressWildcards SyncSource>,
    private val store: FitnessStore
) {
    private val ordered: List<SyncSource> = sources.sortedBy { it.id.ordinal }
    private val mutex = Mutex()

    data class Summary(
        val added: Int,
        val updated: Int,
        val removed: Int,
        val errors: List<String>
    )

    suspend fun sync(
        activity: Activity?,
        onProgress: (String) -> Unit,
        requestHealthConnect: suspend (Set<String>) -> Set<String>
    ): Summary = mutex.withLock {
        val startedAt = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val errors = mutableListOf<String>()
        var added = 0
        var updated = 0
        var removed = 0

        for (source in ordered) {
            val previous = store.syncState(source.id.key) ?: SyncState(source = source.id.key)
            var runAdded = 0
            var runUpdated = 0
            var runRemoved = 0
            var state = previous.copy(lastAttemptMs = startedAt)

            try {
                onProgress("Checking ${source.id.label}")
                val access = source.ensureAccess(activity, requestHealthConnect)
                if (access.grantedKeys.isEmpty()) {
                    val message = access.warning ?: "No read access"
                    state = state.copy(lastError = message, lastAdded = 0, lastUpdated = 0, lastRemoved = 0)
                    store.saveSyncState(state)
                    errors += "${source.id.label}: $message"
                    continue
                }

                val warnings = mutableListOf<String>()
                access.warning?.let { warnings += it }
                val importer = SyncImporter(store)
                var token = previous.changesToken

                if (!previous.historyDone) {
                    var windowEnd = today.plusDays(1)
                    var emptyStreak = 0
                    var windows = 0
                    while (emptyStreak < EMPTY_WINDOW_LIMIT && windows < MAX_HISTORY_WINDOWS) {
                        val windowStart = windowEnd.minusDays(WINDOW_DAYS)
                        onProgress("${source.id.label}: history ${windowStart} to ${windowEnd.minusDays(1)}")
                        val batch = source.readWindow(windowStart, windowEnd)
                        val counts = importer.apply(source.id, batch)
                        runAdded += counts.added
                        runUpdated += counts.updated
                        runRemoved += counts.removed
                        batch.warning?.let { warnings += it }
                        emptyStreak = if (batch.recordCount == 0) emptyStreak + 1 else 0
                        windowEnd = windowStart
                        windows++
                    }
                    onProgress("${source.id.label}: finishing history")
                    source.finishHistory()?.let { token = it }
                } else {
                    val since = previous.lastSuccessMs ?: startedAt
                    val fromDate = Instant.ofEpochMilli(since).atZone(zone).toLocalDate().minusDays(LOOKBACK_DAYS)
                    onProgress("${source.id.label}: reading changes")
                    val batch = source.readIncremental(
                        state = state.copy(changesToken = token),
                        fromDate = fromDate,
                        endExclusive = today.plusDays(1)
                    )
                    val counts = importer.apply(source.id, batch)
                    runAdded += counts.added
                    runUpdated += counts.updated
                    runRemoved += counts.removed
                    batch.warning?.let { warnings += it }
                    batch.newChangesToken?.let { token = it }
                }

                val warningText = warnings.distinct().joinToString("; ").ifBlank { null }
                state = state.copy(
                    historyDone = true,
                    lastSuccessMs = startedAt,
                    lastError = warningText,
                    changesToken = token,
                    lastAdded = runAdded,
                    lastUpdated = runUpdated,
                    lastRemoved = runRemoved
                )
                store.saveSyncState(state)
                if (warningText != null) errors += "${source.id.label}: $warningText"
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                state = state.copy(
                    lastError = message,
                    lastAdded = runAdded,
                    lastUpdated = runUpdated,
                    lastRemoved = runRemoved
                )
                try {
                    store.saveSyncState(state)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // The error is still reported in the summary.
                }
                errors += "${source.id.label}: $message"
            }
            added += runAdded
            updated += runUpdated
            removed += runRemoved
        }

        onProgress("Done")
        Summary(added = added, updated = updated, removed = removed, errors = errors)
    }

    companion object {
        const val WINDOW_DAYS = 30L
        const val EMPTY_WINDOW_LIMIT = 12
        const val MAX_HISTORY_WINDOWS = 400
        const val LOOKBACK_DAYS = 30L
    }
}
