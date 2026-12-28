package com.personal.fitcoach.domain.track

/** One GPS point of a route. [time] is epoch milliseconds. */
data class TrackPoint(
    val time: Long,
    val lat: Double,
    val lon: Double,
    val altitudeM: Double? = null
)

/** One log sample (heart rate, speed, cadence, power) of an activity. */
data class TrackSample(
    val time: Long,
    val heartRate: Double? = null,
    val speed: Double? = null,
    val cadence: Double? = null,
    val power: Double? = null
)

/** One split: a full kilometre, or the last partial kilometre of the route. */
data class KmSplit(
    /** 1-based split number. */
    val index: Int,
    val distanceM: Double,
    val durationMs: Long,
    val paceSecPerKm: Double,
    val avgHr: Double?,
    val elevationChangeM: Double?,
    val isPartial: Boolean
)

/** Time spent in one heart rate zone. Bounds are percent of max heart rate. */
data class HrZone(
    val zone: Int,
    val lowerPct: Int,
    val upperPct: Int,
    val durationMs: Long
)

data class ZoneSummary(
    val maxHr: Int,
    /** Always five zones: 50-60, 60-70, 70-80, 80-90, 90-100 %. */
    val zones: List<HrZone>,
    /** Time in the five zones together. */
    val totalMs: Long,
    /** Time with a heart rate below the first zone (below 50 % of max). */
    val belowFirstZoneMs: Long
) {
    fun percent(zoneIndex: Int): Double =
        if (totalMs <= 0L) 0.0 else zones[zoneIndex].durationMs * 100.0 / totalMs
}

/**
 * One point of a chart. x is distance in km when the activity has a valid route,
 * otherwise time in minutes from the activity start.
 */
data class SeriesPoint(val x: Float, val y: Float)

/** Chart series of one activity. A list is empty when there is no data for that chart. */
data class ActivityCharts(
    val xIsDistance: Boolean,
    val pace: List<SeriesPoint>,
    val heartRate: List<SeriesPoint>,
    val elevation: List<SeriesPoint>,
    val cadence: List<SeriesPoint>
)
