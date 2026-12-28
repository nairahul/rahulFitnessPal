package com.personal.fitcoach.domain.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class RecordParsersTest {

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject

    @Test
    fun samsungExerciseIsParsedFromReportFields() {
        val raw = json(
            """
            {
              "uid": "bf0616cd-d2ed-33cf-d825-47816bca147e",
              "startTimeMs": 1796215478000,
              "endTimeMs": 1796217678000,
              "zoneOffsetMinutes": 330,
              "updateTimeMs": 1796238756857,
              "dataSource": {
                "appId": "com.sec.android.app.shealth",
                "deviceId": "Hiatw1fx+p",
                "deviceName": "Samsung Electronics Galaxy Fit3 SM-R390 [BAND]"
              },
              "exerciseType": "WALKING",
              "sessions": [
                {
                  "startTimeMs": 1796215478000,
                  "endTimeMs": 1796217678000,
                  "durationMs": 2100000,
                  "exerciseType": "WALKING",
                  "countType": "UNDEFINED",
                  "distanceM": 2500.5,
                  "calories": 180,
                  "maxSpeedMps": 3.2,
                  "meanSpeedMps": 1.5,
                  "autoDetected": false,
                  "maxHeartRateBpm": 150,
                  "meanHeartRateBpm": 125,
                  "minHeartRateBpm": 90,
                  "meanCadence": 140,
                  "altitudeGainM": 12.5,
                  "route": [
                    {"timeMs": 1796215478000, "latitude": 12.97, "longitude": 77.59, "altitude": 905.5, "accuracy": 5.0},
                    {"timeMs": 1796215479000, "latitude": 12.971, "longitude": 77.591}
                  ],
                  "log": [
                    {"timeMs": 1796215478000, "speed": 1.4, "heartRate": 120},
                    {"timeMs": 1796215479000, "speed": 1.5, "cadence": 160, "power": 45},
                    {"timeMs": 1796215480000}
                  ]
                }
              ]
            }
            """.trimIndent()
        )

        val activity = RecordParsers.samsungActivity(raw)
        assertNotNull(activity)
        activity!!
        assertEquals("samsung_health", activity.source)
        assertEquals("bf0616cd-d2ed-33cf-d825-47816bca147e", activity.sourceId)
        assertEquals("WALKING", activity.type)
        assertEquals(1796215478000L, activity.start)
        assertEquals(1796217678000L, activity.end)
        assertEquals(330, activity.zoneOffset)
        assertEquals(2100000L, activity.activeDurationMs)
        assertEquals(2500.5, activity.distanceM!!, 0.001)
        assertEquals(180.0, activity.calories!!, 0.001)
        assertEquals(125.0, activity.avgHr!!, 0.001)
        assertEquals(150.0, activity.maxHr!!, 0.001)
        assertEquals(90.0, activity.minHr!!, 0.001)
        assertEquals(1.5, activity.avgSpeed!!, 0.001)
        assertEquals(3.2, activity.maxSpeed!!, 0.001)
        assertEquals(140.0, activity.avgCadence!!, 0.001)
        assertEquals(12.5, activity.elevationGainM!!, 0.001)
        assertEquals("UNDEFINED", activity.countType)
        assertEquals(false, activity.autoDetected)
        assertEquals("com.sec.android.app.shealth", activity.appId)
        assertEquals("Samsung Electronics Galaxy Fit3 SM-R390 [BAND]", activity.deviceName)
        assertTrue(activity.hasRoute)
        assertEquals(2, activity.routePoints.size)
        assertEquals(905.5, activity.routePoints[0].altitudeM!!, 0.001)
        assertNull(activity.routePoints[1].altitudeM)
        assertEquals(2, activity.samples.size)
        assertEquals(120.0, activity.samples[0].heartRate!!, 0.001)
        assertEquals(1.5, activity.samples[1].speed!!, 0.001)
        assertEquals(160.0, activity.samples[1].cadence!!, 0.001)
        assertEquals(45.0, activity.samples[1].power!!, 0.001)
    }

    @Test
    fun healthConnectExerciseUsesSamsungTypeNameAndReadsRoute() {
        val raw = json(
            """
            {
              "startTimeMs": 1796215478000,
              "endTimeMs": 1796217678000,
              "startZoneOffsetMinutes": 330,
              "exerciseType": 79,
              "metadata": {
                "id": "dea0d593-2e59-429d-a767-a15eccf57b2c",
                "lastModifiedTimeMs": 1796238756857,
                "dataOrigin": {"packageName": "com.sec.android.app.shealth"}
              },
              "exerciseRouteResult": {
                "exerciseRoute": {
                  "route": [
                    {
                      "timeMs": 1796215478000,
                      "latitude": 12.97,
                      "longitude": 77.59,
                      "altitude": {"meters": 905.5},
                      "horizontalAccuracy": {"meters": 5.0}
                    }
                  ]
                }
              }
            }
            """.trimIndent()
        )

        val activity = RecordParsers.healthConnectActivity(raw)
        assertNotNull(activity)
        activity!!
        assertEquals("health_connect", activity.source)
        assertEquals("dea0d593-2e59-429d-a767-a15eccf57b2c", activity.sourceId)
        assertEquals("WALKING", activity.type)
        assertEquals(1796215478000L, activity.start)
        assertEquals(1796217678000L, activity.end)
        assertEquals(330, activity.zoneOffset)
        assertEquals(2200000L, activity.activeDurationMs)
        assertNull(activity.distanceM)
        assertTrue(activity.hasRoute)
        assertEquals(1, activity.routePoints.size)
        assertEquals(12.97, activity.routePoints[0].lat, 0.001)
        assertEquals(77.59, activity.routePoints[0].lon, 0.001)
        assertEquals(905.5, activity.routePoints[0].altitudeM!!, 0.001)
        assertEquals(5.0, activity.routePoints[0].accuracyM!!, 0.001)
    }

    @Test
    fun healthConnectExerciseWithoutRouteHasNoRoutePoints() {
        val raw = json(
            """
            {
              "startTimeMs": 1000,
              "endTimeMs": 2000,
              "exerciseType": 56,
              "metadata": {"id": "hc-2"}
            }
            """.trimIndent()
        )
        val activity = RecordParsers.healthConnectActivity(raw)
        assertEquals("RUNNING", activity!!.type)
        assertFalse(activity.hasRoute)
        assertTrue(activity.routePoints.isEmpty())
    }

    @Test
    fun sleepRecordsAreParsedWithStages() {
        val samsungSleep = json(
            """
            {
              "uid": "sleep-1",
              "startTimeMs": 1798312759000,
              "endTimeMs": 1798323199000,
              "zoneOffsetMinutes": 330,
              "durationMs": 10440000,
              "sleepScore": 42,
              "dataSource": {"appId": "com.sec.android.app.shealth", "deviceId": "d", "deviceName": "Fit3"},
              "sessions": [
                {
                  "startTimeMs": 1798312759000,
                  "endTimeMs": 1798323199000,
                  "durationMs": 10440000,
                  "stages": [
                    {"startTimeMs": 1798312759000, "endTimeMs": 1798316000000, "stage": "LIGHT"}
                  ]
                }
              ]
            }
            """.trimIndent()
        )
        val sleep = RecordParsers.samsungSleep(samsungSleep)
        assertNotNull(sleep)
        sleep!!
        assertEquals("sleep-1", sleep.sourceId)
        assertEquals(42, sleep.sleepScore)
        assertEquals(10440000L, sleep.durationMs)
        assertTrue(sleep.stagesJson!!.contains("\"LIGHT\""))
        assertEquals("Fit3", sleep.deviceName)

        val hcSleep = json(
            """
            {
              "startTimeMs": 1000,
              "endTimeMs": 5000,
              "startZoneOffsetMinutes": 330,
              "title": "",
              "stages": [{"startTimeMs": 1000, "endTimeMs": 3000, "stage": 4}],
              "metadata": {"id": "hc-sleep-1"}
            }
            """.trimIndent()
        )
        val hc = RecordParsers.healthConnectSleep(hcSleep)
        assertNotNull(hc)
        hc!!
        assertEquals("hc-sleep-1", hc.sourceId)
        assertEquals(4000L, hc.durationMs)
        assertNull(hc.sleepScore)
        assertTrue(hc.stagesJson!!.contains("\"stage\":4"))
        assertNull(hc.title)
    }

    @Test
    fun spo2RecordsAreParsed() {
        val samsungSpo2 = json(
            """
            {
              "uid": "o2-1",
              "startTimeMs": 1798312759000,
              "endTimeMs": 1798323654000,
              "zoneOffsetMinutes": 330,
              "oxygenSaturation": 97,
              "minOxygenSaturation": 94,
              "maxOxygenSaturation": 100,
              "seriesData": [{"oxygenSaturation": 99, "startTimeMs": 1, "endTimeMs": 2}]
            }
            """.trimIndent()
        )
        val spo2 = RecordParsers.samsungSpo2(samsungSpo2)
        assertNotNull(spo2)
        spo2!!
        assertEquals(97.0, spo2.avgPercent!!, 0.001)
        assertEquals(94.0, spo2.minPercent!!, 0.001)
        assertEquals(100.0, spo2.maxPercent!!, 0.001)
        assertEquals(1, spo2.seriesCount)

        val hcSpo2 = json(
            """
            {
              "timeMs": 1798312759000,
              "zoneOffsetMinutes": 330,
              "percentage": {"value": 96.5},
              "metadata": {"id": "hc-o2-1"}
            }
            """.trimIndent()
        )
        val hc = RecordParsers.healthConnectSpo2(hcSpo2)
        assertNotNull(hc)
        assertEquals("hc-o2-1", hc!!.sourceId)
        assertEquals(96.5, hc.avgPercent!!, 0.001)
        assertNull(hc.minPercent)
        assertEquals(hc.start, hc.end)
    }

    @Test
    fun samsungDailyAggregatesUseLocalDay() {
        val kolkata = ZoneId.of("Asia/Kolkata")
        // 2026-11-27T18:30:00Z is 2026-11-28 00:00 in India, so the bucket day is 2026-11-27.
        val endMs = 1795804200000L

        val steps = RecordParsers.samsungSteps(
            listOf(json("""{"startTimeMs": 1795799718000, "endTimeMs": $endMs, "steps": 5858}""")),
            kolkata
        )
        assertEquals(1, steps.size)
        assertEquals("2026-11-27", steps[0].date)
        assertEquals(5858, steps[0].steps)

        val summary = RecordParsers.samsungActivitySummary(
            listOf(
                json(
                    """
                    {
                      "startTimeMs": 1795799718000,
                      "endTimeMs": $endMs,
                      "totalActiveCaloriesBurned": 320.5,
                      "totalCaloriesBurned": 400.0,
                      "totalActiveTimeMs": 3600000,
                      "totalDistance": 4800.5
                    }
                    """.trimIndent()
                )
            ),
            kolkata
        )
        assertEquals("2026-11-27", summary[0].date)
        assertEquals(320.5, summary[0].activeCalories!!, 0.001)
        assertEquals(400.0, summary[0].totalCalories!!, 0.001)
        assertEquals(3600000L, summary[0].activeDurationMs)
        assertEquals(4800.5, summary[0].distanceM!!, 0.001)
    }

    @Test
    fun floorsAreSummedPerDayAndRestingHrIsAveragedPerDay() {
        val utc = ZoneId.of("UTC")
        val floors = RecordParsers.samsungFloors(
            listOf(
                json("""{"startTimeMs": 1000, "floor": 2}"""),
                json("""{"startTimeMs": 2000, "floor": 3}"""),
                json("""{"startTimeMs": 86400000, "floor": 1}""")
            ),
            utc
        )
        val byDate = floors.associateBy { it.date }
        assertEquals(5, byDate.getValue("1970-01-01").floors)
        assertEquals(1, byDate.getValue("1970-01-02").floors)

        val resting = RecordParsers.healthConnectRestingHr(
            listOf(
                json("""{"timeMs": 1000, "beatsPerMinute": 56}"""),
                json("""{"timeMs": 2000, "beatsPerMinute": 60}"""),
                json("""{"timeMs": 86400000, "beatsPerMinute": 62}""")
            ),
            utc
        )
        val hrByDate = resting.associateBy { it.date }
        assertEquals(58.0, hrByDate.getValue("1970-01-01").restingHr!!, 0.001)
        assertEquals(62.0, hrByDate.getValue("1970-01-02").restingHr!!, 0.001)
    }

    @Test
    fun typeNamesAreMappedForDisplay() {
        assertEquals("Walking", RecordParsers.prettyType("WALKING"))
        assertEquals("Track running", RecordParsers.prettyType("TRACK_RUNNING"))
        assertEquals("WALKING", RecordParsers.hcExerciseTypeName(79))
        assertEquals("HC_999", RecordParsers.hcExerciseTypeName(999))
    }
}
