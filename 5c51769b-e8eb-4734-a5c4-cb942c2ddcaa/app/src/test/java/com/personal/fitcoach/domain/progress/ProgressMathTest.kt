package com.personal.fitcoach.domain.progress

import com.personal.fitcoach.domain.track.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class ProgressMathTest {

    private val zone: ZoneId = ZoneOffset.UTC

    private companion object {
        const val LAT0 = 12.0
        const val METERS_PER_DEG_LAT = 111_194.93
    }

    private fun epoch(date: LocalDate, hour: Int = 7, minute: Int = 0): Long =
        date.atTime(hour, minute).atZone(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun activity(
        id: Long,
        date: LocalDate,
        hour: Int = 7,
        minute: Int = 0,
        type: String = "RUNNING",
        km: Double? = null,
        durationSec: Long = 1800,
        avgHr: Double? = null,
        hasRoute: Boolean = false
    ): ProgressActivity {
        val start = epoch(date, hour, minute)
        return ProgressActivity(
            id = id,
            type = type,
            startMs = start,
            endMs = start + durationSec * 1000L,
            activeDurationMs = durationSec * 1000L,
            distanceM = km?.times(1000.0),
            avgHr = avgHr,
            hasRoute = hasRoute
        )
    }

    /** A point [meters] north of the start, [seconds] after the route start. */
    private fun point(meters: Double, seconds: Double): TrackPoint =
        TrackPoint(
            time = (seconds * 1000.0).toLong(),
            lat = LAT0 + meters / METERS_PER_DEG_LAT,
            lon = 0.0
        )

    // ------------------------------------------------------------ week boundaries

    @Test
    fun weekStartsOnMonday() {
        assertEquals(LocalDate.of(2025, 12, 29), ProgressMath.weekStart(LocalDate.of(2026, 1, 1))) // Thursday
        assertEquals(LocalDate.of(2025, 12, 29), ProgressMath.weekStart(LocalDate.of(2026, 1, 4))) // Sunday
        assertEquals(LocalDate.of(2026, 1, 5), ProgressMath.weekStart(LocalDate.of(2026, 1, 5)))   // Monday
        assertEquals(LocalDate.of(2026, 1, 5), ProgressMath.weekStart(LocalDate.of(2026, 1, 11)))  // Sunday
    }

    @Test
    fun weekBoundaryUsesLocalTime() {
        // Sunday 23:59 is in the old week; Monday 00:01 is in the new week.
        val sundayLate = epoch(LocalDate.of(2026, 1, 4), 23, 59)
        val mondayEarly = epoch(LocalDate.of(2026, 1, 5), 0, 1)
        assertEquals(LocalDate.of(2025, 12, 29), ProgressMath.weekStart(sundayLate, zone))
        assertEquals(LocalDate.of(2025, 12, 29), ProgressMath.weekStart(epoch(LocalDate.of(2026, 1, 4), 0, 0), zone))
        assertEquals(LocalDate.of(2026, 1, 5), ProgressMath.weekStart(mondayEarly, zone))
    }

    @Test
    fun localDateUsesTheGivenZone() {
        // 2026-01-05 00:30 in UTC+05:30 is still 2026-01-04 in UTC.
        val instant = LocalDate.of(2026, 1, 4).atTime(19, 0).atZone(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(LocalDate.of(2026, 1, 4), ProgressMath.localDate(instant, ZoneOffset.UTC))
        assertEquals(LocalDate.of(2026, 1, 5), ProgressMath.localDate(instant, ZoneOffset.ofHoursMinutes(5, 30)))
    }

    // ------------------------------------------------------------ volume aggregates

    @Test
    fun weeklyAggregatesSumDistanceTimeAndCountAndFillEmptyWeeks() {
        val activities = listOf(
            activity(1, LocalDate.of(2026, 1, 7), hour = 7, km = 5.0, durationSec = 1800),            // week Jan 5
            activity(2, LocalDate.of(2026, 1, 11), hour = 23, minute = 30, km = 3.0, durationSec = 1200), // Sunday: week Jan 5
            activity(3, LocalDate.of(2026, 1, 12), hour = 0, minute = 15, km = 4.0, durationSec = 1500)   // Monday: week Jan 12
        )
        val series = ProgressMath.aggregates(activities, Period.WEEK, zone, through = LocalDate.of(2026, 1, 25))
        // The series starts at the first activity week: Jan 5, Jan 12 and the current week Jan 19.
        assertEquals(3, series.size)
        assertEquals(LocalDate.of(2026, 1, 5), series[0].start)
        assertEquals(8000.0, series[0].distanceM, 0.01)
        assertEquals(3_000_000L, series[0].activeDurationMs)
        assertEquals(2, series[0].count)
        assertEquals(LocalDate.of(2026, 1, 12), series[1].start)
        assertEquals(4000.0, series[1].distanceM, 0.01)
        assertEquals(1_500_000L, series[1].activeDurationMs)
        assertEquals(1, series[1].count)
        assertEquals(LocalDate.of(2026, 1, 19), series[2].start) // current week, no activities yet
        assertEquals(0, series[2].count)
        assertEquals(0.0, series[2].distanceM, 0.01)
    }

    @Test
    fun monthlyAggregatesGroupByCalendarMonth() {
        val activities = listOf(
            activity(1, LocalDate.of(2026, 1, 31), hour = 23, minute = 50, km = 5.0, durationSec = 1800, type = "RUNNING"),
            activity(2, LocalDate.of(2026, 2, 1), hour = 0, minute = 10, km = 2.0, durationSec = 2400, type = "WALKING")
        )
        val series = ProgressMath.aggregates(activities, Period.MONTH, zone, through = LocalDate.of(2026, 2, 10))
        assertEquals(2, series.size)
        assertEquals(LocalDate.of(2026, 1, 1), series[0].start)
        assertEquals(5000.0, series[0].distanceM, 0.01)
        assertEquals(1_800_000L, series[0].activeDurationMs)
        assertEquals(1, series[0].count)
        assertEquals(LocalDate.of(2026, 2, 1), series[1].start)
        assertEquals(2000.0, series[1].distanceM, 0.01)
        assertEquals(2_400_000L, series[1].activeDurationMs)
        assertEquals(1, series[1].count)
    }

    @Test
    fun activityTypeFilterIsAppliedBeforeAggregation() {
        val all = listOf(
            activity(1, LocalDate.of(2026, 1, 7), km = 5.0, type = "RUNNING"),
            activity(2, LocalDate.of(2026, 1, 8), km = 2.0, type = "WALKING")
        )
        val runs = all.filter { it.type == "RUNNING" }
        val series = ProgressMath.aggregates(runs, Period.WEEK, zone, through = LocalDate.of(2026, 1, 11))
        assertEquals(1, series.size)
        assertEquals(5000.0, series[0].distanceM, 0.01)
        assertEquals(1, series[0].count)
        assertTrue(ProgressMath.aggregates(emptyList(), Period.WEEK, zone, through = LocalDate.of(2026, 1, 11)).isEmpty())
    }

    @Test
    fun lastBucketsKeepsTheNewestPeriods() {
        val series = (0 until 15).map { i ->
            PeriodAggregate(LocalDate.of(2026, 1, 5).plusWeeks(i.toLong()), i * 1000.0, i * 60000L, i)
        }
        val last = ProgressMath.lastBuckets(series, 12)
        assertEquals(12, last.size)
        assertEquals(LocalDate.of(2026, 1, 5).plusWeeks(3), last.first().start)
        assertEquals(LocalDate.of(2026, 1, 5).plusWeeks(14), last.last().start)
        assertEquals(5, ProgressMath.lastBuckets(series.take(5), 12).size)
    }

    // ------------------------------------------------------------ records

    @Test
    fun longestDistanceAndDurationRecordsPointToTheRun() {
        val runs = listOf(
            activity(1, LocalDate.of(2026, 2, 2), km = 5.0, durationSec = 1800),
            activity(2, LocalDate.of(2026, 2, 9), km = 10.0, durationSec = 3600),
            activity(3, LocalDate.of(2026, 2, 16), km = 8.0, durationSec = 4000)
        )
        val records = ProgressMath.runningRecords(runs, emptyMap())
        assertEquals(2L, records.longestDistance?.activityId)
        assertEquals(10_000.0, records.longestDistance?.meters!!, 0.01)
        assertEquals(RecordKind.LONGEST_DISTANCE, records.longestDistance?.kind)
        assertEquals(epoch(LocalDate.of(2026, 2, 9)), records.longestDistance?.activityStartMs)
        assertEquals(3L, records.longestDuration?.activityId)
        assertEquals(4_000_000L, records.longestDuration?.durationMs)
        assertEquals(RecordKind.LONGEST_DURATION, records.longestDuration?.kind)
        assertNull(records.fastest1k)
        assertNull(records.fastest5k)
        assertNull(records.fastest10k)
        assertEquals(
            listOf(records.longestDistance, records.longestDuration, null, null, null),
            records.ordered()
        )
    }

    @Test
    fun runningRecordsIgnoreEmptyRuns() {
        val records = ProgressMath.runningRecords(emptyList(), emptyMap())
        assertNull(records.longestDistance)
        assertNull(records.longestDuration)
        assertEquals(5, records.ordered().size)
        assertTrue(records.ordered().all { it == null })
    }

    @Test
    fun fastestSegmentsNeedEnoughValidDistance() {
        // 2.5 km at 5 m/s: 1 km = 200 s. There is no 5 km or 10 km segment.
        val route = (0..25).map { i -> point(i * 100.0, i * 20.0) }
        val run = activity(1, LocalDate.of(2026, 2, 2), km = 2.5, durationSec = 500, hasRoute = true)
        val records = ProgressMath.runningRecords(listOf(run), mapOf(1L to route))
        val oneK = records.fastest1k
        assertNotNull(oneK)
        assertEquals(1L, oneK?.activityId)
        assertEquals(1_000.0, oneK?.meters!!, 0.01)
        assertEquals(200_000.0, oneK?.durationMs?.toDouble()!!, 600.0)
        assertEquals(200.0, oneK?.paceSecPerKm!!, 0.6)
        assertEquals(RecordKind.FASTEST_1K, oneK?.kind)
        assertNull(records.fastest5k)
        assertNull(records.fastest10k)
    }

    @Test
    fun fastestOneKmIsTheFastestSlidingWindowNotTheFirstKm() {
        // 500 m at 3.33 m/s, 1000 m at 5 m/s, 1000 m at 3.33 m/s.
        // The fastest 1 km is 500 m to 1500 m in 200 s.
        val route = ArrayList<TrackPoint>()
        var d = 0.0
        var t = 0.0
        route += point(d, t)
        repeat(5) { d += 100; t += 30; route += point(d, t) }
        repeat(10) { d += 100; t += 20; route += point(d, t) }
        repeat(10) { d += 100; t += 30; route += point(d, t) }

        val segment = ProgressMath.fastestSegment(route, "RUNNING", 1_000.0)!!
        assertEquals(200_000.0, segment.durationMs.toDouble(), 300.0)
        assertEquals(200.0, segment.paceSecPerKm, 0.5)
        assertEquals(150_000L, segment.startTimeMs)

        assertNull(ProgressMath.fastestSegment(route, "RUNNING", 5_000.0))
        assertNull(ProgressMath.fastestSegment(emptyList(), "RUNNING", 1_000.0))
    }

    @Test
    fun fastestFiveKmAcrossRunsPicksTheBestRunAndSkipsRunsWithoutRoute() {
        // 6 km at 4 m/s (100 m per 25 s): 5 km in 1250 s.
        val route = (0..60).map { i -> point(i * 100.0, i * 25.0) }
        val runWithRoute = activity(2, LocalDate.of(2026, 2, 9), km = 6.0, durationSec = 1500, hasRoute = true)
        val runWithoutRoute = activity(1, LocalDate.of(2026, 2, 2), km = 6.0, durationSec = 1200, hasRoute = false)
        val records = ProgressMath.runningRecords(
            listOf(runWithoutRoute, runWithRoute),
            mapOf(2L to route)
        )
        val fiveK = records.fastest5k
        assertNotNull(fiveK)
        assertEquals(2L, fiveK?.activityId)
        assertEquals(1_250_000.0, fiveK?.durationMs?.toDouble()!!, 2000.0)
        assertEquals(250.0, fiveK?.paceSecPerKm!!, 0.5)
        assertNull(records.fastest10k)
        // The same 4 m/s route also gives a 1 km record: 1000 m at 4 m/s = 250 s.
        assertNotNull(records.fastest1k)
        assertEquals(250_000.0, records.fastest1k?.durationMs?.toDouble()!!, 600.0)
    }

    @Test
    fun fastestTenKmNeedsTenKmOfValidDistance() {
        // 11 km at 5 m/s (200 m per 40 s): 10 km in 2000 s.
        val route = (0..55).map { i -> point(i * 200.0, i * 40.0) }
        val run = activity(1, LocalDate.of(2026, 2, 2), km = 11.0, durationSec = 2200, hasRoute = true)
        val records = ProgressMath.runningRecords(listOf(run), mapOf(1L to route))
        val tenK = records.fastest10k
        assertNotNull(tenK)
        assertEquals(2_000_000.0, tenK?.durationMs?.toDouble()!!, 2000.0)
        assertEquals(200.0, tenK?.paceSecPerKm!!, 0.5)
        assertEquals(RecordKind.FASTEST_10K, tenK?.kind)
    }

    @Test
    fun fastestSegmentIgnoresGpsSpikeFasterThanTwelveMs() {
        // 100 m at 5 m/s, a 1000 m jump in 5 s (200 m/s, ignored), then 1000 m at 5 m/s.
        val route = ArrayList<TrackPoint>()
        route += point(0.0, 0.0)
        route += point(100.0, 20.0)
        route += point(1100.0, 25.0) // GPS spike: ignored
        for (i in 1..10) route += point(1100.0 + i * 100.0, 25.0 + i * 20.0)

        val segment = ProgressMath.fastestSegment(route, "RUNNING", 1_000.0)!!
        // 1100 m of valid route at 5 m/s: 1000 m takes 200 s, not 25 s.
        assertEquals(200_000.0, segment.durationMs.toDouble(), 600.0)
        assertEquals(200.0, segment.paceSecPerKm, 0.6)
    }

    @Test
    fun fastestSegmentDoesNotCountPauses() {
        // 500 m at 5 m/s, 60 s pause with no movement, 500 m at 5 m/s.
        val route = ArrayList<TrackPoint>()
        route += point(0.0, 0.0)
        route += point(100.0, 20.0)
        route += point(200.0, 40.0)
        route += point(300.0, 60.0)
        route += point(400.0, 80.0)
        route += point(500.0, 100.0)
        route += point(500.2, 160.0) // pause: 0.2 m in 60 s
        route += point(600.0, 180.0)
        route += point(700.0, 200.0)
        route += point(800.0, 220.0)
        route += point(900.0, 240.0)
        route += point(1000.0, 260.0)
        route += point(1100.0, 280.0)
        val segment = ProgressMath.fastestSegment(route, "RUNNING", 1_000.0)!!
        // 1000 m at 5 m/s = 200 s of moving time; the pause is not counted.
        assertEquals(200_000.0, segment.durationMs.toDouble(), 800.0)
        assertEquals(200.0, segment.paceSecPerKm, 0.8)
    }

    // ------------------------------------------------------------ warning

    private val today = LocalDate.of(2026, 3, 2) // Monday
    private val historyStart = LocalDate.of(2026, 1, 26) // Monday, one week before the 4-week window

    private fun runsInWeeks(kmByWeekStart: Map<LocalDate, Double>, startId: Long = 1): List<ProgressActivity> {
        var id = startId
        return kmByWeekStart.map { (week, km) ->
            activity(id++, week, km = km, durationSec = (km * 300).toLong(), hasRoute = false)
        }
    }

    @Test
    fun warningShowsWhenThisWeekIsMoreThanThirtyPercentAboveTheFourWeekAverage() {
        val runs = runsInWeeks(
            mapOf(
                LocalDate.of(2026, 2, 2) to 10.0,
                LocalDate.of(2026, 2, 9) to 10.0,
                LocalDate.of(2026, 2, 16) to 10.0,
                LocalDate.of(2026, 2, 23) to 10.0,
                LocalDate.of(2026, 3, 2) to 13.1
            )
        )
        val warning = ProgressMath.runningLoadWarning(runs, today, zone, historyStart)
        assertNotNull(warning)
        assertEquals(13.1, warning!!.thisWeekKm, 0.001)
        assertEquals(10.0, warning.previousAverageKm, 0.001)
        assertEquals(31, warning.percentOver)
    }

    @Test
    fun warningDoesNotShowAtExactlyThirtyPercent() {
        val runs = runsInWeeks(
            mapOf(
                LocalDate.of(2026, 2, 2) to 10.0,
                LocalDate.of(2026, 2, 9) to 10.0,
                LocalDate.of(2026, 2, 16) to 10.0,
                LocalDate.of(2026, 2, 23) to 10.0,
                LocalDate.of(2026, 3, 2) to 13.0
            )
        )
        assertNull(ProgressMath.runningLoadWarning(runs, today, zone, historyStart))
    }

    @Test
    fun warningNeedsFourWeeksOfHistory() {
        val runs = runsInWeeks(
            mapOf(
                LocalDate.of(2026, 2, 9) to 10.0,
                LocalDate.of(2026, 2, 16) to 10.0,
                LocalDate.of(2026, 2, 23) to 10.0,
                LocalDate.of(2026, 3, 2) to 30.0
            )
        )
        // History starts on 9 Feb: the week of 2 Feb is before the first activity.
        assertNull(ProgressMath.runningLoadWarning(runs, today, zone, LocalDate.of(2026, 2, 9)))
        // With older history the same runs give a warning: (0 + 10 + 10 + 10) / 4 = 7.5 km.
        val warning = ProgressMath.runningLoadWarning(runs, today, zone, historyStart)
        assertNotNull(warning)
        assertEquals(7.5, warning!!.previousAverageKm, 0.001)
        assertNull(ProgressMath.runningLoadWarning(runs, today, zone, null))
    }

    @Test
    fun warningIsSkippedWhenPreviousAverageIsZero() {
        val runs = runsInWeeks(
            mapOf(
                LocalDate.of(2026, 1, 5) to 5.0,
                LocalDate.of(2026, 3, 2) to 20.0
            )
        )
        assertNull(ProgressMath.runningLoadWarning(runs, today, zone, LocalDate.of(2026, 1, 5)))
    }

    @Test
    fun warningUsesOnlyRunningActivities() {
        val runs = runsInWeeks(
            mapOf(
                LocalDate.of(2026, 2, 2) to 10.0,
                LocalDate.of(2026, 2, 9) to 10.0,
                LocalDate.of(2026, 2, 16) to 10.0,
                LocalDate.of(2026, 2, 23) to 10.0
            )
        )
        val walk = activity(99, LocalDate.of(2026, 3, 2), km = 25.0, type = "WALKING", durationSec = 9000)
        val onlyRuns = (runs + walk).filter { ProgressMath.isRunType(it.type) }
        // No running this week, only a long walk: no warning.
        assertNull(ProgressMath.runningLoadWarning(onlyRuns, today, zone, historyStart))
    }

    // ------------------------------------------------------------ goal and streak

    @Test
    fun goalStatusCountsConsecutiveMetWeeks() {
        val runs = runsInWeeks(
            mapOf(
                LocalDate.of(2026, 2, 2) to 25.0,
                LocalDate.of(2026, 2, 9) to 20.0,
                LocalDate.of(2026, 2, 16) to 10.0,
                LocalDate.of(2026, 2, 23) to 22.0,
                LocalDate.of(2026, 3, 2) to 5.0
            )
        )
        val status = ProgressMath.goalStatus(runs, goalKm = 20.0, today = today, zone = zone)
        assertEquals(5.0, status.currentWeekKm, 0.001)
        assertFalse(status.achieved)
        assertEquals(20.0, status.goalKm, 0.001)
        assertEquals(15.0, status.remainingKm, 0.001)
        assertEquals(0.25, status.fraction, 0.001)
        // Current week is not met yet: the streak of the previous weeks is kept.
        assertEquals(1, status.streakWeeks)
    }

    @Test
    fun goalStreakIncludesTheCurrentWeekWhenItIsMet() {
        val runs = runsInWeeks(
            mapOf(
                LocalDate.of(2026, 2, 16) to 10.0,
                LocalDate.of(2026, 2, 23) to 22.0,
                LocalDate.of(2026, 3, 2) to 20.0
            )
        )
        val status = ProgressMath.goalStatus(runs, goalKm = 20.0, today = today, zone = zone)
        assertTrue(status.achieved)
        assertEquals(1.0, status.fraction, 0.001)
        assertEquals(0.0, status.remainingKm, 0.001)
        assertEquals(2, status.streakWeeks)
    }

    @Test
    fun goalStatusWithoutRunsIsZero() {
        val status = ProgressMath.goalStatus(emptyList(), goalKm = 20.0, today = today, zone = zone)
        assertEquals(0, status.streakWeeks)
        assertFalse(status.achieved)
        assertEquals(0.0, status.currentWeekKm, 0.001)
        assertEquals(0.0, status.fraction, 0.001)
    }

    @Test
    fun weeklyRunningKmSumsRunsPerWeekOnly() {
        val runs = listOf(
            activity(1, LocalDate.of(2026, 2, 2), km = 5.0),
            activity(2, LocalDate.of(2026, 2, 4), km = 2.5),
            activity(3, LocalDate.of(2026, 2, 9), km = 4.0)
        )
        val map = ProgressMath.weeklyRunningKmByWeek(runs, zone)
        assertEquals(2, map.size)
        assertEquals(7.5, map[LocalDate.of(2026, 2, 2)]!!, 0.001)
        assertEquals(4.0, map[LocalDate.of(2026, 2, 9)]!!, 0.001)
    }

    // ------------------------------------------------------------ trends

    @Test
    fun weeklyPaceByHrZoneGroupsRunsByAverageHrZone() {
        // maxHr 200: 150 bpm = 75 % (zone 3), 110 bpm = 55 % (zone 1), 90 bpm = 45 % (no zone).
        val runs = listOf(
            activity(1, LocalDate.of(2026, 2, 2), km = 5.0, durationSec = 1800, avgHr = 150.0), // 360 s/km
            activity(2, LocalDate.of(2026, 2, 4), km = 5.0, durationSec = 1500, avgHr = 155.0), // 300 s/km
            activity(3, LocalDate.of(2026, 2, 3), km = 4.0, durationSec = 1600, avgHr = 110.0), // zone 1
            activity(4, LocalDate.of(2026, 2, 5), km = 4.0, durationSec = 1200, avgHr = 90.0),  // below zone 1
            activity(5, LocalDate.of(2026, 2, 6), km = 4.0, durationSec = 1200, avgHr = null)   // no HR
        )
        val points = ProgressMath.weeklyPaceByHrZone(runs, maxHr = 200, zone = zone)
        assertEquals(2, points.size)
        val week = LocalDate.of(2026, 2, 2)
        val zone3 = points.first { it.zone == 3 }
        assertEquals(week, zone3.weekStart)
        // (1800 s + 1500 s) / (5 km + 5 km) = 330 s/km
        assertEquals(330.0, zone3.paceSecPerKm, 0.01)
        assertEquals(2, zone3.runCount)
        val zone1 = points.first { it.zone == 1 }
        assertEquals(week, zone1.weekStart)
        assertEquals(400.0, zone1.paceSecPerKm, 0.01) // 1600 s / 4 km
        assertEquals(1, zone1.runCount)
        assertTrue(ProgressMath.weeklyPaceByHrZone(runs, maxHr = 0, zone = zone).isEmpty())
    }

    @Test
    fun weeklyPaceByHrZoneSplitsDifferentWeeks() {
        val runs = listOf(
            activity(1, LocalDate.of(2026, 2, 2), km = 5.0, durationSec = 1800, avgHr = 150.0),
            activity(2, LocalDate.of(2026, 2, 10), km = 5.0, durationSec = 1500, avgHr = 150.0)
        )
        val points = ProgressMath.weeklyPaceByHrZone(runs, maxHr = 200, zone = zone)
        assertEquals(2, points.size)
        assertEquals(LocalDate.of(2026, 2, 2), points[0].weekStart)
        assertEquals(360.0, points[0].paceSecPerKm, 0.01)
        assertEquals(LocalDate.of(2026, 2, 9), points[1].weekStart)
        assertEquals(300.0, points[1].paceSecPerKm, 0.01)
    }

    @Test
    fun weeklyAveragesGroupByWeekAndSkipEmptyValues() {
        val values = listOf(
            LocalDate.of(2026, 2, 2) to 60.0,   // Monday
            LocalDate.of(2026, 2, 8) to 64.0,   // Sunday: same week
            LocalDate.of(2026, 2, 9) to 62.0,   // next week
            LocalDate.of(2026, 2, 10) to 0.0,   // skipped
            LocalDate.of(2026, 2, 11) to -5.0   // skipped
        )
        val points = ProgressMath.weeklyAverages(values)
        assertEquals(2, points.size)
        assertEquals(LocalDate.of(2026, 2, 2), points[0].weekStart)
        assertEquals(62.0, points[0].value, 0.001)
        assertEquals(LocalDate.of(2026, 2, 9), points[1].weekStart)
        assertEquals(62.0, points[1].value, 0.001)
        assertTrue(ProgressMath.weeklyAverages(emptyList()).isEmpty())
    }

    @Test
    fun runTypeDetection() {
        assertTrue(ProgressMath.isRunType("RUNNING"))
        assertTrue(ProgressMath.isRunType("TREADMILL"))
        assertTrue(ProgressMath.isRunType("TRAIL_RUNNING"))
        assertFalse(ProgressMath.isRunType("WALKING"))
        assertFalse(ProgressMath.isRunType("BIKING"))
        assertFalse(ProgressMath.isRunType("HIKING"))
    }
}
