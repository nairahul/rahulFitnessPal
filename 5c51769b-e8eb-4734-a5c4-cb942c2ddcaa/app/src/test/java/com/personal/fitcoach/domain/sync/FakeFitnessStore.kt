package com.personal.fitcoach.domain.sync

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * In-memory FitnessStore with the same rules as the Room implementation:
 * - saveActivity works on a copy and commits only at the end (one transaction).
 * - an update keeps the activity id.
 * - deleting a duplicate moves its note to the kept activity when the kept activity has no note.
 * - deleting a source id cascades to route points, samples and the note.
 */
class FakeFitnessStore : FitnessStore {
    val headers = LinkedHashMap<Long, ActivityHeader>()
    val notes = HashMap<Long, String>()
    val saved = HashMap<Long, IncomingActivity>()
    val routeCounts = HashMap<Long, Int>()
    val sampleCounts = HashMap<Long, Int>()
    val daily = HashMap<String, DailyPatchRow>()
    val sleep = LinkedHashMap<Pair<String, String>, IncomingSleep>()
    val spo2 = LinkedHashMap<Pair<String, String>, IncomingSpo2>()
    val states = LinkedHashMap<String, SyncState>()
    private val statesFlow = MutableStateFlow<List<SyncState>>(emptyList())
    private var nextId = 1L

    override suspend fun activityHeaders(): List<ActivityHeader> = headers.values.toList()

    override suspend fun saveActivity(
        activity: IncomingActivity,
        existingId: Long?,
        deleteActivityIds: List<Long>
    ): SavedActivity {
        val headersCopy = LinkedHashMap(headers)
        val notesCopy = HashMap(notes)
        val id: Long
        val added: Boolean
        if (existingId == null) {
            id = nextId++
            added = true
        } else {
            id = existingId
            added = false
        }
        for (duplicate in deleteActivityIds) {
            if (duplicate == id) continue
            if (!notesCopy.containsKey(id) && notesCopy.containsKey(duplicate)) {
                notesCopy[id] = notesCopy.getValue(duplicate)
            }
            headersCopy.remove(duplicate)
            notesCopy.remove(duplicate)
        }
        headersCopy[id] =
            ActivityHeader(id, activity.source, activity.sourceId, activity.type, activity.start, activity.end)
        headers.clear()
        headers.putAll(headersCopy)
        notes.clear()
        notes.putAll(notesCopy)
        saved[id] = activity
        routeCounts[id] = activity.routePoints.size
        sampleCounts[id] = activity.samples.size
        return SavedActivity(id = id, added = added)
    }

    override suspend fun deleteSourceIds(source: String, sourceIds: List<String>): Int {
        var removed = 0
        for (sourceId in sourceIds) {
            val ids = headers.values
                .filter { it.source == source && it.sourceId == sourceId }
                .map { it.id }
            for (id in ids) {
                headers.remove(id)
                notes.remove(id)
                saved.remove(id)
                routeCounts.remove(id)
                sampleCounts.remove(id)
                removed++
            }
            if (sleep.remove(source to sourceId) != null) removed++
            if (spo2.remove(source to sourceId) != null) removed++
        }
        return removed
    }

    override suspend fun saveSleep(records: List<IncomingSleep>) {
        for (record in records) sleep[record.source to record.sourceId] = record
    }

    override suspend fun saveSpo2(records: List<IncomingSpo2>) {
        for (record in records) spo2[record.source to record.sourceId] = record
    }

    override suspend fun applyDailyPatch(patch: DailyPatchRow) {
        val old = daily[patch.date]
        daily[patch.date] = DailyPatchRow(
            date = patch.date,
            steps = patch.steps ?: old?.steps,
            activeCalories = patch.activeCalories ?: old?.activeCalories,
            floors = patch.floors ?: old?.floors,
            restingHr = patch.restingHr ?: old?.restingHr,
            totalCalories = patch.totalCalories ?: old?.totalCalories,
            activeDurationMs = patch.activeDurationMs ?: old?.activeDurationMs,
            distanceM = patch.distanceM ?: old?.distanceM
        )
    }

    override suspend fun syncState(source: String): SyncState? = states[source]

    override suspend fun saveSyncState(state: SyncState) {
        states[state.source] = state
        statesFlow.value = states.values.toList()
    }

    override fun observeSyncStates(): Flow<List<SyncState>> = statesFlow

    override fun observeActivities(limit: Int): Flow<List<ActivityRow>> =
        statesFlow.map {
            headers.values.sortedByDescending { it.start }.take(limit).map { h ->
                ActivityRow(
                    id = h.id,
                    source = h.source,
                    type = h.type,
                    start = h.start,
                    end = h.end,
                    activeDurationMs = saved[h.id]?.activeDurationMs,
                    distanceM = saved[h.id]?.distanceM,
                    calories = saved[h.id]?.calories,
                    avgHr = saved[h.id]?.avgHr,
                    maxHr = saved[h.id]?.maxHr,
                    hasRoute = saved[h.id]?.hasRoute ?: false,
                    customTitle = saved[h.id]?.customTitle,
                    deviceName = saved[h.id]?.deviceName
                )
            }
        }
}
