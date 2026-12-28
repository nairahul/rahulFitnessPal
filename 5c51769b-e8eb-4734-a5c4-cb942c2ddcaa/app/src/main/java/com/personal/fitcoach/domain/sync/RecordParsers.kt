package com.personal.fitcoach.domain.sync

import com.personal.fitcoach.domain.SourceId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.ZoneId

internal fun JsonObject.jsonLong(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

internal fun JsonObject.jsonDouble(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

internal fun JsonObject.jsonInt(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.jsonString(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.jsonBool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.jsonObj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.jsonArr(key: String): JsonArray? = this[key] as? JsonArray

private fun hcLength(raw: JsonObject, key: String): Double? {
    val element = raw[key] ?: return null
    return when (element) {
        is JsonPrimitive -> element.doubleOrNull
        is JsonObject -> element.jsonDouble("meters")
        else -> null
    }
}

private fun hcMetadataId(raw: JsonObject): String? = raw.jsonObj("metadata")?.jsonString("id")

private fun hcMetadataApp(raw: JsonObject): String? =
    raw.jsonObj("metadata")?.jsonObj("dataOrigin")?.jsonString("packageName")

private fun hcMetadataModified(raw: JsonObject): Long? =
    raw.jsonObj("metadata")?.jsonLong("lastModifiedTimeMs")

private fun hcMetadataDevice(raw: JsonObject): String? {
    val device = raw.jsonObj("metadata")?.jsonObj("device") ?: return null
    return listOfNotNull(device.jsonString("manufacturer"), device.jsonString("model"))
        .joinToString(" ").trim().ifEmpty { null }
}

/** Local calendar date (yyyy-MM-dd) of a UTC epoch time in the phone's time zone. */
internal fun localDateOf(epochMs: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate().toString()

/**
 * Parses raw source records (the same JSON that the Stage 1 report exports) into sync rows.
 * Only fields that really exist in the report are read. Missing fields stay null.
 */
object RecordParsers {

    // ------------------------------------------------------------ Samsung Health

    fun samsungActivity(raw: JsonObject): IncomingActivity? {
        val uid = raw.jsonString("uid")?.takeIf { it.isNotBlank() } ?: return null
        val dataSource = raw.jsonObj("dataSource")
        val sessions = raw.jsonArr("sessions")?.mapNotNull { it as? JsonObject }.orEmpty()
        val session = sessions.firstOrNull()

        val start = raw.jsonLong("startTimeMs") ?: session?.jsonLong("startTimeMs") ?: return null
        val end = raw.jsonLong("endTimeMs") ?: session?.jsonLong("endTimeMs") ?: return null

        val routePoints = mutableListOf<IncomingRoutePoint>()
        val samples = mutableListOf<IncomingSample>()
        for (s in sessions) {
            for (element in s.jsonArr("route").orEmpty()) {
                val point = element as? JsonObject ?: continue
                val time = point.jsonLong("timeMs") ?: continue
                val lat = point.jsonDouble("latitude") ?: continue
                val lon = point.jsonDouble("longitude") ?: continue
                routePoints += IncomingRoutePoint(
                    time = time,
                    lat = lat,
                    lon = lon,
                    altitudeM = point.jsonDouble("altitude"),
                    accuracyM = point.jsonDouble("accuracy")
                )
            }
            for (element in s.jsonArr("log").orEmpty()) {
                val entry = element as? JsonObject ?: continue
                val time = entry.jsonLong("timeMs") ?: continue
                val sample = IncomingSample(
                    time = time,
                    heartRate = entry.jsonDouble("heartRate"),
                    speed = entry.jsonDouble("speed"),
                    cadence = entry.jsonDouble("cadence"),
                    count = entry.jsonDouble("count"),
                    power = entry.jsonDouble("power")
                )
                if (sample.heartRate != null || sample.speed != null || sample.cadence != null ||
                    sample.count != null || sample.power != null
                ) {
                    samples += sample
                }
            }
        }

        val rawType = raw.jsonString("exerciseType") ?: session?.jsonString("exerciseType")
        val customTitle = session?.jsonString("customTitle") ?: raw.jsonString("customTitle")
        val type = when {
            !rawType.isNullOrBlank() -> rawType.uppercase()
            !customTitle.isNullOrBlank() -> "OTHER"
            else -> "UNKNOWN"
        }

        return IncomingActivity(
            source = SourceId.SAMSUNG_HEALTH.key,
            sourceId = uid,
            type = type,
            start = start,
            end = end,
            zoneOffset = raw.jsonInt("zoneOffsetMinutes"),
            activeDurationMs = session?.jsonLong("durationMs") ?: (end - start),
            distanceM = session?.jsonDouble("distanceM"),
            calories = session?.jsonDouble("calories"),
            avgHr = session?.jsonDouble("meanHeartRateBpm"),
            maxHr = session?.jsonDouble("maxHeartRateBpm"),
            avgSpeed = session?.jsonDouble("meanSpeedMps"),
            maxSpeed = session?.jsonDouble("maxSpeedMps"),
            avgCadence = session?.jsonDouble("meanCadence"),
            elevationGainM = session?.jsonDouble("altitudeGainM"),
            hasRoute = routePoints.isNotEmpty(),
            rawJson = raw.toString(),
            minHr = session?.jsonDouble("minHeartRateBpm"),
            customTitle = customTitle,
            countType = session?.jsonString("countType"),
            count = session?.jsonDouble("count"),
            autoDetected = session?.jsonBool("autoDetected"),
            elevationLossM = session?.jsonDouble("altitudeLossM"),
            maxAltitudeM = session?.jsonDouble("maxAltitudeM"),
            minAltitudeM = session?.jsonDouble("minAltitudeM"),
            inclineDistanceM = session?.jsonDouble("inclineDistanceM"),
            declineDistanceM = session?.jsonDouble("declineDistanceM"),
            maxPowerW = session?.jsonDouble("maxPowerW"),
            meanPowerW = session?.jsonDouble("meanPowerW"),
            maxRpm = session?.jsonDouble("maxRpm"),
            meanRpm = session?.jsonDouble("meanRpm"),
            maxCalorieBurnRate = session?.jsonDouble("maxCalorieBurnRate"),
            meanCalorieBurnRate = session?.jsonDouble("meanCalorieBurnRate"),
            vo2Max = session?.jsonDouble("vo2Max"),
            comment = session?.jsonString("comment"),
            appId = dataSource?.jsonString("appId"),
            deviceId = dataSource?.jsonString("deviceId"),
            deviceName = dataSource?.jsonString("deviceName"),
            updateTimeMs = raw.jsonLong("updateTimeMs"),
            routePoints = routePoints.sortedBy { it.time },
            samples = samples.sortedBy { it.time }
        )
    }

    fun samsungSleep(raw: JsonObject): IncomingSleep? {
        val uid = raw.jsonString("uid")?.takeIf { it.isNotBlank() } ?: return null
        val start = raw.jsonLong("startTimeMs") ?: return null
        val end = raw.jsonLong("endTimeMs") ?: return null
        val dataSource = raw.jsonObj("dataSource")
        val stages = raw.jsonArr("sessions")
            ?.flatMap { session -> (session as? JsonObject)?.jsonArr("stages").orEmpty() }
            .orEmpty()
        return IncomingSleep(
            source = SourceId.SAMSUNG_HEALTH.key,
            sourceId = uid,
            start = start,
            end = end,
            zoneOffset = raw.jsonInt("zoneOffsetMinutes"),
            durationMs = raw.jsonLong("durationMs") ?: (end - start),
            sleepScore = raw.jsonInt("sleepScore"),
            stagesJson = stages.takeIf { it.isNotEmpty() }?.toString(),
            rawJson = raw.toString(),
            updateTimeMs = raw.jsonLong("updateTimeMs"),
            appId = dataSource?.jsonString("appId"),
            deviceId = dataSource?.jsonString("deviceId"),
            deviceName = dataSource?.jsonString("deviceName")
        )
    }

    fun samsungSpo2(raw: JsonObject): IncomingSpo2? {
        val uid = raw.jsonString("uid")?.takeIf { it.isNotBlank() } ?: return null
        val start = raw.jsonLong("startTimeMs") ?: return null
        val end = raw.jsonLong("endTimeMs") ?: start
        val dataSource = raw.jsonObj("dataSource")
        val series = raw.jsonArr("seriesData")
        return IncomingSpo2(
            source = SourceId.SAMSUNG_HEALTH.key,
            sourceId = uid,
            start = start,
            end = end,
            zoneOffset = raw.jsonInt("zoneOffsetMinutes"),
            avgPercent = raw.jsonDouble("oxygenSaturation"),
            minPercent = raw.jsonDouble("minOxygenSaturation"),
            maxPercent = raw.jsonDouble("maxOxygenSaturation"),
            seriesCount = series?.size,
            rawJson = raw.toString(),
            updateTimeMs = raw.jsonLong("updateTimeMs"),
            appId = dataSource?.jsonString("appId"),
            deviceId = dataSource?.jsonString("deviceId"),
            deviceName = dataSource?.jsonString("deviceName")
        )
    }

    // ------------------------------------------------------------ Health Connect

    fun healthConnectActivity(raw: JsonObject): IncomingActivity? {
        val id = hcMetadataId(raw)?.takeIf { it.isNotBlank() } ?: return null
        val start = raw.jsonLong("startTimeMs") ?: return null
        val end = raw.jsonLong("endTimeMs") ?: return null

        val routePoints = mutableListOf<IncomingRoutePoint>()
        val route = raw.jsonObj("exerciseRouteResult")
            ?.jsonObj("exerciseRoute")
            ?.jsonArr("route")
        for (element in route.orEmpty()) {
            val point = element as? JsonObject ?: continue
            val time = point.jsonLong("timeMs") ?: continue
            val lat = point.jsonDouble("latitude") ?: continue
            val lon = point.jsonDouble("longitude") ?: continue
            routePoints += IncomingRoutePoint(
                time = time,
                lat = lat,
                lon = lon,
                altitudeM = hcLength(point, "altitude"),
                accuracyM = hcLength(point, "horizontalAccuracy")
            )
        }

        val title = raw.jsonString("title")?.takeIf { it.isNotBlank() }
        val type = hcExerciseTypeName(raw.jsonInt("exerciseType"), title)

        return IncomingActivity(
            source = SourceId.HEALTH_CONNECT.key,
            sourceId = id,
            type = type,
            start = start,
            end = end,
            zoneOffset = raw.jsonInt("startZoneOffsetMinutes"),
            activeDurationMs = end - start,
            distanceM = null,
            calories = null,
            avgHr = null,
            maxHr = null,
            avgSpeed = null,
            maxSpeed = null,
            avgCadence = null,
            elevationGainM = null,
            hasRoute = routePoints.isNotEmpty(),
            rawJson = raw.toString(),
            customTitle = title,
            appId = hcMetadataApp(raw),
            deviceName = hcMetadataDevice(raw),
            updateTimeMs = hcMetadataModified(raw),
            routePoints = routePoints.sortedBy { it.time }
        )
    }

    fun healthConnectSleep(raw: JsonObject): IncomingSleep? {
        val id = hcMetadataId(raw)?.takeIf { it.isNotBlank() } ?: return null
        val start = raw.jsonLong("startTimeMs") ?: return null
        val end = raw.jsonLong("endTimeMs") ?: return null
        val stages = raw.jsonArr("stages")?.takeIf { it.isNotEmpty() }
        return IncomingSleep(
            source = SourceId.HEALTH_CONNECT.key,
            sourceId = id,
            start = start,
            end = end,
            zoneOffset = raw.jsonInt("startZoneOffsetMinutes"),
            durationMs = end - start,
            sleepScore = null,
            stagesJson = stages?.toString(),
            rawJson = raw.toString(),
            title = raw.jsonString("title")?.takeIf { it.isNotBlank() },
            notes = raw.jsonString("notes")?.takeIf { it.isNotBlank() },
            updateTimeMs = hcMetadataModified(raw),
            appId = hcMetadataApp(raw),
            deviceName = hcMetadataDevice(raw)
        )
    }

    fun healthConnectSpo2(raw: JsonObject): IncomingSpo2? {
        val id = hcMetadataId(raw)?.takeIf { it.isNotBlank() } ?: return null
        val time = raw.jsonLong("timeMs") ?: return null
        val percent = raw.jsonObj("percentage")?.jsonDouble("value")
            ?: raw.jsonDouble("percentage")
        return IncomingSpo2(
            source = SourceId.HEALTH_CONNECT.key,
            sourceId = id,
            start = time,
            end = time,
            zoneOffset = raw.jsonInt("zoneOffsetMinutes"),
            avgPercent = percent,
            minPercent = null,
            maxPercent = null,
            seriesCount = null,
            rawJson = raw.toString(),
            updateTimeMs = hcMetadataModified(raw),
            appId = hcMetadataApp(raw),
            deviceName = hcMetadataDevice(raw)
        )
    }

    // ------------------------------------------------------------ daily summary

    fun samsungSteps(raws: List<JsonObject>, zone: ZoneId = ZoneId.systemDefault()): List<DailyPatchRow> =
        raws.mapNotNull { raw ->
            val end = raw.jsonLong("endTimeMs") ?: raw.jsonLong("startTimeMs") ?: return@mapNotNull null
            val steps = raw.jsonInt("steps") ?: return@mapNotNull null
            DailyPatchRow(date = localDateOf(end - 1, zone), steps = steps)
        }

    fun samsungActivitySummary(raws: List<JsonObject>, zone: ZoneId = ZoneId.systemDefault()): List<DailyPatchRow> =
        raws.mapNotNull { raw ->
            val end = raw.jsonLong("endTimeMs") ?: raw.jsonLong("startTimeMs") ?: return@mapNotNull null
            val patch = DailyPatchRow(
                date = localDateOf(end - 1, zone),
                activeCalories = raw.jsonDouble("totalActiveCaloriesBurned"),
                totalCalories = raw.jsonDouble("totalCaloriesBurned"),
                activeDurationMs = raw.jsonLong("totalActiveTimeMs"),
                distanceM = raw.jsonDouble("totalDistance")
            )
            if (patch.activeCalories == null && patch.totalCalories == null &&
                patch.activeDurationMs == null && patch.distanceM == null
            ) {
                null
            } else {
                patch
            }
        }

    fun samsungFloors(raws: List<JsonObject>, zone: ZoneId = ZoneId.systemDefault()): List<DailyPatchRow> {
        val sums = LinkedHashMap<String, Int>()
        for (raw in raws) {
            val start = raw.jsonLong("startTimeMs") ?: continue
            val floor = raw.jsonInt("floor") ?: continue
            val date = localDateOf(start, zone)
            sums[date] = (sums[date] ?: 0) + floor
        }
        return sums.map { (date, floors) -> DailyPatchRow(date = date, floors = floors) }
    }

    fun healthConnectRestingHr(raws: List<JsonObject>, zone: ZoneId = ZoneId.systemDefault()): List<DailyPatchRow> {
        val values = LinkedHashMap<String, MutableList<Double>>()
        for (raw in raws) {
            val time = raw.jsonLong("timeMs") ?: continue
            val bpm = raw.jsonDouble("beatsPerMinute") ?: continue
            values.getOrPut(localDateOf(time, zone)) { mutableListOf() } += bpm
        }
        return values.map { (date, list) ->
            DailyPatchRow(date = date, restingHr = list.average())
        }
    }

    // ------------------------------------------------------------ type names

    private val HC_EXERCISE_TYPES: Map<Int, String> = mapOf(
        0 to "OTHER",
        2 to "BADMINTON",
        4 to "BASEBALL",
        5 to "BASKETBALL",
        8 to "BIKING",
        9 to "STATIONARY_BIKING",
        10 to "CIRCUIT_TRAINING",
        11 to "BOXING",
        13 to "STRENGTH_TRAINING",
        14 to "CRICKET",
        16 to "DANCING",
        25 to "ELLIPTICAL",
        26 to "AEROBICS",
        27 to "FENCING",
        28 to "AMERICAN_FOOTBALL",
        29 to "AUSTRALIAN_FOOTBALL",
        31 to "FLYING_DISC",
        32 to "GOLF",
        33 to "GUIDED_BREATHING",
        34 to "GYMNASTICS",
        35 to "HANDBALL",
        36 to "CIRCUIT_TRAINING",
        37 to "HIKING",
        38 to "ICE_HOCKEY",
        39 to "ICE_SKATING",
        44 to "MARTIAL_ARTS",
        46 to "KAYAKING",
        47 to "PARAGLIDING",
        48 to "PILATES",
        50 to "RACQUETBALL",
        51 to "ROCK_CLIMBING",
        52 to "ROLLER_SKATING",
        53 to "ROWING",
        54 to "ROWING_MACHINE",
        55 to "RUGBY",
        56 to "RUNNING",
        57 to "TREADMILL",
        58 to "SAILING",
        59 to "SCUBA_DIVING",
        60 to "INLINE_SKATING",
        61 to "SKIING",
        62 to "SNOWBOARDING",
        63 to "SNOWSHOEING",
        64 to "SOCCER",
        65 to "SOFTBALL",
        66 to "SQUASH",
        68 to "STAIR_CLIMBING",
        69 to "STAIR_CLIMBING_MACHINE",
        70 to "WEIGHT_MACHINE",
        71 to "STRETCHING",
        72 to "SURFING",
        73 to "OPEN_WATER_SWIMMING",
        74 to "POOL_SWIMMING",
        75 to "TABLE_TENNIS",
        76 to "TENNIS",
        78 to "VOLLEYBALL",
        79 to "WALKING",
        80 to "WATER_POLO",
        81 to "WEIGHT_MACHINE",
        82 to "WHEELCHAIR",
        83 to "YOGA"
    )

    /** Maps a Health Connect exercise type code to the name Samsung Health uses for the same type. */
    fun hcExerciseTypeName(code: Int?, title: String? = null): String = when {
        code == null -> if (!title.isNullOrBlank()) "OTHER" else "UNKNOWN"
        else -> HC_EXERCISE_TYPES[code] ?: "HC_$code"
    }

    /** Turns a canonical type name into a short label for the screen. */
    fun prettyType(type: String): String =
        type.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
}
