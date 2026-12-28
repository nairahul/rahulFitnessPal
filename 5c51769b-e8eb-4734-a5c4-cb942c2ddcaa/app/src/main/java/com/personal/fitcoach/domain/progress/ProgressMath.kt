package com.personal.fitcoach.domain.progress

import com.personal.fitcoach.domain.track.TrackAnalysis
import com.personal.fitcoach.domain.track.TrackPoint
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Pure calculations for the Progress tab.
 *
 * Weeks start on Monday in the phone's time zone.
 * Running records use only runs. Fastest segments use a sliding window over the route points,
 * ignore GPS spikes faster than 12 m/s and do not count pauses.
 */
object ProgressMath {
    const val LOAD_WARNING_THRESHOLD = 0.30
    const val LOAD_WARNING_WEEKS = 4
    const val TREND_WEEKS = 12

    /** Running types: RUNNING, TRAIL_RUNNING, TREADMILL and other names with RUN. */
    fun isRunType(type: String): Boolean {
        val t = type.uppercase()
        return t.contains("RUN") || t == "TREADMILL"
    }

    // ------------------------------------------------------------ calendar helpers

    /** Monday of the week that holds [date]. */
    fun weekStart(date: LocalDate): LocalDate =
        date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun localDate(epochMs: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()

    fun weekStart(epochMs: Long, zone: ZoneId): LocalDate = weekStart(localDate(epochMs, zone))

    fun monthStart(date: LocalDate): LocalDate = date.withDayOfMonth(1)

    // ------------------------------------------------------------ volume aggregates

    /**
     * Distance, active time and count per week (Monday start) or per month for [activities].
     * Empty periods between the first activity and [through] are filled with zeros.
     */
    fun aggregates(
        activities: List<ProgressActivity>,
        period: Period,
        zone: ZoneId,
        through: LocalDate
    ): List<PeriodAggregate> {
        if (activities.isEmpty()) return emptyList()
        fun bucket(day: LocalDate): LocalDate =
            if (period == Period.WEEK) weekStart(day) else monthStart(day)

        val sums = LinkedHashMap<LocalDate, DoubleArray>()
        for (activity in activities) {
            val bucketStart = bucket(localDate(activity.startMs, zone))
            val acc = sums.getOrPut(bucketStart) { DoubleArray(3) }
            acc[0] += activity.distanceM?.takeIf { it > 0.0 } ?: 0.0
            acc[1] += activity.durationMs.toDouble()
            acc[2] += 1.0
        }

        val first = sums.keys.min()
        val lastActivity = sums.keys.max()
        val lastThrough = bucket(through)
        val last = if (lastThrough.isAfter(lastActivity)) lastThrough else lastActivity

        val result = ArrayList<PeriodAggregate>()
        var cursor = first
        while (!cursor.isAfter(last)) {
            val acc = sums[cursor]
            result += PeriodAggregate(
                start = cursor,
                distanceM = acc?.get(0) ?: 0.0,
                activeDurationMs = (acc?.get(1) ?: 0.0).toLong(),
                count = (acc?.get(2) ?: 0.0).toInt()
            )
            cursor = if (period == Period.WEEK) cursor.plusWeeks(1) else cursor.plusMonths(1)
        }
        return result
    }

    fun lastBuckets(series: List<PeriodAggregate>, maxCount: Int): List<PeriodAggregate> =
        if (series.size <= maxCount) series else series.takeLast(maxCount)

    // ------------------------------------------------------------ running records

    /** Longest distance, longest duration and fastest 1, 5 and 10 km among [runs]. */
    fun runningRecords(
        runs: List<ProgressActivity>,
        routes: Map<Long, List<TrackPoint>>
    ): RunningRecords {
        val longestDistance = runs
            .filter { (it.distanceM ?: 0.0) > 0.0 }
            .maxByOrNull { it.distanceM!! }
            ?.let {
                RunningRecord(
                    kind = RecordKind.LONGEST_DISTANCE,
                    activityId = it.id,
                    activityStartMs = it.startMs,
                    meters = it.distanceM
                )
            }
        val longestDuration = runs
            .filter { it.durationMs > 0L }
            .maxByOrNull { it.durationMs }
            ?.let {
                RunningRecord(
                    kind = RecordKind.LONGEST_DURATION,
                    activityId = it.id,
                    activityStartMs = it.startMs,
                    durationMs = it.durationMs
                )
            }

        fun fastest(kind: RecordKind, distanceM: Double): RunningRecord? {
            var best: RunningRecord? = null
            for (run in runs) {
                val points = routes[run.id] ?: continue
                val segment = fastestSegment(points, run.type, distanceM) ?: continue
                val bestDuration = best?.durationMs
                if (bestDuration == null || segment.durationMs < bestDuration) {
                    best = RunningRecord(
                        kind = kind,
                        activityId = run.id,
                        activityStartMs = run.startMs,
                        meters = distanceM,
                        durationMs = segment.durationMs,
                        paceSecPerKm = segment.paceSecPerKm
                    )
                }
            }
            return best
        }

        return RunningRecords(
            longestDistance = longestDistance,
            longestDuration = longestDuration,
            fastest1k = fastest(RecordKind.FASTEST_1K, 1_000.0),
            fastest5k = fastest(RecordKind.FASTEST_5K, 5_000.0),
            fastest10k = fastest(RecordKind.FASTEST_10K, 10_000.0)
        )
    }

    /**
     * Fastest stretch of [points] over [distanceM] metres.
     *
     * The route is cut into valid segments (GPS spikes above 12 m/s and pauses slower than
     * 0.5 m/s are dropped). Cumulative distance and moving time are built from these segments,
     * so pauses and GPS gaps do not count in the window time. A sliding window checks every
     * stretch that starts or ends on a route point; window boundaries inside a segment use
     * linear interpolation.
     */
    fun fastestSegment(points: List<TrackPoint>, type: String, distanceM: Double): FastestSegment? {
        if (distanceM <= 0.0 || points.size < 2) return null
        val segments = TrackAnalysis.validSegments(points, type)
        if (segments.isEmpty()) return null

        // Cumulative moving time (ms from the first valid point) and distance.
        val times = ArrayList<Long>(segments.size + 1)
        val dists = ArrayList<Double>(segments.size + 1)
        var movingMs = 0L
        times += 0L
        dists += 0.0
        for (seg in segments) {
            movingMs += seg.endMs - seg.startMs
            times += movingMs
            dists += dists[dists.size - 1] + seg.distanceM
        }
        val total = dists[dists.size - 1]
        if (total < distanceM) return null
        val firstStartMs = segments.first().startMs

        var bestMs = Double.MAX_VALUE
        var bestStartMovingMs = 0L

        // Windows that start at a route point.
        for (i in 0 until dists.size - 1) {
            val d0 = dists[i]
            val d1 = d0 + distanceM
            if (d1 > total) break
            val t0 = times[i].toDouble()
            val t1 = timeAtDistance(times, dists, d1)
            val elapsed = t1 - t0
            if (elapsed < bestMs) {
                bestMs = elapsed
                bestStartMovingMs = times[i]
            }
        }
        // Windows that end at a route point.
        for (j in 1 until dists.size) {
            val d1 = dists[j]
            val d0 = d1 - distanceM
            if (d0 < 0.0) continue
            val t1 = times[j].toDouble()
            val t0 = timeAtDistance(times, dists, d0)
            val elapsed = t1 - t0
            if (elapsed < bestMs) {
                bestMs = elapsed
                bestStartMovingMs = t0.roundToLong()
            }
        }
        if (bestMs == Double.MAX_VALUE) return null
        return FastestSegment(
            durationMs = bestMs.roundToLong(),
            // ms per metre has the same number as seconds per kilometre.
            paceSecPerKm = bestMs / distanceM,
            startTimeMs = firstStartMs + bestStartMovingMs
        )
    }

    /** Time (ms) on the cumulative route curve at [distanceM], by linear interpolation. */
    private fun timeAtDistance(times: List<Long>, dists: List<Double>, distanceM: Double): Double {
        val last = dists.size - 1
        if (distanceM <= 0.0) return times[0].toDouble()
        if (distanceM >= dists[last]) return times[last].toDouble()
        var lo = 0
        var hi = last
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            if (dists[mid] <= distanceM) lo = mid else hi = mid
        }
        val d0 = dists[lo]
        val d1 = dists[hi]
        val f = if (d1 > d0) (distanceM - d0) / (d1 - d0) else 0.0
        return times[lo] + (times[hi] - times[lo]) * f
    }

    // ------------------------------------------------------------ trends

    /**
     * Average pace of runs per week and heart rate zone. A run belongs to the zone of its
     * average heart rate (percent of [maxHr]). Pace is total duration / total distance of the
     * group. Runs below 50 % of max HR or without heart rate are left out.
     */
    fun weeklyPaceByHrZone(
        runs: List<ProgressActivity>,
        maxHr: Int,
        zone: ZoneId
    ): List<HrZonePacePoint> {
        if (maxHr <= 0) return emptyList()
        data class Key(val week: LocalDate, val zone: Int)

        val groups = LinkedHashMap<Key, DoubleArray>()
        for (run in runs) {
            val distance = run.distanceM?.takeIf { it > 0.0 } ?: continue
            val duration = run.durationMs
            if (duration <= 0L) continue
            val hr = run.avgHr?.takeIf { it > 0.0 } ?: continue
            val zoneIndex = TrackAnalysis.zoneIndex(hr * 100.0 / maxHr) ?: continue
            val key = Key(weekStart(run.startMs, zone), zoneIndex + 1)
            val acc = groups.getOrPut(key) { DoubleArray(3) }
            acc[0] += duration.toDouble()
            acc[1] += distance
            acc[2] += 1.0
        }
        return groups.map { (key, acc) ->
            HrZonePacePoint(
                weekStart = key.week,
                zone = key.zone,
                paceSecPerKm = acc[0] / acc[1],
                runCount = acc[2].toInt()
            )
        }.sortedWith(compareBy({ it.weekStart }, { it.zone }))
    }

    /**
     * Weekly averages of dated values (resting heart rate per day, sleep hours per night).
     * Non-positive values are left out. Result is sorted by week start.
     */
    fun weeklyAverages(values: List<Pair<LocalDate, Double>>): List<TrendPoint> {
        val groups = LinkedHashMap<LocalDate, DoubleArray>()
        for ((date, value) in values) {
            if (!value.isFinite() || value <= 0.0) continue
            val week = weekStart(date)
            val acc = groups.getOrPut(week) { DoubleArray(2) }
            acc[0] += value
            acc[1] += 1.0
        }
        return groups.map { (week, acc) -> TrendPoint(week, acc[0] / acc[1]) }
            .sortedBy { it.weekStart }
    }

    // ------------------------------------------------------------ goal, streak and warning

    /** Running distance in kilometres per week (Monday start). Weeks without runs are absent. */
    fun weeklyRunningKmByWeek(runs: List<ProgressActivity>, zone: ZoneId): Map<LocalDate, Double> {
        val sums = HashMap<LocalDate, Double>()
        for (run in runs) {
            val distance = run.distanceM?.takeIf { it > 0.0 } ?: continue
            val week = weekStart(run.startMs, zone)
            sums[week] = (sums[week] ?: 0.0) + distance / 1000.0
        }
        return sums
    }

    /**
     * Current week progress against [goalKm] and the streak of consecutive weeks that met it.
     * The streak counts back from the current week; if the current week is not met yet, the
     * streak of the previous weeks is kept. The streak never goes back before the first run.
     */
    fun goalStatus(
        runs: List<ProgressActivity>,
        goalKm: Double,
        today: LocalDate,
        zone: ZoneId
    ): GoalStatus {
        val currentWeek = weekStart(today)
        val kmByWeek = weeklyRunningKmByWeek(runs, zone)
        val currentKm = kmByWeek[currentWeek] ?: 0.0
        val earliestRunWeek = kmByWeek.keys.minOrNull()
        var streak = 0
        if (earliestRunWeek != null && goalKm > 0.0) {
            var week = currentWeek
            while (!week.isBefore(earliestRunWeek)) {
                val km = kmByWeek[week] ?: 0.0
                if (km >= goalKm) {
                    streak++
                } else if (week != currentWeek) {
                    break
                }
                week = week.minusWeeks(1)
            }
        }
        return GoalStatus(goalKm = goalKm, currentWeekKm = currentKm, streakWeeks = streak)
    }

    /**
     * Returns a warning when this week's running distance is more than 30 % above the average
     * of the previous four complete weeks. Needs four weeks of history: the first activity must
     * be on or before the Monday that starts the oldest of those four weeks. No warning when
     * the previous average is zero.
     */
    fun runningLoadWarning(
        runs: List<ProgressActivity>,
        today: LocalDate,
        zone: ZoneId,
        firstActivityDate: LocalDate?,
        threshold: Double = LOAD_WARNING_THRESHOLD
    ): LoadWarning? {
        if (firstActivityDate == null) return null
        val currentWeek = weekStart(today)
        val previousWeeks = (1..LOAD_WARNING_WEEKS).map { currentWeek.minusWeeks(it.toLong()) }
        val oldestPreviousWeek = previousWeeks.min()
        if (firstActivityDate.isAfter(oldestPreviousWeek)) return null

        val kmByWeek = weeklyRunningKmByWeek(runs, zone)
        val thisWeek = kmByWeek[currentWeek] ?: 0.0
        val previous = previousWeeks.map { kmByWeek[it] ?: 0.0 }
        val average = previous.sum() / previous.size
        if (average <= 0.0) return null
        if (thisWeek > average * (1.0 + threshold)) {
            val percent = ((thisWeek / average - 1.0) * 100.0).roundToInt()
            return LoadWarning(
                thisWeekKm = thisWeek,
                previousAverageKm = average,
                percentOver = percent
            )
        }
        return null
    }
}
