package com.personal.fitcoach.domain.progress

import java.time.LocalDate

/** The activity facts the Progress tab needs. */
data class ProgressActivity(
    val id: Long,
    val type: String,
    val startMs: Long,
    val endMs: Long,
    val activeDurationMs: Long?,
    val distanceM: Double?,
    val avgHr: Double?,
    val hasRoute: Boolean
) {
    /** Active duration; falls back to the clock length when the source has no active duration. */
    val durationMs: Long
        get() = activeDurationMs?.takeIf { it > 0L } ?: (endMs - startMs).coerceAtLeast(0L)
}

enum class Period { WEEK, MONTH }

/** Distance, active time and count of one week (Monday start) or one month. */
data class PeriodAggregate(
    val start: LocalDate,
    val distanceM: Double,
    val activeDurationMs: Long,
    val count: Int
)

enum class RecordKind(val label: String) {
    LONGEST_DISTANCE("Longest distance"),
    LONGEST_DURATION("Longest duration"),
    FASTEST_1K("Fastest 1 km"),
    FASTEST_5K("Fastest 5 km"),
    FASTEST_10K("Fastest 10 km")
}

/** One running record with the run it belongs to. */
data class RunningRecord(
    val kind: RecordKind,
    val activityId: Long,
    val activityStartMs: Long,
    /** Segment or run distance in metres. */
    val meters: Double? = null,
    /** Run duration or fastest segment duration in milliseconds. */
    val durationMs: Long? = null,
    val paceSecPerKm: Double? = null
)

data class RunningRecords(
    val longestDistance: RunningRecord? = null,
    val longestDuration: RunningRecord? = null,
    val fastest1k: RunningRecord? = null,
    val fastest5k: RunningRecord? = null,
    val fastest10k: RunningRecord? = null
) {
    /** All five record slots in display order. Null means there is no record yet. */
    fun ordered(): List<RunningRecord?> =
        listOf(longestDistance, longestDuration, fastest1k, fastest5k, fastest10k)
}

/** The fastest stretch of a route over a fixed distance. */
data class FastestSegment(
    val durationMs: Long,
    val paceSecPerKm: Double,
    /** Epoch time of the start of the fastest stretch. */
    val startTimeMs: Long
)

/** Average pace of runs of one week whose average heart rate is in [zone] (1..5). */
data class HrZonePacePoint(
    val weekStart: LocalDate,
    val zone: Int,
    val paceSecPerKm: Double,
    val runCount: Int
)

/** One weekly value: resting heart rate in bpm or sleep in hours per night. */
data class TrendPoint(val weekStart: LocalDate, val value: Double)

/** Weekly running distance goal, current week progress and the streak of met weeks. */
data class GoalStatus(
    val goalKm: Double,
    val currentWeekKm: Double,
    val streakWeeks: Int
) {
    val achieved: Boolean get() = goalKm > 0.0 && currentWeekKm >= goalKm

    val fraction: Double
        get() = if (goalKm <= 0.0) 0.0 else (currentWeekKm / goalKm).coerceIn(0.0, 1.0)

    val remainingKm: Double get() = (goalKm - currentWeekKm).coerceAtLeast(0.0)
}

/** Running load warning: this week is more than 30 % above the previous 4-week average. */
data class LoadWarning(
    val thisWeekKm: Double,
    val previousAverageKm: Double,
    val percentOver: Int
)
