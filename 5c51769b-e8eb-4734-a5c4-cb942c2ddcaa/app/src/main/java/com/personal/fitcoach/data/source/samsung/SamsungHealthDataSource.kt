package com.personal.fitcoach.data.source.samsung

import android.app.Activity
import android.content.Context
import com.personal.fitcoach.domain.FitnessDataSource
import com.personal.fitcoach.domain.Highlight
import com.personal.fitcoach.domain.PermissionState
import com.personal.fitcoach.domain.SampleRecord
import com.personal.fitcoach.domain.SourceId
import com.personal.fitcoach.domain.SourceReport
import com.personal.fitcoach.domain.SourceStatus
import com.personal.fitcoach.domain.TypeReport
import com.personal.fitcoach.domain.report.FieldCounter
import com.personal.fitcoach.domain.report.Sanitizer
import com.personal.fitcoach.util.TimeFormat
import com.samsung.android.sdk.health.data.HealthDataService
import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.data.AggregateOperation
import com.samsung.android.sdk.health.data.data.AggregatedData
import com.samsung.android.sdk.health.data.data.HealthDataPoint
import com.samsung.android.sdk.health.data.data.UserDataPoint
import com.samsung.android.sdk.health.data.error.AuthorizationException
import com.samsung.android.sdk.health.data.error.ErrorCode
import com.samsung.android.sdk.health.data.error.HealthDataException
import com.samsung.android.sdk.health.data.error.ResolvablePlatformException
import com.samsung.android.sdk.health.data.permission.AccessType
import com.samsung.android.sdk.health.data.permission.Permission
import com.samsung.android.sdk.health.data.request.AggregateRequest
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.LocalDateFilter
import com.samsung.android.sdk.health.data.request.LocalTimeFilter
import com.samsung.android.sdk.health.data.request.LocalTimeGroup
import com.samsung.android.sdk.health.data.request.LocalTimeGroupUnit
import com.samsung.android.sdk.health.data.request.Ordering
import com.samsung.android.sdk.health.data.request.ReadDataRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Primary source: Samsung Health Data SDK, READ access only.
 *
 * Every SDK class and member used here was checked against samsung-health-data-api-1.1.0.aar.
 */
@Singleton
class SamsungHealthDataSource @Inject constructor(
    @ApplicationContext private val context: Context
) : FitnessDataSource {

    override val id: SourceId = SourceId.SAMSUNG_HEALTH

    private val mutex = Mutex()

    @Volatile
    private var resolvable: ResolvablePlatformException? = null

    override fun resolve(activity: Activity): Boolean {
        val failure = resolvable ?: return false
        return try {
            failure.resolve(activity)
            true
        } catch (t: Throwable) {
            false
        }
    }

    override suspend fun probe(activity: Activity?, days: Int): SourceReport = mutex.withLock {
        resolvable = null
        val store: HealthDataStore = try {
            HealthDataService.getStore(context)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return@withLock terminalFailure(t) ?: genericFailure(t)
        }

        val specs = SamsungTypeCatalog.specs
        val permissionByKey: Map<String, Permission> =
            specs.associate { it.key to Permission.of(it.dataType, AccessType.READ) }
        val allPermissions: Set<Permission> = permissionByKey.values.toSet()

        val granted = LinkedHashSet<Permission>()
        val requestErrors = LinkedHashMap<String, String>()

        try {
            granted += store.getGrantedPermissions(allPermissions)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return@withLock terminalFailure(t) ?: genericFailure(t)
        }

        // Ask for every type that is not granted yet. A refused type must not block the others.
        val missingKeys = specs.map { it.key }.filter { permissionByKey.getValue(it) !in granted }
        if (missingKeys.isNotEmpty() && activity != null) {
            val missing = missingKeys.map { permissionByKey.getValue(it) }.toSet()
            try {
                granted += store.requestPermissions(missing, activity)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                terminalFailure(t)?.let { return@withLock it }
                // The whole request failed. Ask for each type alone so one bad type cannot block the rest.
                for (key in missingKeys) {
                    try {
                        granted += store.requestPermissions(setOf(permissionByKey.getValue(key)), activity)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (ce: Throwable) {
                        terminalFailure(ce)?.let { return@withLock it }
                        requestErrors[key] = describe(ce)
                    }
                }
            }
        }

        val zone = ZoneId.systemDefault()
        val endLocal = LocalDateTime.now(zone).truncatedTo(ChronoUnit.SECONDS)
        val startLocal = endLocal.minusDays(days.toLong())
        val startDate = startLocal.toLocalDate()
        val endDate = endLocal.toLocalDate()
        val deviceNames = DeviceNameResolver(store)

        val types = specs.map { spec ->
            val permission = permissionByKey.getValue(spec.key)
            val isGranted = permission in granted
            val exploitOnly = spec.kind == SamsungReadKind.PERMISSION_ONLY
            when {
                exploitOnly -> TypeReport(
                    key = spec.key,
                    label = spec.label,
                    permission = if (isGranted) PermissionState.GRANTED else PermissionState.REFUSED,
                    readSupported = false,
                    note = if (isGranted) {
                        "No read call exists for this type. Route points come inside Exercise sessions."
                    } else {
                        "Permission refused. Route points inside Exercise sessions may be missing."
                    }
                )
                !isGranted -> TypeReport(
                    key = spec.key,
                    label = spec.label,
                    permission = PermissionState.REFUSED,
                    readSupported = true,
                    error = requestErrors[spec.key] ?: "Permission refused"
                )
                else -> readType(store, spec, startLocal, endLocal, startDate, endDate, deviceNames)
            }
        }

        val refused = types.filter { it.permission == PermissionState.REFUSED }
        val allowed = types.count { it.permission == PermissionState.GRANTED }
        val statusTitle: String
        val statusDetail: String
        if (refused.isEmpty()) {
            statusTitle = "Permissions granted"
            statusDetail = "$allowed of ${specs.size} data types allowed."
        } else {
            statusTitle = "Permission refused for ${refused.size} of ${specs.size} types"
            statusDetail = "Refused: ${refused.joinToString { it.label }}. Other types are not blocked."
        }
        SourceReport(
            source = SourceId.SAMSUNG_HEALTH,
            status = SourceStatus.READY,
            statusTitle = statusTitle,
            statusDetail = statusDetail,
            types = types
        )
    }

    // ---------------------------------------------------------------- reading

    private suspend fun readType(
        store: HealthDataStore,
        spec: SamsungTypeSpec,
        startLocal: LocalDateTime,
        endLocal: LocalDateTime,
        startDate: LocalDate,
        endDate: LocalDate,
        devices: DeviceNameResolver
    ): TypeReport {
        return try {
            val acc = TypeAccumulator()
            when (spec.kind) {
                SamsungReadKind.TIME_POINTS -> readTimePoints(store, spec, startLocal, endLocal, devices, acc)
                SamsungReadKind.DATE_POINTS -> readDatePoints(store, spec, startDate, endDate, acc)
                SamsungReadKind.USER_PROFILE -> readUserProfile(store, spec, acc)
                SamsungReadKind.STEPS_DAILY -> readSteps(store, LocalTimeFilter.of(startLocal, endLocal), acc)
                SamsungReadKind.ACTIVITY_SUMMARY_DAILY ->
                    readActivitySummary(store, LocalTimeFilter.of(startLocal, endLocal), acc)
                SamsungReadKind.GOAL_AGGREGATE ->
                    readGoals(store, spec, LocalDateFilter.of(startDate, endDate), acc)
                SamsungReadKind.PERMISSION_ONLY -> Unit
            }
            val aggregateNote = when (spec.kind) {
                SamsungReadKind.STEPS_DAILY,
                SamsungReadKind.ACTIVITY_SUMMARY_DAILY,
                SamsungReadKind.GOAL_AGGREGATE ->
                    "Aggregated by day. Samsung Health aggregated data carries no source device."
                else -> null
            }
            buildTypeReport(spec, acc, aggregateNote)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            TypeReport(
                key = spec.key,
                label = spec.label,
                permission = PermissionState.GRANTED,
                readSupported = true,
                error = describe(t)
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun readTimePoints(
        store: HealthDataStore,
        spec: SamsungTypeSpec,
        start: LocalDateTime,
        end: LocalDateTime,
        devices: DeviceNameResolver,
        acc: TypeAccumulator
    ) {
        val readable = spec.dataType as DataType.Readable<HealthDataPoint, ReadDataRequest.DualTimeBuilder<HealthDataPoint>>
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
                val json = SamsungRecordMapper.recordJson(point, spec.fields, deviceName)
                acc.add(json, point.startTime?.toEpochMilli(), point.endTime?.toEpochMilli(), deviceName)
            }
            previousToken = token
            token = response.pageToken
            pages++
        } while (!token.isNullOrEmpty() && token != previousToken && pages < MAX_PAGES)
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun readDatePoints(
        store: HealthDataStore,
        spec: SamsungTypeSpec,
        startDate: LocalDate,
        endDate: LocalDate,
        acc: TypeAccumulator
    ) {
        val readable = spec.dataType as DataType.Readable<HealthDataPoint, ReadDataRequest.LocalDateBuilder<HealthDataPoint>>
        var token: String? = null
        var previousToken: String? = null
        var pages = 0
        do {
            val builder = readable.readDataRequestBuilder
            builder.setLocalDateFilter(LocalDateFilter.of(startDate, endDate))
            builder.setOrdering(Ordering.ASC)
            if (token != null) builder.setPageToken(token)
            val response = store.readData(builder.build())
            for (point in response.dataList) {
                val json = SamsungRecordMapper.recordJson(point, spec.fields, null)
                acc.add(json, point.startTime?.toEpochMilli(), point.endTime?.toEpochMilli(), null)
            }
            previousToken = token
            token = response.pageToken
            pages++
        } while (!token.isNullOrEmpty() && token != previousToken && pages < MAX_PAGES)
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun readUserProfile(store: HealthDataStore, spec: SamsungTypeSpec, acc: TypeAccumulator) {
        val readable = spec.dataType as DataType.Readable<UserDataPoint, ReadDataRequest.UserProfileBuilder>
        val response = store.readData(readable.readDataRequestBuilder.build())
        val point = response.dataList.firstOrNull() ?: return
        val json = buildJsonObject {
            for (field in spec.profileFields) {
                val value = SamsungJson.valueToJson(field.get(point)) ?: continue
                put(field.name, value)
            }
        }
        if (json.isNotEmpty()) acc.add(json, null, null, null)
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

    private suspend fun readSteps(store: HealthDataStore, filter: LocalTimeFilter, acc: TypeAccumulator) {
        val items = readDailyGrouped(store, DataType.StepsType.TOTAL, filter)
        for (item in items) {
            val startMs = item.startTime.toEpochMilli()
            val endMs = item.endTime.toEpochMilli()
            val json = buildJsonObject {
                put("startTimeMs", startMs)
                put("endTimeMs", endMs)
                SamsungJson.valueToJson(item.value)?.let { put("steps", it) }
            }
            acc.add(json, startMs, endMs, null)
        }
    }

    private suspend fun readActivitySummary(store: HealthDataStore, filter: LocalTimeFilter, acc: TypeAccumulator) {
        val merged = LinkedHashMap<Pair<Long, Long>, MutableMap<String, JsonElement>>()

        fun <T : Any> merge(name: String, items: List<AggregatedData<T>>) {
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

        for ((key, values) in merged.entries.sortedBy { it.key.first }) {
            val json = buildJsonObject {
                put("startTimeMs", key.first)
                put("endTimeMs", key.second)
                values.forEach { (name, value) -> put(name, value) }
            }
            acc.add(json, key.first, key.second, null)
        }
    }

    private suspend fun readGoals(
        store: HealthDataStore,
        spec: SamsungTypeSpec,
        filter: LocalDateFilter,
        acc: TypeAccumulator
    ) {
        val merged = LinkedHashMap<Pair<Long, Long>, MutableMap<String, JsonElement>>()
        for (op in spec.goalOps) {
            var token: String? = null
            var previousToken: String? = null
            var pages = 0
            do {
                val result = op.read(store, filter, token)
                for (bucket in result.buckets) {
                    val value = SamsungJson.valueToJson(bucket.value) ?: continue
                    merged.getOrPut(bucket.startMs to bucket.endMs) { LinkedHashMap() }[op.name] = value
                }
                previousToken = token
                token = result.pageToken
                pages++
            } while (!token.isNullOrEmpty() && token != previousToken && pages < MAX_PAGES)
        }
        for ((key, values) in merged.entries.sortedBy { it.key.first }) {
            val json = buildJsonObject {
                put("startTimeMs", key.first)
                put("endTimeMs", key.second)
                values.forEach { (name, value) -> put(name, value) }
            }
            acc.add(json, key.first, key.second, null)
        }
    }

    // ---------------------------------------------------------------- reports

    private fun buildTypeReport(spec: SamsungTypeSpec, acc: TypeAccumulator, note: String?): TypeReport {
        val sample = acc.sampleRaw?.let { raw ->
            SampleRecord(
                label = sampleLabel(spec, raw),
                json = Sanitizer.sanitize(raw)
            )
        }
        val highlights = if (spec.key == "exercise") exerciseHighlights(acc.latestSession) else emptyList()
        return TypeReport(
            key = spec.key,
            label = spec.label,
            permission = PermissionState.GRANTED,
            readSupported = true,
            recordCount = acc.count,
            firstStartMs = acc.firstStart,
            lastEndMs = acc.lastEnd,
            fields = acc.counter.usages(),
            devices = acc.devices.toList(),
            highlights = highlights,
            sample = sample,
            note = note
        )
    }

    private fun sampleLabel(spec: SamsungTypeSpec, raw: JsonObject): String {
        val start = raw.longValue("startTimeMs")
        return if (start != null) "${spec.label} - ${TimeFormat.dateTime(start)}" else spec.label
    }

    private fun exerciseHighlights(session: JsonObject?): List<Highlight> {
        if (session == null) return emptyList()
        val out = mutableListOf<Highlight>()
        val startMs = session.longValue("startTimeMs")
        out += Highlight("Latest session date", startMs?.let { TimeFormat.dateTime(it) } ?: "Not available")
        out += Highlight(
            "Latest session type",
            session.strValue("exerciseType")?.let { readableEnum(it) } ?: "Not available"
        )
        session.strValue("customTitle")?.let { out += Highlight("Latest session title", it) }
        val distance = session.floatValue("distanceM")
        out += Highlight(
            "Latest session distance",
            if (distance != null) "${TimeFormat.decimal(distance / 1000.0)} km (${TimeFormat.decimal(distance)} m)"
            else "Not available"
        )
        val duration = session.longValue("durationMs")
        out += Highlight(
            "Latest session active duration",
            duration?.let { TimeFormat.duration(it) } ?: "Not available"
        )
        val avgHr = session.floatValue("meanHeartRateBpm")
        out += Highlight(
            "Latest session average heart rate",
            avgHr?.let { "${TimeFormat.decimal(it)} bpm" } ?: "Not available"
        )
        val maxHr = session.floatValue("maxHeartRateBpm")
        out += Highlight(
            "Latest session max heart rate",
            maxHr?.let { "${TimeFormat.decimal(it)} bpm" } ?: "Not available"
        )
        val calories = session.floatValue("calories")
        if (calories != null) out += Highlight("Latest session calories", "${TimeFormat.decimal(calories)} kcal")

        val route = session["route"] as? JsonArray
        val routeCount = route?.size ?: 0
        out += Highlight(
            "Latest session has route points",
            if (routeCount > 0) "Yes ($routeCount points)" else "No (0 points)"
        )

        val log = session["log"] as? JsonArray
        val logCadence = log?.count { (it as? JsonObject)?.get("cadence") != null } ?: 0
        val meanCadence = session.floatValue("meanCadence")
        val maxCadence = session.floatValue("maxCadence")
        val hasCadence = meanCadence != null || maxCadence != null || logCadence > 0
        out += Highlight(
            "Latest session has cadence",
            if (!hasCadence) {
                "No (no cadence data)"
            } else {
                buildString {
                    append("Yes")
                    meanCadence?.let { append("; mean ${TimeFormat.decimal(it)}") }
                    maxCadence?.let { append("; max ${TimeFormat.decimal(it)}") }
                    if (logCadence > 0) append("; $logCadence log entries with cadence")
                }
            }
        )
        out += Highlight("Latest session log entries", (log?.size ?: 0).toString())
        return out
    }

    private fun permissionOnlyTypes(): List<TypeReport> = SamsungTypeCatalog.specs.map { spec ->
        val onlyPermission = spec.kind == SamsungReadKind.PERMISSION_ONLY
        TypeReport(
            key = spec.key,
            label = spec.label,
            permission = if (onlyPermission) PermissionState.NOT_REQUESTED else PermissionState.NOT_REQUESTED,
            readSupported = !onlyPermission,
            note = if (onlyPermission) "No read call exists for this type. Route points come inside Exercise sessions." else null
        )
    }

    private fun terminalFailure(t: Throwable): SourceReport? {
        val status: SourceStatus
        val title: String
        val detail: String
        var canResolve = false
        when {
            t is ResolvablePlatformException -> {
                when (t.errorCode) {
                    ErrorCode.ERR_PLATFORM_NOT_INSTALLED -> {
                        status = SourceStatus.MISSING
                        title = "Samsung Health is not installed"
                        detail = "Install Samsung Health from the Galaxy Store or Play Store, then reload."
                    }
                    ErrorCode.ERR_OLD_VERSION_PLATFORM -> {
                        status = SourceStatus.OUTDATED
                        title = "Samsung Health is out of date"
                        detail = "Update Samsung Health to version 6.30.2 or later, then reload."
                    }
                    ErrorCode.ERR_PLATFORM_DISABLED -> {
                        status = SourceStatus.DISABLED
                        title = "Samsung Health is disabled"
                        detail = "Enable Samsung Health in the phone settings, then reload."
                    }
                    ErrorCode.ERR_PLATFORM_NOT_INITIALIZED -> {
                        status = SourceStatus.NOT_INITIALIZED
                        title = "Samsung Health setup is not complete"
                        detail = "Open Samsung Health and finish its first-run setup (terms), then reload."
                    }
                    else -> return null
                }
                canResolve = t.hasResolution
                if (t.hasResolution) resolvable = t
            }
            t is AuthorizationException && t.errorCode == ErrorCode.ERR_ACCESS_CONTROL -> {
                status = SourceStatus.DEVELOPER_MODE_OFF
                title = "Developer mode is off"
                detail = "Samsung Health blocked this app because its signature is not registered " +
                    "(error 2003). In Samsung Health, open Settings > About Samsung Health, tap the " +
                    "version line 10 times, open Developer mode (Samsung Health Data SDK) and turn on " +
                    "Developer Mode for Data Read. Then reload."
            }
            else -> return null
        }
        return SourceReport(
            source = SourceId.SAMSUNG_HEALTH,
            status = status,
            statusTitle = title,
            statusDetail = detail,
            canResolve = canResolve,
            types = permissionOnlyTypes()
        )
    }

    private fun genericFailure(t: Throwable): SourceReport = SourceReport(
        source = SourceId.SAMSUNG_HEALTH,
        status = SourceStatus.ERROR,
        statusTitle = "Samsung Health returned an error",
        statusDetail = describe(t),
        types = permissionOnlyTypes()
    )

    private fun describe(t: Throwable): String = when (t) {
        is HealthDataException -> "${t.errorCode ?: "no code"}: ${t.errorMessage}"
        else -> t.message ?: t.javaClass.simpleName
    }

    // ---------------------------------------------------------------- helpers

    private class DeviceNameResolver(private val store: HealthDataStore) {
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

    private class TypeAccumulator {
        var count: Int = 0
        var firstStart: Long? = null
        var lastEnd: Long? = null
        val counter = FieldCounter()
        val devices = LinkedHashSet<String>()
        var sampleRaw: JsonObject? = null
        var latestSessionStart: Long? = null
        var latestSession: JsonObject? = null

        fun add(record: JsonObject, startMs: Long?, endMs: Long?, device: String?) {
            count++
            if (startMs != null) firstStart = minOf(firstStart ?: startMs, startMs)
            if (endMs != null) lastEnd = maxOf(lastEnd ?: endMs, endMs)
            counter.addRecord(record)
            if (device != null) devices += device
            if (sampleRaw == null) sampleRaw = record
            val sessions = record["sessions"] as? JsonArray ?: return
            for (element in sessions) {
                val session = element as? JsonObject ?: continue
                val sessionStart = session.longValue("startTimeMs") ?: continue
                if (latestSessionStart == null || sessionStart > latestSessionStart!!) {
                    latestSessionStart = sessionStart
                    latestSession = session
                }
            }
        }
    }

    private companion object {
        const val MAX_PAGES = 2000

        fun JsonObject.longValue(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

        fun JsonObject.floatValue(key: String): Float? = (this[key] as? JsonPrimitive)?.floatOrNull

        fun JsonObject.strValue(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

        fun readableEnum(name: String): String = when (name) {
            "RUNNING" -> "Running"
            "WALKING" -> "Walking"
            "TRACK_RUNNING" -> "Track running"
            else -> name.replace('_', ' ').lowercase().replaceFirstChar { it.titlecase() }
        }
    }
}
