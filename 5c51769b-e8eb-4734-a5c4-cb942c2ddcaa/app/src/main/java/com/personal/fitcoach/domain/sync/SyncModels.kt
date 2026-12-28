package com.personal.fitcoach.domain.sync

import com.personal.fitcoach.domain.SourceId
import kotlinx.coroutines.flow.Flow

/** One saved route point of an activity. */
data class IncomingRoutePoint(
    val time: Long,
    val lat: Double,
    val lon: Double,
    val altitudeM: Double? = null,
    val accuracyM: Double? = null
)

/** One saved log entry of an activity. */
data class IncomingSample(
    val time: Long,
    val heartRate: Double? = null,
    val speed: Double? = null,
    val cadence: Double? = null,
    val count: Double? = null,
    val power: Double? = null
)

/**
 * An exercise session, parsed from the raw record of one source.
 *
 * All values come from real fields in the Stage 1 report. Null means the source did not send
 * the field; no value is ever invented.
 */
data class IncomingActivity(
    val source: String,
    val sourceId: String,
    val type: String,
    val start: Long,
    val end: Long,
    val zoneOffset: Int?,
    val activeDurationMs: Long?,
    val distanceM: Double?,
    val calories: Double?,
    val avgHr: Double?,
    val maxHr: Double?,
    val avgSpeed: Double?,
    val maxSpeed: Double?,
    val avgCadence: Double?,
    val elevationGainM: Double?,
    val hasRoute: Boolean,
    val rawJson: String,
    val minHr: Double? = null,
    val customTitle: String? = null,
    val countType: String? = null,
    val count: Double? = null,
    val autoDetected: Boolean? = null,
    val elevationLossM: Double? = null,
    val maxAltitudeM: Double? = null,
    val minAltitudeM: Double? = null,
    val inclineDistanceM: Double? = null,
    val declineDistanceM: Double? = null,
    val maxPowerW: Double? = null,
    val meanPowerW: Double? = null,
    val maxRpm: Double? = null,
    val meanRpm: Double? = null,
    val maxCalorieBurnRate: Double? = null,
    val meanCalorieBurnRate: Double? = null,
    val vo2Max: Double? = null,
    val comment: String? = null,
    val appId: String? = null,
    val deviceId: String? = null,
    val deviceName: String? = null,
    val updateTimeMs: Long? = null,
    val routePoints: List<IncomingRoutePoint> = emptyList(),
    val samples: List<IncomingSample> = emptyList()
)

/** One sleep record. Stages are kept as the JSON array of the source. */
data class IncomingSleep(
    val source: String,
    val sourceId: String,
    val start: Long,
    val end: Long,
    val zoneOffset: Int?,
    val durationMs: Long?,
    val sleepScore: Int?,
    val stagesJson: String?,
    val rawJson: String,
    val title: String? = null,
    val notes: String? = null,
    val updateTimeMs: Long? = null,
    val appId: String? = null,
    val deviceId: String? = null,
    val deviceName: String? = null
)

/** One blood oxygen record. */
data class IncomingSpo2(
    val source: String,
    val sourceId: String,
    val start: Long,
    val end: Long,
    val zoneOffset: Int?,
    val avgPercent: Double?,
    val minPercent: Double?,
    val maxPercent: Double?,
    val seriesCount: Int?,
    val rawJson: String,
    val updateTimeMs: Long? = null,
    val appId: String? = null,
    val deviceId: String? = null,
    val deviceName: String? = null
)

/** A partial update of one day in daily_summary. Null fields leave the stored value unchanged. */
data class DailyPatchRow(
    val date: String,
    val steps: Int? = null,
    val activeCalories: Double? = null,
    val floors: Int? = null,
    val restingHr: Double? = null,
    val totalCalories: Double? = null,
    val activeDurationMs: Long? = null,
    val distanceM: Double? = null
)

/** Everything one read of a source returned. */
data class SourceBatch(
    val activities: List<IncomingActivity> = emptyList(),
    val sleep: List<IncomingSleep> = emptyList(),
    val spo2: List<IncomingSpo2> = emptyList(),
    val daily: List<DailyPatchRow> = emptyList(),
    /** Records the source reports as deleted (source ids). */
    val deletedSourceIds: List<String> = emptyList(),
    /** Raw records read. Zero means an empty window for the history scan. */
    val recordCount: Int = 0,
    /** New change token when the source uses one (Health Connect). */
    val newChangesToken: String? = null,
    /** Non-fatal problem, for example change reading fell back to a window re-read. */
    val warning: String? = null
)

/** The fields of a stored activity that the sync logic needs. */
data class ActivityHeader(
    val id: Long,
    val source: String,
    val sourceId: String,
    val type: String,
    val start: Long,
    val end: Long
)

data class SavedActivity(val id: Long, val added: Boolean)

data class ApplyCounts(val added: Int = 0, val updated: Int = 0, val removed: Int = 0) {
    operator fun plus(other: ApplyCounts): ApplyCounts =
        ApplyCounts(added + other.added, updated + other.updated, removed + other.removed)
}

/** What the app knows about the last sync of one source. */
data class SyncState(
    val source: String,
    val historyDone: Boolean = false,
    val lastSuccessMs: Long? = null,
    val lastAttemptMs: Long? = null,
    val lastError: String? = null,
    val changesToken: String? = null,
    val lastAdded: Int = 0,
    val lastUpdated: Int = 0,
    val lastRemoved: Int = 0
)

/** One activity row for the Feed list. */
data class ActivityRow(
    val id: Long,
    val source: String,
    val type: String,
    val start: Long,
    val end: Long,
    val activeDurationMs: Long?,
    val distanceM: Double?,
    val calories: Double?,
    val avgHr: Double?,
    val maxHr: Double?,
    val hasRoute: Boolean,
    val customTitle: String?,
    val deviceName: String?,
    /** Title from the user_note table (editable on the detail screen). */
    val noteTitle: String? = null
)

/** The result of asking a source for permissions. */
data class SourceAccess(
    /** Data type keys (sources' own keys) that can now be read. */
    val grantedKeys: Set<String>,
    val warning: String? = null
)

/**
 * One data source as the sync needs it.
 *
 * [readWindow] reads complete local days in a 30-day history window. [readIncremental] uses the
 * SDK's change reading where the type supports it. [finishHistory] runs once after the first
 * full history pass, for example to create a change token.
 */
interface SyncSource {
    val id: SourceId

    suspend fun ensureAccess(
        activity: android.app.Activity?,
        requestHealthConnect: suspend (Set<String>) -> Set<String>
    ): SourceAccess

    suspend fun readWindow(startDate: java.time.LocalDate, endExclusive: java.time.LocalDate): SourceBatch

    suspend fun finishHistory(): String? = null

    suspend fun readIncremental(
        state: SyncState,
        fromDate: java.time.LocalDate,
        endExclusive: java.time.LocalDate
    ): SourceBatch
}

/** Persistent storage used by the sync. Room implements it on the phone; tests use a fake. */
interface FitnessStore {
    suspend fun activityHeaders(): List<ActivityHeader>

    /**
     * One transaction: delete the given duplicate activities, insert ([existingId] null) or
     * update ([existingId] set) the activity, replace its route points and samples.
     * User notes are never changed.
     */
    suspend fun saveActivity(
        activity: IncomingActivity,
        existingId: Long?,
        deleteActivityIds: List<Long>
    ): SavedActivity

    /**
     * One transaction per source id: remove the activity (with its route points and samples),
     * the sleep row and the SpO2 row of that source id. Returns the number of removed records.
     */
    suspend fun deleteSourceIds(source: String, sourceIds: List<String>): Int

    suspend fun saveSleep(records: List<IncomingSleep>)

    suspend fun saveSpo2(records: List<IncomingSpo2>)

    suspend fun applyDailyPatch(patch: DailyPatchRow)

    suspend fun syncState(source: String): SyncState?

    suspend fun saveSyncState(state: SyncState)

    fun observeSyncStates(): Flow<List<SyncState>>

    fun observeActivities(limit: Int): Flow<List<ActivityRow>>
}
