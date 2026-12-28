package com.personal.fitcoach.domain.track

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TrackAnalysisTest {

    private companion object {
        const val LAT0 = 12.0
        const val LON0 = 77.0
        const val METERS_PER_DEG_LAT = 111_194.93
    }

    private fun pointAt(timeSec: Long, metersNorth: Double, altitudeM: Double? = null): TrackPoint =
        TrackPoint(
            time = timeSec * 1000L,
            lat = LAT0 + metersNorth / METERS_PER_DEG_LAT,
            lon = LON0,
            altitudeM = altitudeM
        )

    /** A straight route with constant speed. Default: 100 m every 10 s = 10 m/s. */
    private fun straightRoute(
        steps: Int,
        metersPerStep: Double = 100.0,
        secondsPerStep: Long = 10L,
        altitudeAt: ((Int) -> Double?)? = null
    ): List<TrackPoint> = (0..steps).map { i ->
        pointAt(i * secondsPerStep, i * metersPerStep, altitudeAt?.invoke(i))
    }

    // ------------------------------------------------------------ distance

    @Test
    fun haversineMatchesKnownDistance() {
        val d = TrackAnalysis.haversineMeters(12.0, 77.0, 12.01, 77.0)
        assertEquals(1111.95, d, 0.5)
        assertEquals(0.0, TrackAnalysis.haversineMeters(12.0, 77.0, 12.0, 77.0), 1e-9)
    }

    // ------------------------------------------------------------ splits

    @Test
    fun splits_splitByKilometerAndIncludePartialLastSplit() {
        // 2300 m in 230 s: 3 splits (1000, 1000, 300 partial).
        val route = straightRoute(steps = 23)
        val splits = TrackAnalysis.splits(route, "RUNNING")

        assertEquals(3, splits.size)
        assertEquals(1, splits[0].index)
        assertEquals(2, splits[1].index)
        assertEquals(3, splits[2].index)
        assertEquals(1000.0, splits[0].distanceM, 0.5)
        assertEquals(1000.0, splits[1].distanceM, 0.5)
        assertEquals(300.0, splits[2].distanceM, 0.5)
        assertFalse(splits[0].isPartial)
        assertFalse(splits[1].isPartial)
        assertTrue(splits[2].isPartial)
        assertEquals(100_000.0, splits[0].durationMs.toDouble(), 250.0)
        assertEquals(100_000.0, splits[1].durationMs.toDouble(), 250.0)
        assertEquals(30_000.0, splits[2].durationMs.toDouble(), 250.0)
        assertEquals(100.0, splits[0].paceSecPerKm, 0.5)
        assertEquals(100.0, splits[1].paceSecPerKm, 0.5)
        assertEquals(100.0, splits[2].paceSecPerKm, 1.0)
        assertNull(splits[0].avgHr)
    }

    @Test
    fun splits_shortRouteIsOnePartialSplit() {
        val splits = TrackAnalysis.splits(straightRoute(steps = 3), "WALKING")
        assertEquals(1, splits.size)
        assertTrue(splits[0].isPartial)
        assertEquals(300.0, splits[0].distanceM, 0.5)
        assertEquals(30_000.0, splits[0].durationMs.toDouble(), 100.0)
    }

    @Test
    fun splits_emptyOrSinglePointRouteHasNoSplits() {
        assertTrue(TrackAnalysis.splits(emptyList(), "RUNNING").isEmpty())
        assertTrue(TrackAnalysis.splits(listOf(pointAt(0, 0.0)), "RUNNING").isEmpty())
    }

    @Test
    fun splits_runningSkipsGpsJumpFasterThanTwelveMetersPerSecond() {
        val route = listOf(
            pointAt(0, 0.0),
            pointAt(10, 300.0), // 30 m/s: GPS jump, ignored for running
            pointAt(20, 400.0)  // 100 m in 10 s: accepted
        )
        val running = TrackAnalysis.splits(route, "RUNNING")
        assertEquals(1, running.size)
        assertEquals(100.0, running[0].distanceM, 0.5)
        assertEquals(10_000.0, running[0].durationMs.toDouble(), 50.0)

        // The same limit applies to walking.
        val walking = TrackAnalysis.splits(route, "WALKING")
        assertEquals(100.0, walking[0].distanceM, 0.5)

        // Cycling has no 12 m/s limit.
        val biking = TrackAnalysis.splits(route, "BIKING")
        assertEquals(1, biking.size)
        assertEquals(400.0, biking[0].distanceM, 1.0)
        assertEquals(20_000.0, biking[0].durationMs.toDouble(), 50.0)
    }

    @Test
    fun splits_speedLimitBoundaryIsTwelveMetersPerSecond() {
        val atLimit = listOf(pointAt(0, 0.0), pointAt(10, 120.0))   // 12.0 m/s
        val aboveLimit = listOf(pointAt(0, 0.0), pointAt(10, 121.0)) // 12.1 m/s

        assertEquals(120.0, TrackAnalysis.splits(atLimit, "RUNNING").single().distanceM, 0.5)
        assertTrue(TrackAnalysis.splits(aboveLimit, "RUNNING").isEmpty())
        assertEquals(121.0, TrackAnalysis.splits(aboveLimit, "BIKING").single().distanceM, 0.5)
    }

    @Test
    fun splits_pauseIsNotCountedInDistanceOrTime() {
        val route = listOf(
            pointAt(0, 0.0),
            pointAt(10, 50.0),  // 5 m/s
            pointAt(70, 50.2),  // 0.2 m in 60 s: pause, ignored
            pointAt(80, 100.0)  // 49.8 m in 10 s: accepted
        )
        val splits = TrackAnalysis.splits(route, "RUNNING")
        assertEquals(1, splits.size)
        assertEquals(99.8, splits[0].distanceM, 0.5)
        assertEquals(20_000.0, splits[0].durationMs.toDouble(), 100.0)
        // 20 s / 99.8 m = 200.4 s per km
        assertEquals(200.4, splits[0].paceSecPerKm, 1.0)
    }

    @Test
    fun splits_averageHeartRatePerSplit() {
        // 2000 m in 200 s: split 1 clock [0, 100 s), split 2 clock [100 s, 200 s).
        val route = straightRoute(steps = 20)
        val samples = listOf(
            TrackSample(time = 5_000, heartRate = 120.0),
            TrackSample(time = 50_000, heartRate = 140.0),
            TrackSample(time = 105_000, heartRate = 160.0),
            TrackSample(time = 150_000, heartRate = 180.0),
            TrackSample(time = 190_000, heartRate = 200.0)
        )
        val splits = TrackAnalysis.splits(route, "RUNNING", samples)
        assertEquals(2, splits.size)
        assertEquals(130.0, splits[0].avgHr!!, 0.01)
        assertEquals(180.0, splits[1].avgHr!!, 0.01)
    }

    @Test
    fun splits_elevationChangePerSplit() {
        // 1 m rise per 100 m, 2000 m in total: +10 m per km.
        val route = straightRoute(steps = 20, altitudeAt = { i -> i * 1.0 })
        val splits = TrackAnalysis.splits(route, "RUNNING")
        assertEquals(2, splits.size)
        assertEquals(10.0, splits[0].elevationChangeM!!, 0.01)
        assertEquals(10.0, splits[1].elevationChangeM!!, 0.01)

        // No altitude in the route: no elevation value.
        val flat = TrackAnalysis.splits(straightRoute(steps = 10), "RUNNING")
        assertNull(flat.single().elevationChangeM)
    }

    // ------------------------------------------------------------ heart rate zones

    @Test
    fun zones_assignsTimeToFiveZonesAndCapsAboveMax() {
        // maxHr 200. Each pair attributes its time to the earlier sample's zone.
        val samples = listOf(
            TrackSample(0, heartRate = 90.0),     // 45 %: below zone 1
            TrackSample(10_000, heartRate = 110.0),  // 55 %: zone 1
            TrackSample(20_000, heartRate = 130.0),  // 65 %: zone 2
            TrackSample(30_000, heartRate = 150.0),  // 75 %: zone 3
            TrackSample(40_000, heartRate = 170.0),  // 85 %: zone 4
            TrackSample(50_000, heartRate = 190.0),  // 95 %: zone 5
            TrackSample(60_000, heartRate = 210.0),  // 105 %: zone 5
            TrackSample(70_000, heartRate = 205.0),  // 102.5 %: zone 5
            TrackSample(200_000, heartRate = 100.0)  // gap 130 s: ignored
        )
        val summary = TrackAnalysis.zones(samples, maxHr = 200)

        assertEquals(5, summary.zones.size)
        assertEquals(1, summary.zones[0].zone)
        assertEquals(50, summary.zones[0].lowerPct)
        assertEquals(60, summary.zones[0].upperPct)
        assertEquals(5, summary.zones[4].zone)
        assertEquals(90, summary.zones[4].lowerPct)
        assertEquals(100, summary.zones[4].upperPct)
        assertEquals(10_000L, summary.zones[0].durationMs)
        assertEquals(10_000L, summary.zones[1].durationMs)
        assertEquals(10_000L, summary.zones[2].durationMs)
        assertEquals(10_000L, summary.zones[3].durationMs)
        assertEquals(20_000L, summary.zones[4].durationMs)
        assertEquals(10_000L, summary.belowFirstZoneMs)
        assertEquals(60_000L, summary.totalMs)
        assertEquals(200, summary.maxHr)
        assertEquals(10_000.0 / 60_000.0 * 100.0, summary.percent(0), 0.001)
    }

    @Test
    fun zones_zoneIndexBoundaries() {
        assertNull(TrackAnalysis.zoneIndex(49.99))
        assertEquals(0, TrackAnalysis.zoneIndex(50.0))
        assertEquals(0, TrackAnalysis.zoneIndex(59.99))
        assertEquals(1, TrackAnalysis.zoneIndex(60.0))
        assertEquals(1, TrackAnalysis.zoneIndex(69.99))
        assertEquals(2, TrackAnalysis.zoneIndex(70.0))
        assertEquals(2, TrackAnalysis.zoneIndex(79.99))
        assertEquals(3, TrackAnalysis.zoneIndex(80.0))
        assertEquals(3, TrackAnalysis.zoneIndex(89.99))
        assertEquals(4, TrackAnalysis.zoneIndex(90.0))
        assertEquals(4, TrackAnalysis.zoneIndex(100.0))
        assertEquals(4, TrackAnalysis.zoneIndex(120.0))
    }

    @Test
    fun zones_usesEarlierSampleOfEachPairAndIgnoresShortOrEmptyData() {
        // 150 bpm = 75 % of 200 -> zone 3 (index 2), then 100 bpm = 50 % -> zone 1 (index 0).
        val samples = listOf(
            TrackSample(0, heartRate = 150.0),
            TrackSample(30_000, heartRate = 100.0),
            TrackSample(60_000, heartRate = 150.0)
        )
        val summary = TrackAnalysis.zones(samples, 200)
        assertEquals(30_000L, summary.zones[2].durationMs)
        assertEquals(30_000L, summary.zones[0].durationMs)
        assertEquals(0L, summary.belowFirstZoneMs)
        assertEquals(60_000L, summary.totalMs)

        val empty = TrackAnalysis.zones(emptyList(), 190)
        assertEquals(0L, empty.totalMs)
        assertTrue(empty.zones.all { it.durationMs == 0L && it.zone >= 1 && it.zone <= 5 })
    }

    @Test
    fun zones_gapOfExactlySixtySecondsCounts() {
        val samples = listOf(
            TrackSample(0, heartRate = 150.0),
            TrackSample(60_000, heartRate = 150.0),
            TrackSample(120_001, heartRate = 150.0) // gap 60.001 s: ignored
        )
        val summary = TrackAnalysis.zones(samples, 200)
        assertEquals(60_000L, summary.zones[2].durationMs)
        assertEquals(60_000L, summary.totalMs)
    }

    // ------------------------------------------------------------ charts

    @Test
    fun charts_useDistanceWhenRouteExists() {
        val route = straightRoute(steps = 10, altitudeAt = { i -> 100.0 + i }) // 1000 m in 100 s
        val samples = listOf(
            TrackSample(0, heartRate = 100.0, cadence = 160.0),
            TrackSample(50_000, heartRate = 150.0, cadence = 170.0)
        )
        val splits = TrackAnalysis.splits(route, "RUNNING", samples)
        val charts = TrackAnalysis.charts(route, "RUNNING", samples, activityStartMs = 0L, splits = splits)

        assertTrue(charts.xIsDistance)
        assertEquals(1, charts.pace.size)
        assertEquals(1.0f, charts.pace[0].x, 0.01f)
        assertEquals(100.0f, charts.pace[0].y, 1.0f)

        assertEquals(2, charts.heartRate.size)
        assertEquals(0.0f, charts.heartRate[0].x, 0.01f)
        assertEquals(0.5f, charts.heartRate[1].x, 0.02f)
        assertEquals(150.0f, charts.heartRate[1].y, 0.01f)

        assertEquals(2, charts.cadence.size)
        assertEquals(170.0f, charts.cadence[1].y, 0.01f)

        assertTrue(charts.elevation.isNotEmpty())
        assertEquals(0.0f, charts.elevation.first().x, 0.01f)
        assertEquals(100.0f, charts.elevation.first().y, 0.01f)
        assertEquals(1.0f, charts.elevation.last().x, 0.02f)
        assertEquals(110.0f, charts.elevation.last().y, 0.01f)
    }

    @Test
    fun charts_useTimeWhenNoRoute() {
        val samples = listOf(
            TrackSample(60_000, heartRate = 120.0, cadence = 80.0),
            TrackSample(120_000, heartRate = 140.0, cadence = 84.0)
        )
        val charts = TrackAnalysis.charts(emptyList(), "STRENGTH_TRAINING", samples, activityStartMs = 0L)

        assertFalse(charts.xIsDistance)
        assertEquals(2, charts.heartRate.size)
        assertEquals(1.0f, charts.heartRate[0].x, 0.001f)
        assertEquals(2.0f, charts.heartRate[1].x, 0.001f)
        assertEquals(2, charts.cadence.size)
        assertTrue(charts.pace.isEmpty())
        assertTrue(charts.elevation.isEmpty())
    }

    @Test
    fun charts_hideSeriesWithoutData() {
        val charts = TrackAnalysis.charts(
            points = straightRoute(steps = 5),
            type = "RUNNING",
            samples = listOf(TrackSample(10_000, heartRate = null, cadence = null)),
            activityStartMs = 0L
        )
        assertTrue(charts.xIsDistance)
        assertTrue(charts.heartRate.isEmpty())
        assertTrue(charts.cadence.isEmpty())
        assertTrue(charts.pace.isEmpty())
        assertTrue(charts.elevation.isEmpty())
    }

    // ------------------------------------------------------------ labels and formats

    private fun utcMillis(hour: Int): Long =
        ZonedDateTime.of(2026, 1, 15, hour, 30, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli()

    @Test
    fun defaultTitleUsesTimeOfDayAndType() {
        val zone = ZoneId.of("UTC")
        assertEquals("Morning Run", ActivityLabels.defaultTitle("RUNNING", utcMillis(7), zone))
        assertEquals("Morning Walk", ActivityLabels.defaultTitle("WALKING", utcMillis(11), zone))
        assertEquals("Afternoon Run", ActivityLabels.defaultTitle("RUNNING", utcMillis(14), zone))
        assertEquals("Evening Run", ActivityLabels.defaultTitle("RUNNING", utcMillis(19), zone))
        assertEquals("Night Run", ActivityLabels.defaultTitle("RUNNING", utcMillis(23), zone))
        assertEquals("Night Run", ActivityLabels.defaultTitle("RUNNING", utcMillis(3), zone))
    }

    @Test
    fun titlePrefersNoteThenSourceTitleThenDefault() {
        val zone = ZoneId.of("UTC")
        val start = utcMillis(7)
        assertEquals(" Tempo ".trim(), ActivityLabels.title(" Tempo ", "Source title", "RUNNING", start, zone))
        assertEquals("Source title", ActivityLabels.title("  ", "Source title", "RUNNING", start, zone))
        assertEquals("Morning Run", ActivityLabels.title(null, null, "RUNNING", start, zone))
        assertEquals("Morning Run", ActivityLabels.title(" ", "", "RUNNING", start, zone))
    }

    @Test
    fun paceAndSpeedFormulas() {
        // 30 min for 5 km = 360 s per km = 6:00 /km
        val pace = ActivityLabels.paceSecPerKm(durationMs = 1_800_000, distanceM = 5000.0)!!
        assertEquals(360.0, pace, 0.001)
        assertEquals("6:00 /km", ActivityLabels.formatPace(pace))

        // 10 km in 30 min = 20 km/h
        val speed = ActivityLabels.speedKmh(durationMs = 1_800_000, distanceM = 10_000.0)!!
        assertEquals(20.0, speed, 0.001)
        assertEquals("20.0 km/h", ActivityLabels.formatSpeed(speed))

        assertEquals("5:12 /km", ActivityLabels.formatPace(312.0))
        assertEquals("5:00 /km", ActivityLabels.formatPace(300.4))
        assertEquals("5:12", ActivityLabels.formatPaceShort(312.0))
        assertEquals("–", ActivityLabels.formatPace(0.0))

        assertNull(ActivityLabels.paceSecPerKm(null, 1000.0))
        assertNull(ActivityLabels.paceSecPerKm(1000L, 0.0))
        assertNull(ActivityLabels.paceSecPerKm(1000L, null))
        assertNull(ActivityLabels.paceSecPerKm(0L, 1000.0))
        assertNull(ActivityLabels.speedKmh(1_800_000, null))
        assertNull(ActivityLabels.speedKmh(null, 10_000.0))
    }

    @Test
    fun distanceFormatting() {
        assertEquals("850 m", ActivityLabels.formatDistanceKm(850.0))
        assertEquals("5.00 km", ActivityLabels.formatDistanceKm(5000.0))
        assertEquals("2.35 km", ActivityLabels.formatDistanceKm(2350.0))
    }

    @Test
    fun cyclingIsDetectedByTypeName() {
        assertTrue(ActivityLabels.isCycling("BIKING"))
        assertTrue(ActivityLabels.isCycling("STATIONARY_BIKING"))
        assertFalse(ActivityLabels.isCycling("RUNNING"))
        assertFalse(ActivityLabels.isCycling("WALKING"))
    }
}
