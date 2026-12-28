package com.personal.fitcoach.domain.track

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure calculations on a route and its samples.
 *
 * Rules:
 * - Pace = active duration / distance. In splits, pauses are not counted.
 * - A GPS segment faster than 12 m/s is ignored for running and walking.
 * - A segment slower than 0.5 m/s is a pause and is not counted in distance or time.
 * - Heart rate zones are 50-60, 60-70, 70-80, 80-90 and 90-100 % of max heart rate.
 *   Values above 100 % stay in the last zone.
 */
object TrackAnalysis {
    const val MAX_RUN_WALK_SPEED_MPS = 12.0
    const val MIN_MOVING_SPEED_MPS = 0.5
    const val MIN_SEGMENT_DISTANCE_M = 0.01
    const val MAX_HR_GAP_MS = 60_000L
    const val EARTH_RADIUS_M = 6_371_000.0
    const val SPLIT_DISTANCE_M = 1000.0

    private val ZONE_LOWER = intArrayOf(50, 60, 70, 80, 90)
    private val ZONE_UPPER = intArrayOf(60, 70, 80, 90, 100)
    private const val EPS = 1e-9

    /** One route segment between two points that passed the spike and pause filters. */
    data class ValidSegment(
        val startMs: Long,
        val endMs: Long,
        val distanceM: Double,
        val altitudeStartM: Double?,
        val altitudeEndM: Double?
    )

    /** Great-circle distance in metres between two points. */
    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** True for activity types where the 12 m/s GPS limit applies. */
    fun isRunOrWalk(type: String): Boolean {
        val t = type.uppercase()
        return t.contains("RUN") || t.contains("WALK") || t.contains("HIK") || t.contains("TREADMILL")
    }

    fun validSegments(points: List<TrackPoint>, type: String): List<ValidSegment> {
        if (points.size < 2) return emptyList()
        val sorted = points.sortedBy { it.time }
        val runOrWalk = isRunOrWalk(type)
        val out = ArrayList<ValidSegment>(sorted.size - 1)
        for (i in 1 until sorted.size) {
            val a = sorted[i - 1]
            val b = sorted[i]
            val dt = b.time - a.time
            if (dt <= 0) continue
            val dd = haversineMeters(a.lat, a.lon, b.lat, b.lon)
            if (dd < MIN_SEGMENT_DISTANCE_M) continue
            val speed = dd * 1000.0 / dt
            if (runOrWalk && speed > MAX_RUN_WALK_SPEED_MPS) continue
            if (speed < MIN_MOVING_SPEED_MPS) continue
            out += ValidSegment(a.time, b.time, dd, a.altitudeM, b.altitudeM)
        }
        return out
    }

    /**
     * Per-kilometre splits. The last split can be partial. Average heart rate comes from
     * samples in the clock time of the split. Elevation change comes from the route altitude.
     */
    fun splits(
        points: List<TrackPoint>,
        type: String,
        samples: List<TrackSample> = emptyList()
    ): List<KmSplit> {
        val segments = validSegments(points, type)
        if (segments.isEmpty()) return emptyList()
        val hrSamples = samples
            .filter { it.heartRate != null && it.heartRate!! > 0.0 }
            .sortedBy { it.time }

        val result = ArrayList<KmSplit>()
        var splitIndex = 1
        var splitStartMs = segments.first().startMs
        var splitEndMs = splitStartMs
        var splitDistance = 0.0
        var splitDuration = 0.0
        var splitElevation = 0.0
        var splitHasElevation = false

        fun closeSplit(isPartial: Boolean) {
            // ms per metre has the same number as seconds per kilometre.
            val pace = if (splitDistance > 0.0) splitDuration / splitDistance else 0.0
            result += KmSplit(
                index = splitIndex++,
                distanceM = splitDistance,
                durationMs = splitDuration.toLong(),
                paceSecPerKm = pace,
                avgHr = averageHr(hrSamples, splitStartMs, splitEndMs),
                elevationChangeM = if (splitHasElevation) splitElevation else null,
                isPartial = isPartial
            )
            splitStartMs = splitEndMs
            splitDistance = 0.0
            splitDuration = 0.0
            splitElevation = 0.0
            splitHasElevation = false
        }

        for (seg in segments) {
            val segDuration = (seg.endMs - seg.startMs).toDouble()
            var consumedFraction = 0.0
            var remaining = seg.distanceM
            while (remaining > EPS) {
                val toBoundary = SPLIT_DISTANCE_M - splitDistance
                val take = minOf(remaining, toBoundary)
                val fraction = take / seg.distanceM
                val to = consumedFraction + fraction
                splitDistance += take
                splitDuration += segDuration * fraction
                splitEndMs = seg.startMs + (segDuration * to).toLong()
                val altStart = seg.altitudeStartM
                val altEnd = seg.altitudeEndM
                if (altStart != null && altEnd != null) {
                    splitElevation += (altEnd - altStart) * fraction
                    splitHasElevation = true
                }
                consumedFraction = to
                remaining -= take
                if (splitDistance >= SPLIT_DISTANCE_M - EPS) {
                    closeSplit(isPartial = false)
                }
            }
        }
        if (splitDistance > EPS) closeSplit(isPartial = true)
        return result
    }

    private fun averageHr(samples: List<TrackSample>, startMs: Long, endMs: Long): Double? {
        var sum = 0.0
        var count = 0
        for (sample in samples) {
            if (sample.time < startMs) continue
            if (sample.time >= endMs) break
            val hr = sample.heartRate ?: continue
            sum += hr
            count++
        }
        return if (count == 0) null else sum / count
    }

    /**
     * Zone index 0..4 for a heart rate value as percent of max, or null when it is below 50 %.
     * A value of 100 % or more maps to the last zone.
     */
    fun zoneIndex(percentOfMax: Double): Int? = when {
        percentOfMax < ZONE_LOWER[0] -> null
        percentOfMax < ZONE_UPPER[0] -> 0
        percentOfMax < ZONE_UPPER[1] -> 1
        percentOfMax < ZONE_UPPER[2] -> 2
        percentOfMax < ZONE_UPPER[3] -> 3
        else -> 4
    }

    /**
     * Time in the five heart rate zones. Each pair of samples attributes its time to the zone
     * of the earlier sample. Gaps longer than 60 s (a pause in HR recording) are ignored.
     */
    fun zones(samples: List<TrackSample>, maxHr: Int): ZoneSummary {
        require(maxHr > 0) { "maxHr must be positive" }
        val hrSamples = samples
            .filter { it.heartRate != null && it.heartRate!! > 0.0 }
            .sortedBy { it.time }
        val durations = LongArray(5)
        var below = 0L
        for (i in 0 until hrSamples.size - 1) {
            val a = hrSamples[i]
            val b = hrSamples[i + 1]
            val dt = b.time - a.time
            if (dt <= 0L || dt > MAX_HR_GAP_MS) continue
            val pct = a.heartRate!! * 100.0 / maxHr
            val zone = zoneIndex(pct)
            if (zone == null) below += dt else durations[zone] += dt
        }
        val zones = (0..4).map { i ->
            HrZone(
                zone = i + 1,
                lowerPct = ZONE_LOWER[i],
                upperPct = ZONE_UPPER[i],
                durationMs = durations[i]
            )
        }
        return ZoneSummary(
            maxHr = maxHr,
            zones = zones,
            totalMs = durations.sum(),
            belowFirstZoneMs = below
        )
    }

    /**
     * Charts over distance when the route gives valid distance segments, otherwise over time
     * (minutes from [activityStartMs]). Series without data stay empty.
     */
    fun charts(
        points: List<TrackPoint>,
        type: String,
        samples: List<TrackSample>,
        activityStartMs: Long? = null,
        splits: List<KmSplit> = emptyList()
    ): ActivityCharts {
        val segments = validSegments(points, type)
        val xIsDistance = segments.isNotEmpty()
        val startMs = activityStartMs
            ?: points.minOfOrNull { it.time }
            ?: samples.minOfOrNull { it.time }
            ?: 0L

        val cumTime = ArrayList<Long>(segments.size + 1)
        val cumDist = ArrayList<Double>(segments.size + 1)
        if (segments.isNotEmpty()) {
            cumTime += segments.first().startMs
            cumDist += 0.0
            for (seg in segments) {
                cumTime += seg.endMs
                cumDist += cumDist[cumDist.size - 1] + seg.distanceM
            }
        }

        fun distanceAt(timeMs: Long): Double {
            if (cumTime.isEmpty()) return 0.0
            if (timeMs <= cumTime[0]) return 0.0
            if (timeMs >= cumTime[cumTime.size - 1]) return cumDist[cumDist.size - 1]
            var lo = 0
            var hi = cumTime.size - 1
            while (hi - lo > 1) {
                val mid = (lo + hi) / 2
                if (cumTime[mid] <= timeMs) lo = mid else hi = mid
            }
            val t0 = cumTime[lo]
            val t1 = cumTime[hi]
            val f = if (t1 > t0) (timeMs - t0).toDouble() / (t1 - t0) else 0.0
            return cumDist[lo] + (cumDist[hi] - cumDist[lo]) * f
        }

        fun xAt(timeMs: Long): Float =
            if (xIsDistance) {
                (distanceAt(timeMs) / 1000.0).toFloat()
            } else {
                ((timeMs - startMs).coerceAtLeast(0L) / 60_000.0).toFloat()
            }

        val pacePoints = ArrayList<SeriesPoint>(splits.size)
        var cumKm = 0.0
        for (split in splits) {
            cumKm += split.distanceM / 1000.0
            if (split.paceSecPerKm > 0.0) {
                pacePoints += SeriesPoint(cumKm.toFloat(), split.paceSecPerKm.toFloat())
            }
        }

        val sortedSamples = samples.sortedBy { it.time }
        val hrPoints = sortedSamples
            .filter { it.heartRate != null && it.heartRate!! > 0.0 }
            .map { SeriesPoint(xAt(it.time), it.heartRate!!.toFloat()) }
        val cadencePoints = sortedSamples
            .filter { it.cadence != null && it.cadence!! > 0.0 }
            .map { SeriesPoint(xAt(it.time), it.cadence!!.toFloat()) }

        val elevationPoints = ArrayList<SeriesPoint>()
        if (xIsDistance) {
            var cum = 0.0
            for (seg in segments) {
                val startAlt = seg.altitudeStartM
                val endAlt = seg.altitudeEndM
                if (startAlt != null && endAlt != null) {
                    elevationPoints += SeriesPoint((cum / 1000.0).toFloat(), startAlt.toFloat())
                    elevationPoints += SeriesPoint(((cum + seg.distanceM) / 1000.0).toFloat(), endAlt.toFloat())
                }
                cum += seg.distanceM
            }
        }

        return ActivityCharts(
            xIsDistance = xIsDistance,
            pace = pacePoints,
            heartRate = hrPoints,
            elevation = elevationPoints,
            cadence = cadencePoints
        )
    }
}
