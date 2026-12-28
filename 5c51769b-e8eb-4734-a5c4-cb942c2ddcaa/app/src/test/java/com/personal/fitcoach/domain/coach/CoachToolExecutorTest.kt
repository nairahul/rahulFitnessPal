package com.personal.fitcoach.domain.coach

import com.personal.fitcoach.domain.progress.ProgressActivity
import com.personal.fitcoach.domain.progress.ProgressMath
import com.personal.fitcoach.domain.track.TrackPoint
import com.personal.fitcoach.domain.track.TrackSample
import com.personal.fitcoach.util.TimeFormat
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Tests for the seven coach tools against a fixture database.
 * All dates and times use UTC so that assertions are stable in any time zone.
 */
class CoachToolExecutorTest {

    private val utc: ZoneOffset = ZoneOffset.UTC

    // ------------------------------------------------------------ fixture

    private fun ts(date: String, time: String = "07:00"): Long =
        LocalDateTime.parse("${date}T$time").toInstant(utc).toEpochMilli()

    private fun act(
        id: Long,
        type: String,
        date: String,
        km: Double?,
        durationMs: Long,
        avgHr: Double? = null,
        hasRoute: Boolean = false,
        maxHr: Double? = null,
        calories: Double? = null,
        elevationGainM: Double? = null,
        customTitle: String? = null,
        deviceName: String? = null
    ): CoachActivity {
        val start = ts(date)
        return CoachActivity(
            id = id,
            type = type,
            startMs = start,
            endMs = start + durationMs,
            activeDurationMs = durationMs,
            distanceM = km?.let { it * 1000.0 },
            calories = calories,
            avgHr = avgHr,
            maxHr = maxHr,
            avgCadence = null,
            elevationGainM = elevationGainM,
            hasRoute = hasRoute,
            customTitle = customTitle,
            deviceName = deviceName
        )
    }

    private val fixtureActivities: List<CoachActivity> = listOf(
        act(1, "RUNNING", "2026-02-02", 5.0, 1_800_000, avgHr = 140.0),
        act(
            2, "RUNNING", "2026-02-09", 10.0, 3_000_000, avgHr = 150.0, hasRoute = true,
            maxHr = 176.0, calories = 640.0, elevationGainM = 42.0, deviceName = "Galaxy Watch"
        ),
        act(3, "RUNNING", "2026-02-03", 4.2, 1_058_400, avgHr = 162.0, hasRoute = true),
        act(4, "WALKING", "2026-02-10", 3.0, 2_400_000, avgHr = 100.0),
        act(5, "BIKING", "2026-02-11", 20.0, 3_600_000, avgHr = 130.0),
        act(6, "RUNNING", "2026-02-16", 10.4, 3_100_000, avgHr = 148.0),
        act(7, "RUNNING", "2026-02-18", 12.0, 3_600_000, avgHr = 152.0),
        act(8, "TREADMILL", "2026-01-10", 6.0, 1_900_000, avgHr = 142.0),
        act(9, "RUNNING", "2026-02-20", 9.0, 2_790_000, avgHr = 146.0),
        act(10, "RUNNING", "2026-02-21", 8.6, 2_700_000, avgHr = 144.0),
        act(11, "RUNNING", "2026-02-05", 9.0, 2_790_000, avgHr = 145.0),
        act(12, "RUNNING", "2026-02-06", 9.0, 2_790_000, avgHr = 145.0),
        act(13, "RUNNING", "2026-02-07", 9.0, 2_790_000, avgHr = 145.0),
        act(14, "RUNNING", "2026-02-08", 9.0, 2_790_000, avgHr = 145.0)
    )

    private val fixtureNotes: List<CoachNote> = listOf(
        CoachNote(
            activityId = 2,
            title = "Long Sunday run",
            notes = "felt strong",
            effort1to10 = 8,
            feeling = "Good",
            shoes = "Pegasus 41"
        )
    )

    private val fixtureDaily: List<CoachDailyRow> = listOf(
        CoachDailyRow(LocalDate.parse("2026-02-02"), 55.0),
        CoachDailyRow(LocalDate.parse("2026-02-03"), 54.0),
        CoachDailyRow(LocalDate.parse("2026-02-04"), 56.0),
        CoachDailyRow(LocalDate.parse("2026-02-10"), 52.0)
    )

    private val fixtureSleep: List<CoachSleepNight> = listOf(
        CoachSleepNight(LocalDate.parse("2026-02-03"), 27_000_000, 80),
        CoachSleepNight(LocalDate.parse("2026-02-04"), 23_400_000, 70),
        CoachSleepNight(LocalDate.parse("2026-02-11"), 28_800_000, 85)
    )

    private val fixtureSpo2: List<CoachSpo2Reading> = listOf(
        CoachSpo2Reading(LocalDate.parse("2026-02-03"), ts("2026-02-03", "06:00"), 97.0, 95.0),
        CoachSpo2Reading(LocalDate.parse("2026-02-04"), ts("2026-02-04", "06:00"), 96.0, 93.0),
        CoachSpo2Reading(LocalDate.parse("2026-02-12"), ts("2026-02-12", "06:00"), 98.0, 96.0)
    )

    private class FixtureStore(
        private val activities: List<CoachActivity> = emptyList(),
        private val routes: Map<Long, List<TrackPoint>> = emptyMap(),
        private val samples: Map<Long, List<TrackSample>> = emptyMap(),
        private val daily: List<CoachDailyRow> = emptyList(),
        private val sleep: List<CoachSleepNight> = emptyList(),
        private val spo2: List<CoachSpo2Reading> = emptyList(),
        private val notes: List<CoachNote> = emptyList()
    ) : CoachStore {
        override suspend fun activities(): List<CoachActivity> = activities
        override suspend fun routePoints(activityId: Long): List<TrackPoint> = routes[activityId].orEmpty()
        override suspend fun samples(activityId: Long): List<TrackSample> = samples[activityId].orEmpty()
        override suspend fun dailySummaries(): List<CoachDailyRow> = daily
        override suspend fun sleepNights(): List<CoachSleepNight> = sleep
        override suspend fun spo2Readings(): List<CoachSpo2Reading> = spo2
        override suspend fun notes(): List<CoachNote> = notes
    }

    private class FakeWeather(
        private val result: WeatherHour? = WeatherHour(
            temperatureC = 21.5,
            feelsLikeC = 21.0,
            humidityPct = 68.0,
            precipitationMm = 0.0,
            windKmh = 9.5,
            weatherCode = 2
        )
    ) : WeatherFetcher {
        var lat: Double? = null
        var lon: Double? = null
        var date: LocalDate? = null
        var hour: Int? = null

        override suspend fun fetch(latRounded: Double, lonRounded: Double, date: LocalDate, hour: Int): WeatherHour? {
            this.lat = latRounded
            this.lon = lonRounded
            this.date = date
            this.hour = hour
            return result
        }
    }

    private val lat0 = 12.97164
    private val lon0 = 77.59456
    // A hair under the true value (111 194.9266), so each 100 m step measures 100.00002 m.
    // A route of 100 steps is then a little over 10 km, and the 5 km and 10 km records exist.
    private val metersPerDegLat = 111_194.9

    /** A straight route north from (lat0, lon0) with [points] points. */
    private fun route(startMs: Long, metersStep: Double, secondsStep: Double, points: Int): List<TrackPoint> =
        (0 until points).map { i ->
            TrackPoint(
                time = startMs + Math.round(i * secondsStep * 1000.0),
                lat = lat0 + (i * metersStep) / metersPerDegLat,
                lon = lon0,
                altitudeM = 800.0 + i * 2.0
            )
        }

    // 10 km in 50:00, 100 m per 30 s, heart rate 150 all the way.
    private val route2 = route(ts("2026-02-09"), metersStep = 100.0, secondsStep = 30.0, points = 101)
    private val samples2 = (0 until 100).map { i ->
        TrackSample(time = ts("2026-02-09") + i * 30_000L, heartRate = 150.0)
    }

    // 4.2 km in 17:38.4, 100 m per 25.2 s -> 4:12 /km.
    private val route3 = route(ts("2026-02-03"), metersStep = 100.0, secondsStep = 25.2, points = 43)

    private fun store(
        activities: List<CoachActivity> = fixtureActivities,
        routes: Map<Long, List<TrackPoint>> = mapOf(2L to route2, 3L to route3),
        samples: Map<Long, List<TrackSample>> = mapOf(2L to samples2),
        daily: List<CoachDailyRow> = fixtureDaily,
        sleep: List<CoachSleepNight> = fixtureSleep,
        spo2: List<CoachSpo2Reading> = fixtureSpo2,
        notes: List<CoachNote> = fixtureNotes
    ): CoachStore = FixtureStore(activities, routes, samples, daily, sleep, spo2, notes)

    private fun executor(
        store: CoachStore = store(),
        weather: WeatherFetcher = FakeWeather()
    ): CoachToolExecutor = CoachToolExecutor(
        store = store,
        weather = weather,
        maxHr = { 200 },
        zone = utc,
        today = { LocalDate.of(2026, 2, 25) }
    )

    private fun run(tool: String, args: JsonObject, ex: CoachToolExecutor = executor()): JsonObject =
        runBlocking { ex.execute(tool, args) }

    private fun JsonObject.obj(key: String): JsonObject = this[key] as JsonObject

    private fun JsonObject.arr(key: String): JsonArray = this[key] as JsonArray

    private fun JsonObject.text(key: String): String = (this[key] as JsonPrimitive).content

    private fun JsonObject.num(key: String): Double = (this[key] as JsonPrimitive).double

    private fun JsonObject.hasError(): Boolean = this["error"] != null

    // ------------------------------------------------------------ find_activities

    @Test
    fun findActivitiesFiltersByRunTypeDateAndSortsByDistance() {
        val result = run(
            "find_activities",
            buildJsonObject {
                put("type", "RUNNING")
                put("from", "2026-02-01")
                put("to", "2026-02-28")
                put("sortBy", "distance")
                put("order", "desc")
                put("limit", 3)
            }
        )
        assertEquals(3, result.num("count").toInt())
        assertEquals(11, result.num("matched").toInt())
        val ids = result.arr("activities").map { (it as JsonObject).num("id").toLong() }
        assertEquals(listOf(7L, 6L, 2L), ids)

        val longest = result.arr("activities")[0] as JsonObject
        assertEquals("RUNNING", longest.text("type"))
        assertEquals("2026-02-18", longest.text("date"))
        assertEquals("2026-02-18T07:00Z", longest.text("start"))
        assertEquals(12.0, longest.num("distanceKm"), 1e-9)
        assertEquals("1:00:00", longest.text("duration"))
        assertEquals(60.0, longest.num("durationMin"), 1e-9)
        assertEquals("5:00 /km", longest.text("pace"))
        assertEquals(300.0, longest.num("paceSecPerKm"), 1e-9)
        assertEquals(152.0, longest.num("avgHrBpm"), 1e-9)
        assertFalse(longest["hasRoute"]!!.let { (it as JsonPrimitive).content.toBoolean() })
    }

    @Test
    fun findActivitiesUsesNewestFirstByDefaultAndCapsTheLimit() {
        val all = run("find_activities", buildJsonObject { put("limit", 100) })
        assertEquals(14, all.num("count").toInt())
        assertEquals(14, all.num("matched").toInt())
        val first = all.arr("activities")[0] as JsonObject
        assertEquals(10L, first.num("id").toLong())
        // limit 0 is clamped to 1.
        val one = run("find_activities", buildJsonObject { put("limit", 0) })
        assertEquals(1, one.num("count").toInt())
    }

    @Test
    fun findActivitiesNeverReturnsMoreThanTwentyRows() {
        val many = (1..30).map { i ->
            act(i.toLong(), "WALKING", "2026-02-01", 1.0, 600_000, avgHr = 90.0)
        }
        val ex = executor(store = store(activities = many, notes = emptyList()))
        val result = run("find_activities", buildJsonObject { put("limit", 50) }, ex)
        assertEquals(20, result.num("count").toInt())
        assertEquals(30, result.num("matched").toInt())
        assertEquals(20, result.arr("activities").size)
    }

    @Test
    fun findActivitiesMatchesRunFamilyAndShowsSpeedForCycling() {
        val runs = run("find_activities", buildJsonObject { put("type", "RUNNING"); put("limit", 20) })
        val runIds = runs.arr("activities").map { (it as JsonObject).num("id").toLong() }
        assertTrue("TREADMILL is part of the run family", 8L in runIds)
        assertEquals(12, runs.arr("activities").size)

        val bike = run("find_activities", buildJsonObject { put("type", "BIKING") })
        assertEquals(1, bike.num("count").toInt())
        val ride = bike.arr("activities")[0] as JsonObject
        assertEquals(20.0, ride.num("speedKmh"), 1e-9)
        assertNull("Cycling has speed, not pace", ride["pace"])

        val walk = run("find_activities", buildJsonObject { put("type", "WALKING") })
        val walkRow = walk.arr("activities")[0] as JsonObject
        assertEquals("13:20 /km", walkRow.text("pace"))
        assertEquals(100.0, walkRow.num("avgHrBpm"), 1e-9)
    }

    @Test
    fun findActivitiesGivesTitleFromUserNoteFirst() {
        val result = run("find_activities", buildJsonObject { put("type", "RUNNING"); put("from", "2026-02-09"); put("to", "2026-02-09") })
        val row = result.arr("activities")[0] as JsonObject
        assertEquals(2L, row.num("id").toLong())
        assertEquals("Long Sunday run", row.text("title"))
    }

    @Test
    fun findActivitiesReturnsErrorsForBadInput() {
        assertTrue(run("find_activities", buildJsonObject { put("from", "09-02-2026") }).hasError())
        assertTrue(run("find_activities", buildJsonObject { put("from", "2026-02-10"); put("to", "2026-02-01") }).hasError())
        assertTrue(run("find_activities", buildJsonObject { put("sortBy", "pace") }).hasError())
        assertTrue(run("find_activities", buildJsonObject { put("order", "up") }).hasError())
        assertTrue(run("no_such_tool", buildJsonObject { }).hasError())
    }

    // ------------------------------------------------------------ get_activity

    @Test
    fun getActivityReturnsSummarySplitsZonesAndNotes() {
        val result = run("get_activity", buildJsonObject { put("id", 2) })
        assertEquals(2L, result.num("id").toLong())
        assertEquals("Long Sunday run", result.text("title"))
        assertEquals("2026-02-09", result.text("date"))

        val summary = result.obj("summary")
        assertEquals(10.0, summary.num("distanceKm"), 1e-9)
        assertEquals("50:00", summary.text("duration"))
        assertEquals(50.0, summary.num("durationMin"), 1e-9)
        assertEquals("5:00 /km", summary.text("pace"))
        assertEquals(150.0, summary.num("avgHrBpm"), 1e-9)
        assertEquals(176.0, summary.num("maxHrBpm"), 1e-9)
        assertEquals(640.0, summary.num("caloriesKcal"), 1e-9)
        assertEquals(42.0, summary.num("elevationGainM"), 1e-9)
        assertEquals("Galaxy Watch", summary.text("device"))
        assertTrue(summary.text("hasRoute").toBoolean())

        val splits = result.arr("splits").map { it as JsonObject }
        assertEquals(10, splits.size)
        assertEquals(1, splits[0].num("km").toInt())
        assertEquals(1.0, splits[0].num("distanceKm"), 1e-9)
        assertEquals("5:00 /km", splits[0].text("pace"))
        assertEquals(300.0, splits[0].num("paceSecPerKm"), 1e-9)
        assertEquals(150.0, splits[0].num("avgHrBpm"), 1e-9)
        assertEquals(10, splits[9].num("km").toInt())
        assertEquals("5:00 /km", splits[9].text("pace"))
        // 2 m of climb per 100 m -> +20 m in one kilometre.
        assertEquals(20.0, splits[0].num("elevationChangeM"), 1e-6)
        assertFalse(splits[0].text("partial").toBoolean())

        assertEquals(200.0, result.num("maxHrUsedBpm"), 1e-9)
        val zones = result.arr("zones").map { it as JsonObject }
        assertEquals(5, zones.size)
        // 150 bpm of 200 = 75 % -> zone 3 (70-80 %).
        assertEquals(3, zones[2].num("zone").toInt())
        assertEquals("70-80", zones[2].text("rangePct"))
        // 100 samples 30 s apart give 99 intervals: 2970 s = 49.5 min.
        assertEquals(49.5, zones[2].num("minutes"), 0.05)
        assertEquals(100.0, zones[2].num("percentOfZoneTime"), 1e-9)
        assertEquals(0.0, zones[0].num("minutes"), 1e-9)

        val notes = result.obj("notes")
        assertEquals("Long Sunday run", notes.text("title"))
        assertEquals("felt strong", notes.text("text"))
        assertEquals(8, notes.num("effort1to10").toInt())
        assertEquals("Good", notes.text("feeling"))
        assertEquals("Pegasus 41", notes.text("shoes"))
    }

    @Test
    fun getActivityWithoutRouteOrNoteReturnsNoSplitsAndNullNotes() {
        val result = run("get_activity", buildJsonObject { put("id", 1) })
        assertEquals(0, result.arr("splits").size)
        assertNull(result["zones"])
        assertEquals(JsonNull, result["notes"])
        assertEquals("6:00 /km", result.obj("summary").text("pace"))

        val missing = run("get_activity", buildJsonObject { put("id", 999) })
        assertTrue(missing.hasError())
        assertTrue(run("get_activity", buildJsonObject { }).hasError())
    }

    @Test
    fun getActivityNeverIncludesCoordinatesOrRoutePoints() {
        val result = run("get_activity", buildJsonObject { put("id", 2) })
        val text = result.toString()
        assertFalse(text.contains("\"lat\""))
        assertFalse(text.contains("\"lon\""))
        assertFalse(text.contains("route"))
        assertFalse(text.contains("12.97"))
        assertFalse(text.contains("77.59"))
        assertFalse(text.contains("altitude"))
    }

    // ------------------------------------------------------------ get_records

    @Test
    fun getRecordsMatchesProgressTabRunningRecords() {
        val result = run("get_records", buildJsonObject { })
        assertEquals("RUNNING", result.text("type"))
        val records = result.obj("records")

        // Same calculation as the Progress tab.
        val progressRuns = fixtureActivities.filter { ProgressMath.isRunType(it.type) }.map {
            ProgressActivity(it.id, it.type, it.startMs, it.endMs, it.activeDurationMs, it.distanceM, it.avgHr, it.hasRoute)
        }
        val expected = ProgressMath.runningRecords(progressRuns, mapOf(2L to route2, 3L to route3))

        val longestDistance = records.obj("longestDistance")
        assertEquals(expected.longestDistance!!.activityId, longestDistance.num("activityId").toLong())
        assertEquals(7L, longestDistance.num("activityId").toLong())
        assertEquals("2026-02-18", longestDistance.text("date"))
        assertEquals(12.0, longestDistance.num("distanceKm"), 1e-9)

        val longestDuration = records.obj("longestDuration")
        assertEquals(7L, longestDuration.num("activityId").toLong())
        assertEquals("1:00:00", longestDuration.text("duration"))

        val fastest1k = records.obj("fastest1Km")
        assertEquals(3L, fastest1k.num("activityId").toLong())
        assertEquals(252.0, fastest1k.num("paceSecPerKm"), 1e-6)
        assertEquals("4:12 /km", fastest1k.text("pace"))
        assertEquals(252.0, fastest1k.num("durationSec"), 1e-9)
        assertEquals(expected.fastest1k!!.activityId, fastest1k.num("activityId").toLong())

        val fastest5k = records.obj("fastest5Km")
        assertEquals(2L, fastest5k.num("activityId").toLong())
        assertEquals(expected.fastest5k!!.durationMs, fastest5k.num("durationSec").toLong() * 1000L)
        assertEquals("5:00 /km", fastest5k.text("pace"))

        val fastest10k = records.obj("fastest10Km")
        assertEquals(2L, fastest10k.num("activityId").toLong())
        assertEquals(
            TimeFormat.durationShort(expected.fastest10k!!.durationMs!!),
            fastest10k.text("duration")
        )
        assertEquals("2026-02-09", fastest10k.text("date"))
        assertEquals("5:00 /km", fastest10k.text("pace"))
    }

    @Test
    fun getRecordsForNonRunTypeReturnsOnlyDistanceAndDuration() {
        val result = run("get_records", buildJsonObject { put("type", "WALKING") })
        assertEquals("WALKING", result.text("type"))
        val records = result.obj("records")
        val longestDistance = records.obj("longestDistance")
        assertEquals(4L, longestDistance.num("activityId").toLong())
        assertEquals(3.0, longestDistance.num("distanceKm"), 1e-9)
        val longestDuration = records.obj("longestDuration")
        assertEquals(4L, longestDuration.num("activityId").toLong())
        assertEquals("40:00", longestDuration.text("duration"))
        assertNull(records["fastest1Km"])
        assertNotNull(result["note"])

        val none = run("get_records", buildJsonObject { put("type", "SWIMMING") })
        assertEquals(JsonNull, none.obj("records")["longestDistance"])
    }

    // ------------------------------------------------------------ get_period_summary

    @Test
    fun periodSummaryGroupsByWeekWithZeroFilledBuckets() {
        val result = run(
            "get_period_summary",
            buildJsonObject {
                put("from", "2026-02-01")
                put("to", "2026-02-28")
                put("groupBy", "week")
            }
        )
        assertEquals("2026-02-01", result.text("from"))
        assertEquals("2026-02-28", result.text("to"))

        val totals = result.obj("totals")
        assertEquals(13, totals.num("count").toInt())
        assertEquals(118.2, totals.num("distanceKm"), 1e-9)
        assertEquals(586.8, totals.num("activeMin"), 1e-9)
        val byType = totals.obj("byType")
        assertEquals(11, byType.obj("RUNNING").num("count").toInt())
        assertEquals(95.2, byType.obj("RUNNING").num("distanceKm"), 1e-9)
        assertEquals(1, byType.obj("WALKING").num("count").toInt())
        assertEquals(3.0, byType.obj("WALKING").num("distanceKm"), 1e-9)
        assertEquals(1, byType.obj("BIKING").num("count").toInt())
        assertEquals(20.0, byType.obj("BIKING").num("distanceKm"), 1e-9)

        // Weeks start on Monday: 2026-01-26 (the week that holds Feb 1) comes first and is empty.
        val groups = result.arr("groups").map { it as JsonObject }
        assertEquals(5, groups.size)
        assertEquals("2026-01-26", groups[0].text("period"))
        assertEquals(0, groups[0].num("count").toInt())
        // Week Feb 2: ids 1, 3, 11, 12, 13, 14 -> 5 + 4.2 + 9 + 9 + 9 + 9 = 45.2 km.
        assertEquals("2026-02-02", groups[1].text("period"))
        assertEquals(6, groups[1].num("count").toInt())
        assertEquals(45.2, groups[1].num("distanceKm"), 1e-9)
        // Week Feb 9: ids 2, 4, 5 -> 10 + 3 + 20 = 33.0 km.
        assertEquals("2026-02-09", groups[2].text("period"))
        assertEquals(3, groups[2].num("count").toInt())
        assertEquals(33.0, groups[2].num("distanceKm"), 1e-9)
        // Week Feb 16: ids 6, 7, 9, 10 -> 10.4 + 12 + 9 + 8.6 = 40.0 km.
        assertEquals("2026-02-16", groups[3].text("period"))
        assertEquals(4, groups[3].num("count").toInt())
        assertEquals(40.0, groups[3].num("distanceKm"), 1e-9)
        assertEquals("2026-02-23", groups[4].text("period"))
        assertEquals(0, groups[4].num("count").toInt())
        assertEquals(0.0, groups[4].num("distanceKm"), 1e-9)
    }

    @Test
    fun periodSummaryGroupsByDayMonthAndType() {
        val byDay = run(
            "get_period_summary",
            buildJsonObject {
                put("from", "2026-02-09")
                put("to", "2026-02-11")
                put("groupBy", "day")
            }
        )
        val dayGroups = byDay.arr("groups").map { it as JsonObject }
        assertEquals(listOf("2026-02-09", "2026-02-10", "2026-02-11"), dayGroups.map { it.text("period") })
        assertEquals(listOf(1, 1, 1), dayGroups.map { it.num("count").toInt() })
        assertEquals(listOf(10.0, 3.0, 20.0), dayGroups.map { it.num("distanceKm") })

        val byType = run(
            "get_period_summary",
            buildJsonObject {
                put("from", "2026-02-01")
                put("to", "2026-02-28")
                put("groupBy", "type")
            }
        )
        val typeGroups = byType.arr("groups").map { it as JsonObject }
        assertEquals(listOf("BIKING", "RUNNING", "WALKING"), typeGroups.map { it.text("period") })

        val byMonth = run(
            "get_period_summary",
            buildJsonObject { put("from", "2026-01-01"); put("to", "2026-02-28"); put("groupBy", "month") }
        )
        val monthGroups = byMonth.arr("groups").map { it as JsonObject }
        assertEquals(listOf("2026-01-01", "2026-02-01"), monthGroups.map { it.text("period") })
        assertEquals(1, monthGroups[0].num("count").toInt())
        assertEquals(6.0, monthGroups[0].num("distanceKm"), 1e-9)
        assertEquals(13, monthGroups[1].num("count").toInt())
    }

    @Test
    fun periodSummaryDefaultsAndErrors() {
        val defaults = run("get_period_summary", buildJsonObject { })
        assertEquals("2026-02-25", defaults.text("to"))
        assertEquals("2026-01-29", defaults.text("from"))
        assertEquals("week", defaults.text("groupBy"))

        assertTrue(
            run("get_period_summary", buildJsonObject { put("from", "2026-02-10"); put("to", "2026-02-01") }).hasError()
        )
        assertTrue(run("get_period_summary", buildJsonObject { put("groupBy", "year") }).hasError())
        assertTrue(run("get_period_summary", buildJsonObject { put("from", "bad") }).hasError())
        // A day grouping over 10 years is refused.
        assertTrue(
            run("get_period_summary", buildJsonObject { put("from", "2016-01-01"); put("to", "2026-01-01"); put("groupBy", "day") })
                .hasError()
        )
    }

    // ------------------------------------------------------------ get_recovery

    @Test
    fun getRecoveryReturnsSleepRestingHrAndSpo2() {
        val result = run(
            "get_recovery",
            buildJsonObject { put("from", "2026-02-01"); put("to", "2026-02-07") }
        )
        val sleep = result.obj("sleep")
        assertEquals(2, sleep.num("nights").toInt())
        assertEquals(7.0, sleep.num("avgHours"), 1e-9)
        val nights = sleep.arr("byNight").map { it as JsonObject }
        assertEquals(listOf("2026-02-03", "2026-02-04"), nights.map { it.text("date") })
        assertEquals(7.5, nights[0].num("hours"), 1e-9)
        assertEquals(80, nights[0].num("score").toInt())
        assertEquals(6.5, nights[1].num("hours"), 1e-9)

        val hr = result.obj("restingHr")
        assertEquals(3, hr.num("days").toInt())
        assertEquals(55.0, hr.num("avgBpm"), 1e-9)
        val hrDays = hr.arr("byDay").map { it as JsonObject }
        assertEquals(listOf("2026-02-02", "2026-02-03", "2026-02-04"), hrDays.map { it.text("date") })
        assertEquals(listOf(55.0, 54.0, 56.0), hrDays.map { it.num("bpm") })

        val spo2 = result.obj("spo2")
        assertEquals(2, spo2.num("days").toInt())
        assertEquals(96.5, spo2.num("avgPct"), 1e-9)
        val spo2Days = spo2.arr("byDay").map { it as JsonObject }
        assertEquals(listOf("2026-02-03", "2026-02-04"), spo2Days.map { it.text("date") })
        assertEquals(97.0, spo2Days[0].num("avgPct"), 1e-9)
        assertEquals(95.0, spo2Days[0].num("minPct"), 1e-9)
        assertEquals(96.0, spo2Days[1].num("avgPct"), 1e-9)
        assertEquals(93.0, spo2Days[1].num("minPct"), 1e-9)
    }

    @Test
    fun getRecoveryShowsEmptySectionsWhenDataIsMissing() {
        val result = run(
            "get_recovery",
            buildJsonObject { put("from", "2025-01-01"); put("to", "2025-01-05") }
        )
        assertEquals(0, result.obj("sleep").num("nights").toInt())
        assertEquals(0, result.obj("sleep").arr("byNight").size)
        assertEquals(0, result.obj("restingHr").num("days").toInt())
        assertEquals(0, result.obj("spo2").num("days").toInt())
        assertNull(result.obj("sleep")["avgHours"])
    }

    @Test
    fun getRecoveryListsAtMostThirtyOneNewestItems() {
        val start = LocalDate.parse("2026-01-01")
        val sleep = (0 until 40).map { i ->
            CoachSleepNight(start.plusDays(i.toLong()), 25_200_000, null)
        }
        val ex = executor(store = store(sleep = sleep, daily = emptyList(), spo2 = emptyList()))
        val result = run("get_recovery", buildJsonObject { put("from", "2026-01-01"); put("to", "2026-02-28") }, ex)
        val sleepJson = result.obj("sleep")
        assertEquals(40, sleepJson.num("nights").toInt())
        val nights = sleepJson.arr("byNight").map { it as JsonObject }
        assertEquals(31, nights.size)
        assertEquals("2026-01-10", nights.first().text("date"))
        assertEquals("2026-02-09", nights.last().text("date"))
        assertEquals(7.0, sleepJson.num("avgHours"), 1e-9)

        assertTrue(run("get_recovery", buildJsonObject { put("from", "2026-02-10"); put("to", "2026-02-01") }, ex).hasError())
    }

    // ------------------------------------------------------------ find_similar_runs

    @Test
    fun findSimilarRunsReturnsUpToFiveNewestWithinFifteenPercent() {
        val result = run("find_similar_runs", buildJsonObject { put("id", 2) })
        assertEquals(2L, result.num("activityId").toLong())
        assertEquals("RUNNING", result.text("type"))
        assertEquals(10.0, result.num("distanceKm"), 1e-9)
        assertEquals(15, result.num("distanceWindowPct").toInt())
        assertEquals(5, result.num("similarCount").toInt())
        val similar = result.arr("similar").map { it as JsonObject }
        // 7 runs are within 8.5..11.5 km: 6, 9, 10, 11, 12, 13, 14. The 5 newest come first.
        assertEquals(listOf(10L, 9L, 6L, 14L, 13L), similar.map { it.num("id").toLong() })
        assertTrue(similar.none { it.num("id").toLong() == 2L })
        assertEquals("2026-02-21", similar[0].text("date"))
        assertEquals(8.6, similar[0].num("distanceKm"), 1e-9)
    }

    @Test
    fun findSimilarRunsNeedsSameTypeAndDistance() {
        // Treadmill run has no other treadmill run.
        val treadmill = run("find_similar_runs", buildJsonObject { put("id", 8) })
        assertEquals(0, treadmill.num("similarCount").toInt())
        assertEquals(0, treadmill.arr("similar").size)

        // The walking session (3 km) is outside 15 % of every run, and type differs.
        val walk = run("find_similar_runs", buildJsonObject { put("id", 4) })
        assertEquals(0, walk.num("similarCount").toInt())

        assertTrue(run("find_similar_runs", buildJsonObject { put("id", 999) }).hasError())
        assertTrue(run("find_similar_runs", buildJsonObject { }).hasError())

        val noDistance = FixtureStore(
            activities = listOf(
                CoachActivity(
                    id = 99, type = "RUNNING", startMs = ts("2026-02-02"), endMs = ts("2026-02-02") + 1_000_000,
                    activeDurationMs = 1_000_000, distanceM = null, calories = null, avgHr = null, maxHr = null,
                    avgCadence = null, elevationGainM = null, hasRoute = false, customTitle = null, deviceName = null
                )
            )
        )
        val ex = executor(store = noDistance)
        assertTrue(run("find_similar_runs", buildJsonObject { put("id", 99) }, ex).hasError())
    }

    // ------------------------------------------------------------ get_weather

    @Test
    fun getWeatherRoundsCoordinatesAndHidesThemFromTheResult() {
        val weather = FakeWeather()
        val ex = executor(weather = weather)
        val result = run("get_weather", buildJsonObject { put("activityId", 2) }, ex)

        assertEquals(12.97, weather.lat!!, 1e-9)
        assertEquals(77.59, weather.lon!!, 1e-9)
        assertEquals(LocalDate.parse("2026-02-09"), weather.date)
        assertEquals(7, weather.hour)

        assertEquals(2L, result.num("activityId").toLong())
        assertEquals("2026-02-09", result.text("date"))
        assertEquals("07:00", result.text("time"))
        assertEquals(21.5, result.num("temperatureC"), 1e-9)
        assertEquals(21.0, result.num("feelsLikeC"), 1e-9)
        assertEquals(68.0, result.num("humidityPct"), 1e-9)
        assertEquals(0.0, result.num("precipitationMm"), 1e-9)
        assertEquals(9.5, result.num("windKmh"), 1e-9)
        assertEquals("Partly cloudy", result.text("conditions"))
        assertEquals("Open-Meteo", result.text("source"))

        val text = result.toString()
        assertFalse("lat must not be in the tool result", text.contains("12.97"))
        assertFalse("lon must not be in the tool result", text.contains("77.59"))
        assertFalse(text.contains("latitude"))
        assertFalse(text.contains("longitude"))
    }

    @Test
    fun getWeatherFailsCleanlyWithoutRouteOrData() {
        val ex = executor(weather = FakeWeather())
        assertTrue(run("get_weather", buildJsonObject { put("activityId", 1) }, ex).hasError())
        assertTrue(run("get_weather", buildJsonObject { put("activityId", 999) }, ex).hasError())

        val noData = executor(weather = FakeWeather(result = null))
        assertTrue(run("get_weather", buildJsonObject { put("activityId", 2) }, noData).hasError())
    }

    @Test
    fun weatherConditionsCoverCommonOpenMeteoCodes() {
        val ex = executor()
        // 0 = clear sky, 3 = overcast, 61 = rain, 95 = thunderstorm.
        val cases = listOf(0 to "Clear sky", 3 to "Overcast", 61 to "Rain", 95 to "Thunderstorm")
        val store = FixtureStore(
            activities = fixtureActivities,
            routes = mapOf(2L to route2),
            samples = mapOf(2L to samples2),
            notes = fixtureNotes
        )
        for ((code, label) in cases) {
            val exWithCode = executor(
                store = store,
                weather = FakeWeather(WeatherHour(temperatureC = 10.0, weatherCode = code))
            )
            val result = run("get_weather", buildJsonObject { put("activityId", 2) }, exWithCode)
            assertEquals(label, result.text("conditions"))
            assertNull(result["feelsLikeC"])
            assertNull(result["humidityPct"])
        }
        // Unused executor check keeps the helper honest.
        assertNotNull(ex)
    }

    @Test
    fun toolDeclarationsMatchTheExecutorToolNames() {
        val names = CoachToolDefinitions.declarations.map { it["name"]!!.let { n -> (n as JsonPrimitive).content } }
        assertEquals(
            listOf(
                "find_activities",
                "get_activity",
                "get_records",
                "get_period_summary",
                "get_recovery",
                "find_similar_runs",
                "get_weather"
            ),
            names
        )
        for (declaration in CoachToolDefinitions.declarations) {
            val parameters = declaration["parameters"] as JsonObject
            assertEquals("object", (parameters["type"] as JsonPrimitive).content)
            assertNotNull(parameters["properties"])
        }
        val find = CoachToolDefinitions.declarations.first()
        val limit = (find["parameters"] as JsonObject)["properties"].let { it as JsonObject }["limit"] as JsonObject
        assertTrue((limit["description"] as JsonPrimitive).content.contains("1 to 20"))
    }
}
