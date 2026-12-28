package com.personal.fitcoach.data.source.healthconnect

import android.app.Activity
import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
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
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.reflect.KClass

/**
 * Fallback source: Health Connect, used only for data that Samsung Health does not return.
 *
 * Stage 1 reads the same 30-day window from Health Connect to compare the two sources.
 * Every class, permission and method here was checked against connect-client 1.1.0 and the
 * official Health Connect reference.
 */
@Singleton
class HealthConnectDataSource @Inject constructor(
    @ApplicationContext private val context: Context
) : FitnessDataSource {

    override val id: SourceId = SourceId.HEALTH_CONNECT

    /** Health Connect permissions are requested with an ActivityResultContract, not here. */
    override fun resolve(activity: Activity): Boolean = false

    override suspend fun probe(activity: Activity?, days: Int): SourceReport {
        val sdkStatus = HealthConnectClient.getSdkStatus(context)
        if (sdkStatus == HealthConnectClient.SDK_UNAVAILABLE) {
            return SourceReport(
                source = SourceId.HEALTH_CONNECT,
                status = SourceStatus.MISSING,
                statusTitle = "Health Connect is not available on this phone",
                statusDetail = "Health Connect is built into Android 14 and later. On Android 10 to 13, " +
                    "install the Health Connect app from the Play Store, then reload.",
                types = placeholderTypes()
            )
        }
        if (sdkStatus != HealthConnectClient.SDK_AVAILABLE) {
            return SourceReport(
                source = SourceId.HEALTH_CONNECT,
                status = SourceStatus.UPDATE_REQUIRED,
                statusTitle = "Health Connect needs an update",
                statusDetail = "Update the Health Connect app from the Play Store, then reload.",
                types = placeholderTypes()
            )
        }

        val client = try {
            HealthConnectClient.getOrCreate(context)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return errorReport("Health Connect could not be opened", t)
        }

        val granted: Set<String> = try {
            client.permissionController.getGrantedPermissions()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return errorReport("Health Connect could not list its permissions", t)
        }

        val missing = HealthConnectCatalog.allPermissions - granted
        val zone = ZoneId.systemDefault()
        val end = Instant.now()
        val start = end.minus(days.toLong(), ChronoUnit.DAYS)

        // Read everything that is granted, so a partly granted result still shows data.
        val types = HealthConnectCatalog.specs.map { spec ->
            if (spec.permission !in granted) {
                TypeReport(
                    key = spec.key,
                    label = spec.label,
                    permission = PermissionState.NOT_REQUESTED,
                    readSupported = spec.recordClass != null,
                    note = spec.note
                )
            } else {
                readType(client, spec, start, end)
            }
        }

        if (missing.isNotEmpty()) {
            return SourceReport(
                source = SourceId.HEALTH_CONNECT,
                status = SourceStatus.NEEDS_PERMISSION,
                statusTitle = "Health Connect permissions needed",
                statusDetail = "Grant read access on the Health Connect screen.",
                missingPermissions = missing,
                types = types
            )
        }

        return SourceReport(
            source = SourceId.HEALTH_CONNECT,
            status = SourceStatus.READY,
            statusTitle = "Permissions granted",
            statusDetail = "${types.size} of ${HealthConnectCatalog.specs.size} data types allowed.",
            types = types
        )
    }

    // ---------------------------------------------------------------- reading

    private suspend fun readType(
        client: HealthConnectClient,
        spec: HealthConnectTypeSpec,
        start: Instant,
        end: Instant
    ): TypeReport {
        val recordClass = spec.recordClass
        if (recordClass == null) {
            return TypeReport(
                key = spec.key,
                label = spec.label,
                permission = PermissionState.GRANTED,
                readSupported = false,
                note = spec.note
            )
        }
        return try {
            val acc = TypeAccumulator(trackLatest = spec.key == "exercise")
            val filter = TimeRangeFilter.between(start, end)
            var token: String? = null
            var previousToken: String? = null
            var pages = 0
            do {
                val response = readPage(client, recordClass, filter, token)
                for (record in response.records) {
                    val raw = HealthConnectJson.recordToJson(record)
                    val device = deviceLabel(raw)
                    val startMs = raw.longValue("startTimeMs") ?: singleTime(raw)
                    val endMs = raw.longValue("endTimeMs") ?: singleTime(raw)
                    acc.add(raw, startMs, endMs, device)
                }
                previousToken = token
                token = response.pageToken
                pages++
            } while (!token.isNullOrEmpty() && token != previousToken && pages < MAX_PAGES)

            buildTypeReport(spec, acc, noteFor(spec))
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            TypeReport(
                key = spec.key,
                label = spec.label,
                permission = PermissionState.REFUSED,
                readSupported = true,
                error = "Permission not granted"
            )
        } catch (t: Throwable) {
            TypeReport(
                key = spec.key,
                label = spec.label,
                permission = PermissionState.GRANTED,
                readSupported = true,
                error = t.message ?: t.javaClass.simpleName
            )
        }
    }

    private suspend fun readPage(
        client: HealthConnectClient,
        recordClass: KClass<out androidx.health.connect.client.records.Record>,
        filter: TimeRangeFilter,
        token: String?
    ) = client.readRecords(
        ReadRecordsRequest(
            recordType = recordClass,
            timeRangeFilter = filter,
            pageToken = token
        )
    )

    private fun buildTypeReport(spec: HealthConnectTypeSpec, acc: TypeAccumulator, note: String?): TypeReport {
        val sample = acc.sampleRaw?.let { raw ->
            val start = raw.longValue("startTimeMs") ?: singleTime(raw) ?: raw.longValue("timeMs")
            SampleRecord(
                label = if (start != null) "${spec.label} - ${TimeFormat.dateTime(start)}" else spec.label,
                json = Sanitizer.sanitize(raw)
            )
        }
        val highlights = if (spec.key == "exercise") exerciseHighlights(acc.latest) else emptyList()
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

    private fun noteFor(spec: HealthConnectTypeSpec): String? = when (spec.key) {
        "exercise" ->
            "Route points are inside exerciseRouteResult.exerciseRoute.route when the exercise route " +
                "permission is granted. exerciseType is the Health Connect type code."
        else -> null
    }

    private fun exerciseHighlights(record: JsonObject?): List<Highlight> {
        if (record == null) return emptyList()
        val out = mutableListOf<Highlight>()
        val startMs = record.longValue("startTimeMs")
        out += Highlight("Latest session date", startMs?.let { TimeFormat.dateTime(it) } ?: "Not available")
        val typeCode = (record["exerciseType"] as? JsonPrimitive)?.intOrNull
        out += Highlight(
            "Latest session exercise type code",
            typeCode?.toString() ?: "Not available"
        )
        record.strValue("title")?.let { out += Highlight("Latest session title", it) }
        val route = ((record["exerciseRouteResult"] as? JsonObject)
            ?.get("exerciseRoute") as? JsonObject)
            ?.get("route") as? JsonArray
        val routeCount = route?.size ?: 0
        out += Highlight(
            "Latest session has route points",
            if (routeCount > 0) "Yes ($routeCount points)" else "No (no route points returned)"
        )
        return out
    }

    // ---------------------------------------------------------------- helpers

    private fun placeholderTypes(): List<TypeReport> = HealthConnectCatalog.specs.map { spec ->
        TypeReport(
            key = spec.key,
            label = spec.label,
            permission = PermissionState.NOT_REQUESTED,
            readSupported = spec.recordClass != null,
            note = spec.note
        )
    }

    private fun errorReport(title: String, t: Throwable): SourceReport = SourceReport(
        source = SourceId.HEALTH_CONNECT,
        status = SourceStatus.ERROR,
        statusTitle = title,
        statusDetail = t.message ?: t.javaClass.simpleName,
        types = placeholderTypes()
    )

    private class TypeAccumulator(private val trackLatest: Boolean) {
        var count: Int = 0
        var firstStart: Long? = null
        var lastEnd: Long? = null
        val counter = FieldCounter()
        val devices = LinkedHashSet<String>()
        var sampleRaw: JsonObject? = null
        private var latestStart: Long? = null
        var latest: JsonObject? = null

        fun add(record: JsonObject, startMs: Long?, endMs: Long?, device: String?) {
            count++
            if (startMs != null) firstStart = minOf(firstStart ?: startMs, startMs)
            if (endMs != null) lastEnd = maxOf(lastEnd ?: endMs, endMs)
            counter.addRecord(record)
            if (device != null) devices += device
            if (sampleRaw == null) sampleRaw = record
            if (trackLatest && startMs != null) {
                if (latestStart == null || startMs > latestStart!!) {
                    latestStart = startMs
                    latest = record
                }
            }
        }
    }

    private companion object {
        const val MAX_PAGES = 500

        fun JsonObject.longValue(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

        fun JsonObject.strValue(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

        /** Instantaneous records carry `timeMs` instead of start and end times. */
        fun singleTime(raw: JsonObject): Long? = raw.longValue("timeMs")

        fun deviceLabel(raw: JsonObject): String? {
            val metadata = raw["metadata"] as? JsonObject ?: return null
            val device = metadata["device"] as? JsonObject
            val origin = (metadata["dataOrigin"] as? JsonObject)?.strValue("packageName")
            val parts = mutableListOf<String>()
            if (device != null) {
                val makerModel = listOfNotNull(device.strValue("manufacturer"), device.strValue("model"))
                    .joinToString(" ").trim()
                if (makerModel.isNotEmpty()) parts += makerModel
            }
            if (origin != null) parts += "source $origin"
            return parts.joinToString(" · ").ifEmpty { null }
        }
    }
}
