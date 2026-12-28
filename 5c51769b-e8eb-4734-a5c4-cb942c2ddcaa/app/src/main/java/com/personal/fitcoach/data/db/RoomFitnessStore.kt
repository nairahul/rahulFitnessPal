package com.personal.fitcoach.data.db

import androidx.room.withTransaction
import com.personal.fitcoach.domain.sync.ActivityHeader
import com.personal.fitcoach.domain.sync.ActivityRow
import com.personal.fitcoach.domain.sync.DailyPatchRow
import com.personal.fitcoach.domain.sync.FitnessStore
import com.personal.fitcoach.domain.sync.IncomingActivity
import com.personal.fitcoach.domain.sync.IncomingSleep
import com.personal.fitcoach.domain.sync.IncomingSpo2
import com.personal.fitcoach.domain.sync.SavedActivity
import com.personal.fitcoach.domain.sync.SyncState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** Room implementation of [FitnessStore]. Every activity is saved in one transaction. */
@Singleton
class RoomFitnessStore @Inject constructor(
    private val database: AppDatabase
) : FitnessStore {

    private val activityDao = database.activityDao()
    private val routePointDao = database.routePointDao()
    private val sampleDao = database.sampleDao()
    private val userNoteDao = database.userNoteDao()
    private val dailyDao = database.dailySummaryDao()
    private val sleepDao = database.sleepDao()
    private val spo2Dao = database.spo2Dao()
    private val syncStateDao = database.syncStateDao()

    override suspend fun activityHeaders(): List<ActivityHeader> = activityDao.headers()

    override suspend fun saveActivity(
        activity: IncomingActivity,
        existingId: Long?,
        deleteActivityIds: List<Long>
    ): SavedActivity = database.withTransaction {
        val entity = activity.toEntity(existingId ?: 0L)
        val id: Long
        val added: Boolean
        if (existingId == null) {
            id = activityDao.insert(entity)
            added = true
        } else {
            activityDao.update(entity)
            id = existingId
            added = false
        }

        // Remove Health Connect duplicates. A note on a duplicate moves to the kept activity
        // when the kept activity has no note yet. The user_note row of the kept activity is
        // never touched.
        for (duplicateId in deleteActivityIds) {
            if (duplicateId == id) continue
            userNoteDao.copyNote(fromActivityId = duplicateId, toActivityId = id)
            activityDao.deleteById(duplicateId)
        }

        routePointDao.deleteForActivity(id)
        if (activity.routePoints.isNotEmpty()) {
            routePointDao.insertAll(
                activity.routePoints.map { point ->
                    RoutePointEntity(
                        activityId = id,
                        time = point.time,
                        lat = point.lat,
                        lon = point.lon,
                        altitudeM = point.altitudeM,
                        accuracyM = point.accuracyM
                    )
                }
            )
        }
        sampleDao.deleteForActivity(id)
        if (activity.samples.isNotEmpty()) {
            sampleDao.insertAll(
                activity.samples.map { sample ->
                    SampleEntity(
                        activityId = id,
                        time = sample.time,
                        heartRate = sample.heartRate,
                        speed = sample.speed,
                        cadence = sample.cadence,
                        count = sample.count,
                        power = sample.power
                    )
                }
            )
        }
        SavedActivity(id = id, added = added)
    }

    override suspend fun deleteSourceIds(source: String, sourceIds: List<String>): Int {
        var removed = 0
        for (sourceId in sourceIds.distinct()) {
            val count = database.withTransaction {
                var n = activityDao.deleteBySourceIds(source, listOf(sourceId))
                n += sleepDao.deleteBySourceId(source, sourceId)
                n += spo2Dao.deleteBySourceId(source, sourceId)
                n
            }
            removed += count
        }
        return removed
    }

    override suspend fun saveSleep(records: List<IncomingSleep>) {
        if (records.isEmpty()) return
        sleepDao.upsertAll(
            records.map { r ->
                SleepEntity(
                    source = r.source,
                    sourceId = r.sourceId,
                    start = r.start,
                    end = r.end,
                    zoneOffset = r.zoneOffset,
                    durationMs = r.durationMs,
                    sleepScore = r.sleepScore,
                    stagesJson = r.stagesJson,
                    rawJson = r.rawJson,
                    title = r.title,
                    notes = r.notes,
                    updateTimeMs = r.updateTimeMs,
                    appId = r.appId,
                    deviceId = r.deviceId,
                    deviceName = r.deviceName
                )
            }
        )
    }

    override suspend fun saveSpo2(records: List<IncomingSpo2>) {
        if (records.isEmpty()) return
        spo2Dao.upsertAll(
            records.map { r ->
                Spo2Entity(
                    source = r.source,
                    sourceId = r.sourceId,
                    start = r.start,
                    end = r.end,
                    zoneOffset = r.zoneOffset,
                    avgPercent = r.avgPercent,
                    minPercent = r.minPercent,
                    maxPercent = r.maxPercent,
                    seriesCount = r.seriesCount,
                    rawJson = r.rawJson,
                    updateTimeMs = r.updateTimeMs,
                    appId = r.appId,
                    deviceId = r.deviceId,
                    deviceName = r.deviceName
                )
            }
        )
    }

    override suspend fun applyDailyPatch(patch: DailyPatchRow) {
        database.withTransaction {
            val old = dailyDao.get(patch.date)
            dailyDao.upsert(
                DailySummaryEntity(
                    date = patch.date,
                    steps = patch.steps ?: old?.steps,
                    activeCalories = patch.activeCalories ?: old?.activeCalories,
                    floors = patch.floors ?: old?.floors,
                    restingHr = patch.restingHr ?: old?.restingHr,
                    totalCalories = patch.totalCalories ?: old?.totalCalories,
                    activeDurationMs = patch.activeDurationMs ?: old?.activeDurationMs,
                    distanceM = patch.distanceM ?: old?.distanceM
                )
            )
        }
    }

    override suspend fun syncState(source: String): SyncState? = syncStateDao.get(source)?.toDomain()

    override suspend fun saveSyncState(state: SyncState) {
        syncStateDao.upsert(
            SyncStateEntity(
                source = state.source,
                historyDone = state.historyDone,
                lastSuccessMs = state.lastSuccessMs,
                lastAttemptMs = state.lastAttemptMs,
                lastError = state.lastError,
                changesToken = state.changesToken,
                lastAdded = state.lastAdded,
                lastUpdated = state.lastUpdated,
                lastRemoved = state.lastRemoved
            )
        )
    }

    override fun observeSyncStates(): Flow<List<SyncState>> =
        syncStateDao.observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeActivities(limit: Int): Flow<List<ActivityRow>> =
        activityDao.observeRecent(limit).map { list -> list.map { it.toRow() } }
}

private fun SyncStateEntity.toDomain(): SyncState = SyncState(
    source = source,
    historyDone = historyDone,
    lastSuccessMs = lastSuccessMs,
    lastAttemptMs = lastAttemptMs,
    lastError = lastError,
    changesToken = changesToken,
    lastAdded = lastAdded,
    lastUpdated = lastUpdated,
    lastRemoved = lastRemoved
)

private fun ActivityEntity.toRow(): ActivityRow = ActivityRow(
    id = id,
    source = source,
    type = type,
    start = start,
    end = end,
    activeDurationMs = activeDurationMs,
    distanceM = distanceM,
    calories = calories,
    avgHr = avgHr,
    maxHr = maxHr,
    hasRoute = hasRoute,
    customTitle = customTitle,
    deviceName = deviceName
)

private fun IncomingActivity.toEntity(id: Long): ActivityEntity = ActivityEntity(
    id = id,
    source = source,
    sourceId = sourceId,
    type = type,
    start = start,
    end = end,
    zoneOffset = zoneOffset,
    activeDurationMs = activeDurationMs,
    distanceM = distanceM,
    calories = calories,
    avgHr = avgHr,
    maxHr = maxHr,
    avgSpeed = avgSpeed,
    maxSpeed = maxSpeed,
    avgCadence = avgCadence,
    elevationGainM = elevationGainM,
    hasRoute = hasRoute,
    rawJson = rawJson,
    minHr = minHr,
    customTitle = customTitle,
    countType = countType,
    count = count,
    autoDetected = autoDetected,
    elevationLossM = elevationLossM,
    maxAltitudeM = maxAltitudeM,
    minAltitudeM = minAltitudeM,
    inclineDistanceM = inclineDistanceM,
    declineDistanceM = declineDistanceM,
    maxPowerW = maxPowerW,
    meanPowerW = meanPowerW,
    maxRpm = maxRpm,
    meanRpm = meanRpm,
    maxCalorieBurnRate = maxCalorieBurnRate,
    meanCalorieBurnRate = meanCalorieBurnRate,
    vo2Max = vo2Max,
    comment = comment,
    appId = appId,
    deviceId = deviceId,
    deviceName = deviceName,
    updateTimeMs = updateTimeMs
)
