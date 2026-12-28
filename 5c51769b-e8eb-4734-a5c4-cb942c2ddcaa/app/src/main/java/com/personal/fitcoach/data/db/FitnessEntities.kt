package com.personal.fitcoach.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Activity table. One row per exercise session record.
 * Unique key: (source, sourceId). Indexed on start and type.
 *
 * The columns up to [rawJson] are the Stage 2 schema. The columns after it hold the other
 * scalar fields that the Stage 1 report showed as populated.
 */
@Entity(
    tableName = "activity",
    indices = [
        Index(value = ["source", "sourceId"], unique = true),
        Index(value = ["start"]),
        Index(value = ["type"])
    ]
)
data class ActivityEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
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
    // Extra populated fields from the report.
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
    val updateTimeMs: Long? = null
)

/** Route points of an activity. */
@Entity(
    tableName = "route_point",
    primaryKeys = ["activityId", "time"],
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activityId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["activityId"])]
)
data class RoutePointEntity(
    val activityId: Long,
    val time: Long,
    val lat: Double,
    val lon: Double,
    val altitudeM: Double? = null,
    val accuracyM: Double? = null
)

/** Log samples of an activity (heart rate, speed, cadence and the other log fields). */
@Entity(
    tableName = "sample",
    primaryKeys = ["activityId", "time"],
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activityId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["activityId"])]
)
data class SampleEntity(
    val activityId: Long,
    val time: Long,
    val heartRate: Double? = null,
    val speed: Double? = null,
    val cadence: Double? = null,
    val count: Double? = null,
    val power: Double? = null
)

/** The user's own notes for one activity. Sync never overwrites this table. */
@Entity(
    tableName = "user_note",
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activityId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["activityId"], unique = true)]
)
data class UserNoteEntity(
    @PrimaryKey val activityId: Long,
    val title: String? = null,
    val notes: String? = null,
    val effort1to10: Int? = null,
    val feeling: String? = null,
    val shoes: String? = null
)

/** One row per local calendar day (yyyy-MM-dd). */
@Entity(tableName = "daily_summary")
data class DailySummaryEntity(
    @PrimaryKey val date: String,
    val steps: Int? = null,
    val activeCalories: Double? = null,
    val floors: Int? = null,
    val restingHr: Double? = null,
    val totalCalories: Double? = null,
    val activeDurationMs: Long? = null,
    val distanceM: Double? = null
)

/** Sleep records. Unique key: (source, sourceId). */
@Entity(
    tableName = "sleep",
    indices = [
        Index(value = ["source", "sourceId"], unique = true),
        Index(value = ["start"])
    ]
)
data class SleepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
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

/** Blood oxygen records. Unique key: (source, sourceId). */
@Entity(
    tableName = "spo2",
    indices = [
        Index(value = ["source", "sourceId"], unique = true),
        Index(value = ["start"])
    ]
)
data class Spo2Entity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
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

/** Sync bookkeeping, one row per source. */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val source: String,
    val historyDone: Boolean = false,
    val lastSuccessMs: Long? = null,
    val lastAttemptMs: Long? = null,
    val lastError: String? = null,
    val changesToken: String? = null,
    val lastAdded: Int = 0,
    val lastUpdated: Int = 0,
    val lastRemoved: Int = 0
)
