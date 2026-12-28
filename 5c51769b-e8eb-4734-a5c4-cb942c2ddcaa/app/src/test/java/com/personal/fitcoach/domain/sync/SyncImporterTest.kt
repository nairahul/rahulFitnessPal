package com.personal.fitcoach.domain.sync

import com.personal.fitcoach.domain.SourceId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncImporterTest {

    private val samsung = SourceId.SAMSUNG_HEALTH.key
    private val healthConnect = SourceId.HEALTH_CONNECT.key

    private val t10 = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val minute = 60_000L

    private fun activity(
        source: String,
        sourceId: String,
        type: String = "WALKING",
        start: Long = t10,
        end: Long = t10 + hour,
        distanceM: Double? = 1000.0
    ) = IncomingActivity(
        source = source,
        sourceId = sourceId,
        type = type,
        start = start,
        end = end,
        zoneOffset = 330,
        activeDurationMs = end - start,
        distanceM = distanceM,
        calories = 100.0,
        avgHr = 110.0,
        maxHr = 140.0,
        avgSpeed = 1.2,
        maxSpeed = 2.0,
        avgCadence = 120.0,
        elevationGainM = null,
        hasRoute = false,
        rawJson = "{}"
    )

    @Test
    fun healthConnectActivityIsReplacedBySamsungDuplicate() = runTest {
        val store = FakeFitnessStore()
        val importer = SyncImporter(store)

        val first = importer.apply(
            SourceId.HEALTH_CONNECT,
            SourceBatch(activities = listOf(activity(healthConnect, "hc-1")))
        )
        assertEquals(1, first.added)
        assertEquals(1, store.headers.size)

        // 10:05 to 11:05 overlaps the 10:00-11:00 HC activity by 55 of 60 minutes.
        val second = importer.apply(
            SourceId.SAMSUNG_HEALTH,
            SourceBatch(
                activities = listOf(
                    activity(samsung, "sam-1", start = t10 + 5 * minute, end = t10 + hour + 5 * minute)
                )
            )
        )
        assertEquals(1, second.added)
        assertEquals(1, second.removed)
        assertEquals(1, store.headers.size)
        assertEquals(samsung, store.headers.values.single().source)
        assertEquals("sam-1", store.headers.values.single().sourceId)
    }

    @Test
    fun healthConnectDuplicateIsSkippedWhenSamsungExists() = runTest {
        val store = FakeFitnessStore()
        val importer = SyncImporter(store)

        importer.apply(SourceId.SAMSUNG_HEALTH, SourceBatch(activities = listOf(activity(samsung, "sam-1"))))
        val result = importer.apply(
            SourceId.HEALTH_CONNECT,
            SourceBatch(activities = listOf(activity(healthConnect, "hc-1")))
        )
        assertEquals(0, result.added)
        assertEquals(0, result.updated)
        assertEquals(1, store.headers.size)
        assertEquals(samsung, store.headers.values.single().source)
    }

    @Test
    fun activitiesBelowTheOverlapLimitAreBothKept() = runTest {
        val store = FakeFitnessStore()
        val importer = SyncImporter(store)

        importer.apply(SourceId.HEALTH_CONNECT, SourceBatch(activities = listOf(activity(healthConnect, "hc-1"))))
        // 10:40-11:40 overlaps 10:00-11:00 by 20 of 60 minutes (33 %).
        val result = importer.apply(
            SourceId.SAMSUNG_HEALTH,
            SourceBatch(
                activities = listOf(
                    activity(samsung, "sam-1", start = t10 + 40 * minute, end = t10 + hour + 40 * minute)
                )
            )
        )
        assertEquals(1, result.added)
        assertEquals(0, result.removed)
        assertEquals(2, store.headers.size)
    }

    @Test
    fun differentTypesAreNotDuplicates() = runTest {
        val store = FakeFitnessStore()
        val importer = SyncImporter(store)

        importer.apply(
            SourceId.HEALTH_CONNECT,
            SourceBatch(activities = listOf(activity(healthConnect, "hc-1", type = "RUNNING")))
        )
        val result = importer.apply(
            SourceId.SAMSUNG_HEALTH,
            SourceBatch(activities = listOf(activity(samsung, "sam-1", type = "WALKING")))
        )
        assertEquals(1, result.added)
        assertEquals(2, store.headers.size)
    }

    @Test
    fun repeatedSyncAddsNothing() = runTest {
        val store = FakeFitnessStore()
        val importer = SyncImporter(store)
        val batch = SourceBatch(
            activities = listOf(
                activity(samsung, "sam-1"),
                activity(samsung, "sam-2", start = t10 + 2 * hour, end = t10 + 3 * hour)
            )
        )

        val first = importer.apply(SourceId.SAMSUNG_HEALTH, batch)
        assertEquals(2, first.added)
        assertEquals(0, first.updated)

        val second = importer.apply(SourceId.SAMSUNG_HEALTH, batch)
        assertEquals(0, second.added)
        assertEquals(2, second.updated)
        assertEquals(2, store.headers.size)
        assertEquals(2, store.headers.values.map { it.sourceId }.toSet().size)

        val hcBatch = SourceBatch(activities = listOf(activity(healthConnect, "hc-1", start = t10 + 5 * hour, end = t10 + 6 * hour)))
        importer.apply(SourceId.HEALTH_CONNECT, hcBatch)
        val hcAgain = importer.apply(SourceId.HEALTH_CONNECT, hcBatch)
        assertEquals(0, hcAgain.added)
        assertEquals(1, hcAgain.updated)
        assertEquals(3, store.headers.size)
    }

    @Test
    fun noteSurvivesSyncUpdate() = runTest {
        val store = FakeFitnessStore()
        val importer = SyncImporter(store)

        importer.apply(SourceId.SAMSUNG_HEALTH, SourceBatch(activities = listOf(activity(samsung, "sam-1"))))
        val id = store.headers.values.single().id
        store.notes[id] = "Shoes: Pegasus 41"

        val result = importer.apply(
            SourceId.SAMSUNG_HEALTH,
            SourceBatch(activities = listOf(activity(samsung, "sam-1", distanceM = 2500.0)))
        )
        assertEquals(1, result.updated)
        assertEquals(id, store.headers.values.single().id)
        assertEquals("Shoes: Pegasus 41", store.notes[id])
        assertEquals(2500.0, store.saved.getValue(id).distanceM!!, 0.001)
    }

    @Test
    fun noteOnHealthConnectDuplicateMovesToSamsungActivity() = runTest {
        val store = FakeFitnessStore()
        val importer = SyncImporter(store)

        importer.apply(SourceId.HEALTH_CONNECT, SourceBatch(activities = listOf(activity(healthConnect, "hc-1"))))
        val hcId = store.headers.values.single().id
        store.notes[hcId] = "Felt strong"

        importer.apply(SourceId.SAMSUNG_HEALTH, SourceBatch(activities = listOf(activity(samsung, "sam-1"))))
        val kept = store.headers.values.single()
        assertEquals(samsung, kept.source)
        assertEquals("Felt strong", store.notes[kept.id])
        assertTrue(store.notes[hcId] == null)
    }

    @Test
    fun deletedRecordsAreRemoved() = runTest {
        val store = FakeFitnessStore()
        val importer = SyncImporter(store)

        importer.apply(
            SourceId.SAMSUNG_HEALTH,
            SourceBatch(
                activities = listOf(
                    activity(samsung, "sam-1"),
                    activity(samsung, "sam-2", start = t10 + 2 * hour, end = t10 + 3 * hour)
                ),
                sleep = listOf(
                    IncomingSleep(samsung, "sleep-1", t10, t10 + 3600_000L, 330, 3600_000L, 80, null, "{}")
                )
            )
        )
        assertEquals(2, store.headers.size)

        val result = importer.apply(
            SourceId.SAMSUNG_HEALTH,
            SourceBatch(deletedSourceIds = listOf("sam-1", "sleep-1"))
        )
        assertEquals(2, result.removed)
        assertEquals(1, store.headers.size)
        assertEquals("sam-2", store.headers.values.single().sourceId)
        assertNotNull(store.saved[store.headers.values.single().id])
        assertTrue(store.sleep.isEmpty())
    }

    @Test
    fun routePointsAndSamplesAreReplacedOnUpdate() = runTest {
        val store = FakeFitnessStore()
        val importer = SyncImporter(store)

        fun withDetails(points: Int, samples: Int) = activity(samsung, "sam-1").copy(
            hasRoute = points > 0,
            routePoints = (0 until points).map {
                IncomingRoutePoint(time = t10 + it * 1000L, lat = 12.9 + it, lon = 77.6 + it, altitudeM = 900.0)
            },
            samples = (0 until samples).map {
                IncomingSample(time = t10 + it * 1000L, heartRate = 120.0, speed = 2.5, cadence = 160.0)
            }
        )

        importer.apply(SourceId.SAMSUNG_HEALTH, SourceBatch(activities = listOf(withDetails(3, 4))))
        val id = store.headers.values.single().id
        assertEquals(3, store.routeCounts[id])
        assertEquals(4, store.sampleCounts[id])

        importer.apply(SourceId.SAMSUNG_HEALTH, SourceBatch(activities = listOf(withDetails(1, 2))))
        assertEquals(id, store.headers.values.single().id)
        assertEquals(1, store.routeCounts[id])
        assertEquals(2, store.sampleCounts[id])
    }

    @Test
    fun dailyPatchesMergePerDay() = runTest {
        val store = FakeFitnessStore()
        val importer = SyncImporter(store)

        importer.apply(
            SourceId.SAMSUNG_HEALTH,
            SourceBatch(
                daily = listOf(
                    DailyPatchRow(date = "2026-12-01", steps = 5000),
                    DailyPatchRow(date = "2026-12-01", activeCalories = 320.0, floors = 4)
                )
            )
        )
        importer.apply(
            SourceId.HEALTH_CONNECT,
            SourceBatch(daily = listOf(DailyPatchRow(date = "2026-12-01", restingHr = 58.0)))
        )
        val row = store.daily.getValue("2026-12-01")
        assertEquals(5000, row.steps)
        assertEquals(320.0, row.activeCalories!!, 0.001)
        assertEquals(4, row.floors)
        assertEquals(58.0, row.restingHr!!, 0.001)
    }
}
