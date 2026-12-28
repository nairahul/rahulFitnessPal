package com.personal.fitcoach.data.source.samsung

import android.app.Activity
import android.content.Context
import com.personal.fitcoach.domain.SourceId
import com.personal.fitcoach.domain.sync.IncomingActivity
import com.personal.fitcoach.domain.sync.IncomingSleep
import com.personal.fitcoach.domain.sync.IncomingSpo2
import com.personal.fitcoach.domain.sync.RecordParsers
import com.personal.fitcoach.domain.sync.SourceAccess
import com.personal.fitcoach.domain.sync.SourceBatch
import com.personal.fitcoach.domain.sync.SyncSource
import com.personal.fitcoach.domain.sync.SyncState
import com.samsung.android.sdk.health.data.HealthDataService
import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.data.AggregateOperation
import com.samsung.android.sdk.health.data.data.AggregatedData
import com.samsung.android.sdk.health.data.data.Change
import com.samsung.android.sdk.health.data.data.ChangeType
import com.samsung.android.sdk.health.data.data.HealthDataPoint
import com.samsung.android.sdk.health.data.error.AuthorizationException
import com.samsung.android.sdk.health.data.error.ErrorCode
import com.samsung.android.sdk.health.data.error.HealthDataException
import com.samsung.android.sdk.health.data.error.ResolvablePlatformException
import com.samsung.android.sdk.health.data.permission.AccessType
import com.samsung.android.sdk.health.data.permission.Permission
import com.samsung.android.sdk.health.data.request.AggregateRequest
import com.samsung.android.sdk.health.data.request.ChangedDataRequest
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.InstantTimeFilter
import com.samsung.android.sdk.health.data.request.LocalTimeFilter
import com.samsung.android.sdk.health.data.request.LocalTimeGroup
import com.samsung.android.sdk.health.data.request.LocalTimeGroupUnit
import com.samsung.android.sdk.health.data.request.Ordering
import com.samsung.android.sdk.health.data.request.ReadDataRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Samsung Health side of the sync.
 *
 * - First history pass: 30-day windows over all sync data types.
 * - Later runs: readChanges (change reading) for Exercise, Sleep and Blood oxygen;
 *   Steps, Activity summary and Floors climbed are aggregates without change reading, so they
 *   are re-read from 30 days before the last successful sync.
 * - All SDK members used here were checked against samsung-health-data-api-1.1.0.aar.
 */
@Singleton
class SamsungSyncSource @Inject constructor(
    @ApplicationContext private val context: Context
) : SyncSource {

    override val id: SourceId = SourceId.SAMSUNG_HEALTH

    // ------------------------------------------------------------ permissions

    override suspend fun ensureAccess(
        activity: Activity?,
        requestHealthConnect: suspend (Set<String>) -> Set<String>
    ): SourceAccess {
        val store: HealthDataStore = try {
            HealthDataService.getStore(context)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return SourceAccess(emptySet(), describe(t))
        }

        val specs = syncSpecs()
        val permissionByKey = specs.associate { it.key to Permission.of(it.dataType, AccessType.READ) }
        var granted: Set<Permission> = try {
            store.getGrantedPermissions(permissionByKey.values.toSet())
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return SourceAccess(emptySet(), describe(t))
        }

        val missing = permissionByKey.filter { it.value !in granted }
        if (missing.isNotEmpty() && activity != null) {
            try {
                granted = granted + store.requestPermissions(missing.values.toSet(), activity)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                terminalText(t)?.let { return SourceAccess(emptySet(), it) }
                // Ask for each type alone so one bad type cannot block the others.
                for ((_, permission) in missing) {
                    try {
                        granted = granted + store.requestPermissions(setOf(permission), activity)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (ce: Throwable) {
                        terminalText(ce)?.let { return SourceAccess(emptySet(), it) }
                    }
                }
            }
        }

        val grantedKeys = permissionByKey.filter { it.value in granted }.keys
        val refused = specs.filter { it.key !in grantedKeys }
        val warning = when {
            grantedKeys.isEmpty() -> "Permission refused for all sync data types"
            refused.isNotEmpty() -> "Permission refused: " + refused.joinToString { it.label }
            else -> null
        }
        return SourceAccess(grantedKeys = grantedKeys, warning = warning)
    }

    // ------------------------------------------------------------ history windows

    override suspend fun readWindow(startDate: LocalDate, endExclusive: LocalDate): SourceBatch {
        val store = HealthDataService.getStore(context)
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        val start = startDate.atStartOfDay()
        var end = endExclusive.atStartOfDay()
        if (end.isAfter(now)) end = now
        if (!start.isBefore(end)) return SourceBatch(recordCount = 0)
        val grantedKeys = grantedSyncKeys(store)
        return readRange(store, start, end, zone, grantedKeys, DeviceNames(store)).toBatch()
    }

    // ------------------------------------------------------------ incremental

    override suspend fun readIncremental(
        state: SyncState,
        fromDate: LocalDate,
        endExclusive: LocalDate
    ): SourceBatch {
        val sinceMs = state.lastSuccessMs
            ?: error("No last successful sync time for Samsung Health")
        val store = HealthDataService.getStore(context)
        val zone = ZoneId.systemDefault()
        val now = LocalDateTime.now(zone)
        val rangeStart = fromDate.atStartOfDay()
        var rangeEnd = endExclusive.atStartOfDay()
        if (rangeEnd.isAfter(now)) rangeEnd = now

        val specsByKey = syncSpecs().associateBy { it.key }
        val grantedKeys = grantedSyncKeys(store)
        val devices = DeviceNames(store)
        val result = RangeData()
        val issues = mutableListOf<String>()

        // Change reading for the types whose SDK data type supports it.
        for (key in CHANGE_KEYS) {
            if (key !in grantedKeys) continue
            val spec = specsByKey.getValue(key)
            try {
                readChangesFor(store, spec, sinceMs, devices) { change ->
                    when (change.changeType) {
                        ChangeType.UPSERT -> change.upsertDataPoint?.let { point ->
                            collectPoint(spec, point, devices, result)
                        }
                        ChangeType.DELETE -> change.deleteDataUid?.let { uid ->
                            if (uid.isNotBlank()) result.deletedSourceIds += uid
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Fall back to a window re-read of this type from 30 days before the last sync.
                issues += "Change reading failed for ${spec.label}, re-read done instead (${describe(t)})"
                if (rangeStart.isBefore(rangeEnd)) {
                    try {
                        val raws = readTimePointsRaw(store, spec, rangeStart, rangeEnd, devices)
                        collectRaws(spec, raws, result)
                        result.rawCount += raws.size
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (ce: Throwable) {
                        issues += "${spec.label}: ${describe(ce)}"
                    }
                }
            }
        }

        // Daily aggregate types: no change reading exists, so re-read the lookback window.
        if (rangeStart.isBefore(rangeEnd)) {
            val dailyData = readDaily(store, rangeStart, rangeEnd, zone, grantedKeys)
            result.daily += dailyData.daily
            result.rawCount += dailyData.rawCount
        }

        return result.toBatch(warning = issues.takeIf { it.isNotEmpty() }?.joinToString("; "))
    }

    // ------------------------------------------------------------ reading helpers

    private suspend fun readChangesFor(
        store: HealthDataStore,
        spec: SamsungTypeSpec,
        sinceMs: Long,
        devices: DeviceNames,
        onEach: suspend (Change<HealthDataPoint>) -> Unit
    ) {
        val readable = spec.dataType as DataType.ChangeReadable<HealthDataPoint>
        val filter = InstantTimeFilter.since(Instant.ofEpochMilli(sinceMs))
        var token: String? = null
        var previousToken: String? = null
        var pages = 0
        do {
            val builder = readable.changedDataRequestBuilder
            builder.setChangeTimeFilter(filter)
            if (token != null) builder.setPageToken(token)
            val response = store.readChanges(builder.build())
            for (change in response.dataList) onEach(change)
            previousToken = token
            token = response.pageToken
            pages++
        } while (!token.isNullOrEmpty() && token != previousToken && pages < MAX_PAGES)
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun readTimePointsRaw(
        store: HealthDataStore,
        spec: SamsungTypeSpec,
        start: LocalDateTime,
        end: LocalDateTime,
        devices: DeviceNames
    ): List<JsonObject> {
        val readable =
            spec.dataType as DataType.Readable<HealthDataPoint, ReadDataRequest.DualTimeBuilder<HealthDataPoint>>
        val out = mutableListOf<JsonObject>()
        var token: String? = null
        var previousToken: String? = null
        var pages = 0
        do {
            val builder = readable.readDataRequestBuilder
            builder.setLocalTimeFilter(LocalTimeFilter.of(start, end))
            builder.setOrdering(Ordering.ASC)
            if (token != null) builder.setPageToken(token)
            val response = store.readData(builder.build())
            for (point in response.dataList) {
                val deviceName = devices.name(point.dataSource?.deviceId)
                out += SamsungRecordMapper.recordJson(point, spec.fields, deviceName)
            }
            previousToken = token
            token = response.pageToken
            pages++
        } while (!token.isNullOrEmpty() && token != previousToken && pages < MAX_PAGES)
        return out
    }

    private suspend fun <T : Any> readDailyGrouped(
        store: HealthDataStore,
        op: AggregateOperation<T, AggregateRequest.LocalTimeBuilder<T>>,
        filter: LocalTimeFilter
    ): List<AggregatedData<T>> {
        val out = mutableListOf<AggregatedData<T>>()
        var token: String? = null
        var previousToken: String? = null
        var pages = 0
        do {
            val builder = op.requestBuilder
            builder.setLocalTimeFilterWithGroup(filter, LocalTimeGroup.of(LocalTimeGroupUnit.DAILY, 1))
            if (token != null) builder.setPageToken(token)
            val response = store.aggregateData(builder.build())
            out += response.dataList
            previousToken = token
            token = response.pageToken
            pages++
        } while (!token.isNullOrEmpty() && token != previousToken && pages < MAX_PAGES)
        return out
    }

    private suspend fun readStepsRaw(
        store: HealthDataStore,
        filter: LocalTimeFilter
    ): List<JsonObject> = readDailyGrouped(store, DataType.StepsType.TOTAL, filter).map { item ->
        buildJsonObject {
            put("startTimeMs", item.startTime.toEpochMilli())
            put("endTimeMs", item.endTime.toEpochMilli())
            SamsungJson.valueToJson(item.value)?.let { put("steps", it) }
        }
    }

    private suspend fun readActivitySummaryRaw(
        store: HealthDataStore,
        filter: LocalTimeFilter
    ): List<JsonObject> {
        val merged = LinkedHashMap<Pair<Long, Long>, MutableMap<String, JsonElement>>()

        suspend fun <T : Any> merge(name: String, items: List<AggregatedData<T>>) {
            for (item in items) {
                val value = SamsungJson.valueToJson(item.value) ?: continue
                val key = item.startTime.toEpochMilli() to item.endTime.toEpochMilli()
                merged.getOrPut(key) { LinkedHashMap() }[name] = value
            }
        }

        merge(
            "totalActiveCaloriesBurned",
            readDailyGrouped(store, DataType.ActivitySummaryType.TOTAL_ACTIVE_CALORIES_BURNED, filter)
        )
        merge(
            "totalCaloriesBurned",
            readDailyGrouped(store, DataType.ActivitySummaryType.TOTAL_CALORIES_BURNED, filter)
        )
        merge(
            "totalActiveTimeMs",
            readDailyGrouped(store, DataType.ActivitySummaryType.TOTAL_ACTIVE_TIME, filter)
        )
        merge(
            "totalDistance",
            readDailyGrouped(store, DataType.ActivitySummaryType.TOTAL_DISTANCE, filter)
        )

        return merged.entries.sortedBy { it.key.first }.map { (key, values) ->
            buildJsonObject {
                put("startTimeMs", key.first)
                put("endTimeMs", key.second)
                values.forEach { (name, value) -> put(name, value) }
            }
        }
    }

    private suspend fun readRange(
        store: HealthDataStore,
        start: LocalDateTime,
        end: LocalDateTime,
        zone: ZoneId,
        grantedKeys: Set<String>,
        devices: DeviceNames
    ): RangeData {
        val result = RangeData()
        for (key in POINT_KEYS) {
            if (key !in grantedKeys) continue
            val spec = syncSpecs().first { it.key == key }
            val raws = readTimePointsRaw(store, spec, start, end, devices)
            collectRaws(spec, raws, result)
            result.rawCount += raws.size
        }
        val daily = readDaily(store, start, end, zone, grantedKeys)
        result.daily += daily.daily
        result.rawCount += daily.rawCount
        return result
    }

    private suspend fun readDaily(
        store: HealthDataStore,
        start: LocalDateTime,
        end: LocalDateTime,
        zone: ZoneId,
        grantedKeys: Set<String>
    ): RangeData {
        val result = RangeData()
        val filter = LocalTimeFilter.of(start, end)
        if ("steps" in grantedKeys) {
            val raws = readStepsRaw(store, filter)
            result.daily += RecordParsers.samsungSteps(raws, zone)
            result.rawCount += raws.size
        }
        if ("activity_summary" in grantedKeys) {
            val raws = readActivitySummaryRaw(store, filter)
            result.daily += RecordParsers.samsungActivitySummary(raws, zone)
            result.rawCount += raws.size
        }
        if ("floors_climbed" in grantedKeys) {
            val spec = syncSpecs().first { it.key == "floors_climbed" }
            val raws = readTimePointsRaw(store, spec, start, end, DeviceNames(store))
            result.daily += RecordParsers.samsungFloors(raws, zone)
            result.rawCount += raws.size
        }
        return result
    }

    private suspend fun grantedSyncKeys(store: HealthDataStore): Set<String> {
        val permissionByKey = syncSpecs().associate { it.key to Permission.of(it.dataType, AccessType.READ) }
        val granted = store.getGrantedPermissions(permissionByKey.values.toSet())
        return permissionByKey.filter { it.value in granted }.keys
    }

    private fun collectRaws(spec: SamsungTypeSpec, raws: List<JsonObject>, result: RangeData) {
        for (raw in raws) {
            when (spec.key) {
                "exercise" -> RecordParsers.samsungActivity(raw)?.let { result.activities += it }
                "sleep" -> RecordParsers.samsungSleep(raw)?.let { result.sleep += it }
                "blood_oxygen" -> RecordParsers.samsungSpo2(raw)?.let { result.spo2 += it }
            }
        }
    }

    private suspend fun collectPoint(
        spec: SamsungTypeSpec,
        point: HealthDataPoint,
        devices: DeviceNames,
        result: RangeData
    ) {
        val raw = SamsungRecordMapper.recordJson(point, spec.fields, devices.name(point.dataSource?.deviceId))
        collectRaws(spec, listOf(raw), result)
    }

    // ------------------------------------------------------------ helpers

    private class RangeData {
        val activities = mutableListOf<IncomingActivity>()
        val sleep = mutableListOf<IncomingSleep>()
        val spo2 = mutableListOf<IncomingSpo2>()
        val daily = mutableListOf<com.personal.fitcoach.domain.sync.DailyPatchRow>()
        val deletedSourceIds = mutableListOf<String>()
        var rawCount = 0

        fun toBatch(warning: String? = null): SourceBatch = SourceBatch(
            activities = activities,
            sleep = sleep,
            spo2 = spo2,
            daily = daily,
            deletedSourceIds = deletedSourceIds,
            recordCount = rawCount,
            warning = warning
        )
    }

    private class DeviceNames(private val store: HealthDataStore) {
        private val cache = HashMap<String, String?>()

        suspend fun name(deviceId: String?): String? {
            if (deviceId.isNullOrBlank()) return null
            if (cache.containsKey(deviceId)) return cache[deviceId]
            val resolved = try {
                val device = store.getDeviceManager().getDevice(deviceId)
                if (device == null) {
                    null
                } else {
                    val parts = listOfNotNull(
                        device.manufacturer?.takeIf { it.isNotBlank() },
                        device.name?.takeIf { it.isNotBlank() },
                        device.model?.takeIf { it.isNotBlank() }
                    ).distinct()
                    val type = device.deviceType?.toString()?.takeIf { it.isNotBlank() }
                    buildString {
                        append(parts.joinToString(" ").ifBlank { device.id ?: deviceId })
                        if (type != null) append(" [$type]")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                null
            }
            cache[deviceId] = resolved
            return resolved
        }
    }

    private fun syncSpecs(): List<SamsungTypeSpec> =
        SamsungTypeCatalog.specs.filter { it.key in SYNC_KEYS }

    private fun terminalText(t: Throwable): String? = when {
        t is ResolvablePlatformException -> when (t.errorCode) {
            ErrorCode.ERR_PLATFORM_NOT_INSTALLED ->
                "Samsung Health is not installed. Install it, then sync again."
            ErrorCode.ERR_OLD_VERSION_PLATFORM ->
                "Samsung Health is out of date. Update it, then sync again."
            ErrorCode.ERR_PLATFORM_DISABLED ->
                "Samsung Health is disabled. Enable it in the phone settings, then sync again."
            ErrorCode.ERR_PLATFORM_NOT_INITIALIZED ->
                "Samsung Health setup is not complete. Open Samsung Health and finish its first-run setup, then sync again."
            else -> null
        }
        t is AuthorizationException && t.errorCode == ErrorCode.ERR_ACCESS_CONTROL ->
            "Developer mode is off or the app signature is not registered (error 2003). " +
                "In Samsung Health, open Settings > About Samsung Health, tap the version line 10 times, " +
                "open Developer mode (Samsung Health Data SDK) and turn on Developer Mode for Data Read."
        else -> null
    }

    private fun describe(t: Throwable): String = terminalText(t) ?: when (t) {
        is HealthDataException -> "${t.errorCode ?: "no code"}: ${t.errorMessage}"
        else -> t.message ?: t.javaClass.simpleName
    }

    private companion object {
        const val MAX_PAGES = 2000

        val CHANGE_KEYS = listOf("exercise", "sleep", "blood_oxygen")
        val POINT_KEYS = listOf("exercise", "sleep", "blood_oxygen")
        val SYNC_KEYS = setOf(
            "exercise", "sleep", "blood_oxygen", "floors_climbed", "steps", "activity_summary"
        )
    }
}
