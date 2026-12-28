package com.personal.fitcoach.domain.coach

import com.personal.fitcoach.domain.progress.ProgressActivity
import com.personal.fitcoach.domain.progress.ProgressMath
import com.personal.fitcoach.domain.progress.RunningRecord
import com.personal.fitcoach.domain.track.ActivityLabels
import com.personal.fitcoach.domain.track.TrackAnalysis
import com.personal.fitcoach.domain.track.TrackPoint
import com.personal.fitcoach.util.TimeFormat
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** Runs one coach tool call and returns a compact JSON object. */
interface CoachToolRunner {
    suspend fun execute(name: String, args: JsonObject): JsonObject
}

/**
 * The seven coach tools. Every tool reads the local database through [CoachStore] and returns
 * compact JSON with units in the field names (`distanceKm`, `durationMin`, `avgHrBpm`, ...).
 *
 * No tool puts route points or coordinates into its result. Route points are used only to
 * compute splits, zones and the rounded location of the weather request.
 */
class CoachToolExecutor(
    private val store: CoachStore,
    private val weather: WeatherFetcher,
    /** Current max heart rate (Settings) for the zone calculation. */
    private val maxHr: () -> Int,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val today: () -> LocalDate = { LocalDate.now(zone) }
) : CoachToolRunner {

    private val startFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mmXXX", Locale.UK)

    override suspend fun execute(name: String, args: JsonObject): JsonObject = try {
        when (name) {
            CoachToolDefinitions.FIND_ACTIVITIES -> findActivities(args)
            CoachToolDefinitions.GET_ACTIVITY -> getActivity(args)
            CoachToolDefinitions.GET_RECORDS -> getRecords(args)
            CoachToolDefinitions.GET_PERIOD_SUMMARY -> getPeriodSummary(args)
            CoachToolDefinitions.GET_RECOVERY -> getRecovery(args)
            CoachToolDefinitions.FIND_SIMILAR_RUNS -> findSimilarRuns(args)
            CoachToolDefinitions.GET_WEATHER -> getWeather(args)
            else -> errorJson("Unknown tool: $name")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        errorJson("Tool $name failed: ${t.message ?: t.javaClass.simpleName}")
    }

    // ------------------------------------------------------------ find_activities

    private suspend fun findActivities(args: JsonObject): JsonObject {
        val typeArg = argString(args, "type")
        val fromStr = argString(args, "from")
        val toStr = argString(args, "to")
        val from = if (fromStr == null) null else parseDate(fromStr)
            ?: return errorJson("Invalid 'from' date '$fromStr'. Use yyyy-MM-dd.")
        val to = if (toStr == null) null else parseDate(toStr)
            ?: return errorJson("Invalid 'to' date '$toStr'. Use yyyy-MM-dd.")
        if (from != null && to != null && from.isAfter(to)) return errorJson("'from' is after 'to'.")
        val sortBy = (argString(args, "sortBy") ?: "date").lowercase(Locale.UK)
        if (sortBy !in setOf("date", "distance", "duration")) {
            return errorJson("Invalid sortBy '$sortBy'. Use date, distance or duration.")
        }
        val order = (argString(args, "order") ?: "desc").lowercase(Locale.UK)
        if (order !in setOf("asc", "desc")) return errorJson("Invalid order '$order'. Use asc or desc.")
        val limit = (argInt(args, "limit") ?: 10).coerceIn(1, CoachToolDefinitions.MAX_LIMIT)
        val filter = normalizeTypeFilter(typeArg)

        val activities = store.activities()
        val notesById = store.notes().associateBy { it.activityId }
        val filtered = activities.filter { activity ->
            matchesType(activity.type, filter) && inDateRange(activity.startMs, from, to)
        }
        val comparator: Comparator<CoachActivity> = when (sortBy) {
            "distance" -> compareBy { it.distanceM ?: -1.0 }
            "duration" -> compareBy { it.durationMs }
            else -> compareBy { it.startMs }
        }
        val sorted = filtered.sortedWith(if (order == "desc") comparator.reversed() else comparator)
        val rows = sorted.take(limit).map { activityJson(it, notesById[it.id]?.title) }

        return buildJsonObject {
            put("count", rows.size)
            put("matched", filtered.size)
            put("type", filter ?: "ALL")
            from?.let { put("from", it.toString()) }
            to?.let { put("to", it.toString()) }
            put("sortBy", sortBy)
            put("order", order)
            putJsonArray("activities") { rows.forEach { add(it) } }
        }
    }

    // ------------------------------------------------------------ get_activity

    private suspend fun getActivity(args: JsonObject): JsonObject {
        val id = argLong(args, "id") ?: return errorJson("'id' is required and must be a number.")
        val activity = store.activities().firstOrNull { it.id == id }
            ?: return errorJson("Activity $id was not found.")
        val note = store.notes().firstOrNull { it.activityId == id }
        val samples = store.samples(id)
        val route = if (activity.hasRoute) store.routePoints(id) else emptyList()
        // A partial split under 5 m is rounding noise at a kilometre boundary, not a real split.
        val splits = TrackAnalysis.splits(route, activity.type, samples)
            .filter { !it.isPartial || it.distanceM >= MIN_PARTIAL_SPLIT_M }
        val maxHrValue = maxHr().coerceAtLeast(1)
        val zones = if (samples.isNotEmpty()) TrackAnalysis.zones(samples, maxHrValue) else null
        val durationMs = activity.durationMs

        return buildJsonObject {
            put("id", activity.id)
            put("type", activity.type)
            put(
                "title",
                ActivityLabels.title(note?.title, activity.customTitle, activity.type, activity.startMs, zone)
            )
            put("date", ProgressMath.localDate(activity.startMs, zone).toString())
            put("start", startText(activity.startMs))

            putJsonObject("summary") {
                activity.distanceM?.takeIf { it > 0.0 }?.let { put("distanceKm", round(it / 1000.0, 2)) }
                if (durationMs > 0L) {
                    put("duration", TimeFormat.durationShort(durationMs))
                    put("durationMin", round(durationMs / 60000.0, 1))
                }
                val pace = ActivityLabels.paceSecPerKm(durationMs, activity.distanceM)
                if (ActivityLabels.isCycling(activity.type)) {
                    ActivityLabels.speedKmh(durationMs, activity.distanceM)?.let { put("speedKmh", round(it, 1)) }
                } else {
                    pace?.let { put("pace", ActivityLabels.formatPace(it)) }
                    pace?.let { put("paceSecPerKm", round(it, 1)) }
                }
                activity.avgHr?.let { put("avgHrBpm", Math.round(it)) }
                activity.maxHr?.let { put("maxHrBpm", Math.round(it)) }
                activity.calories?.let { put("caloriesKcal", round(it, 1)) }
                activity.elevationGainM?.takeIf { it > 0.0 }?.let { put("elevationGainM", round(it, 1)) }
                activity.avgCadence?.takeIf { it > 0.0 }?.let { put("avgCadence", round(it, 1)) }
                activity.deviceName?.takeIf { it.isNotBlank() }?.let { put("device", it) }
                put("hasRoute", activity.hasRoute)
            }

            putJsonArray("splits") {
                splits.forEach { split ->
                    add(
                        buildJsonObject {
                            put("km", split.index)
                            put("distanceKm", round(split.distanceM / 1000.0, 2))
                            put("pace", ActivityLabels.formatPace(split.paceSecPerKm))
                            put("paceSecPerKm", round(split.paceSecPerKm, 1))
                            split.avgHr?.let { put("avgHrBpm", Math.round(it)) }
                            split.elevationChangeM?.let { put("elevationChangeM", round(it, 1)) }
                            put("partial", split.isPartial)
                        }
                    )
                }
            }

            if (zones != null && zones.totalMs > 0L) {
                put("maxHrUsedBpm", maxHrValue)
                putJsonArray("zones") {
                    zones.zones.forEachIndexed { index, hrZone ->
                        add(
                            buildJsonObject {
                                put("zone", hrZone.zone)
                                put("rangePct", "${hrZone.lowerPct}-${hrZone.upperPct}")
                                put("minutes", round(hrZone.durationMs / 60000.0, 1))
                                put("percentOfZoneTime", round(zones.percent(index), 0))
                            }
                        )
                    }
                }
            }

            if (note == null) {
                put("notes", JsonNull)
            } else {
                putJsonObject("notes") {
                    note.title?.let { put("title", it) }
                    note.notes?.let { put("text", it) }
                    note.effort1to10?.let { put("effort1to10", it) }
                    note.feeling?.let { put("feeling", it) }
                    note.shoes?.let { put("shoes", it) }
                }
            }
        }
    }

    // ------------------------------------------------------------ get_records

    private suspend fun getRecords(args: JsonObject): JsonObject {
        val filter = normalizeTypeFilter(argString(args, "type"))
        val activities = store.activities()
        val wantsRuns = filter == null || filter == "RUN" || filter == "RUNNING"
        if (wantsRuns) {
            val runs = activities.filter { ProgressMath.isRunType(it.type) }
            val routes = HashMap<Long, List<TrackPoint>>()
            for (run in runs) {
                if (!run.hasRoute) continue
                val points = store.routePoints(run.id)
                if (points.size >= 2) routes[run.id] = points
            }
            val records = ProgressMath.runningRecords(runs.map { it.toProgressActivity() }, routes)
            return buildJsonObject {
                put("type", "RUNNING")
                putJsonObject("records") {
                    put("longestDistance", recordJson(records.longestDistance))
                    put("longestDuration", recordJson(records.longestDuration))
                    put("fastest1Km", recordJson(records.fastest1k))
                    put("fastest5Km", recordJson(records.fastest5k))
                    put("fastest10Km", recordJson(records.fastest10k))
                }
            }
        }
        val typed = activities.filter { matchesType(it.type, filter) }
        val longestDistance = typed.filter { (it.distanceM ?: 0.0) > 0.0 }.maxByOrNull { it.distanceM!! }
        val longestDuration = typed.filter { it.durationMs > 0L }.maxByOrNull { it.durationMs }
        return buildJsonObject {
            put("type", filter ?: "ALL")
            putJsonObject("records") {
                put(
                    "longestDistance",
                    longestDistance?.let {
                        buildJsonObject {
                            put("activityId", it.id)
                            put("date", ProgressMath.localDate(it.startMs, zone).toString())
                            put("distanceKm", round(it.distanceM!! / 1000.0, 2))
                        }
                    } ?: JsonNull
                )
                put(
                    "longestDuration",
                    longestDuration?.let {
                        buildJsonObject {
                            put("activityId", it.id)
                            put("date", ProgressMath.localDate(it.startMs, zone).toString())
                            put("duration", TimeFormat.durationShort(it.durationMs))
                            put("durationMin", round(it.durationMs / 60000.0, 1))
                        }
                    } ?: JsonNull
                )
            }
            put("note", "Fastest 1 km, 5 km and 10 km records are kept for running only.")
        }
    }

    private fun recordJson(record: RunningRecord?): JsonElement {
        if (record == null) return JsonNull
        return buildJsonObject {
            put("activityId", record.activityId)
            put("date", ProgressMath.localDate(record.activityStartMs, zone).toString())
            record.meters?.let { put("distanceKm", round(it / 1000.0, 2)) }
            record.durationMs?.let {
                put("duration", TimeFormat.durationShort(it))
                put("durationSec", round(it / 1000.0, 0))
            }
            record.paceSecPerKm?.let {
                put("pace", ActivityLabels.formatPace(it))
                put("paceSecPerKm", round(it, 1))
            }
        }
    }

    // ------------------------------------------------------------ get_period_summary

    private suspend fun getPeriodSummary(args: JsonObject): JsonObject {
        val toStr = argString(args, "to")
        val fromStr = argString(args, "from")
        val to = if (toStr == null) today() else parseDate(toStr)
            ?: return errorJson("Invalid 'to' date '$toStr'. Use yyyy-MM-dd.")
        val from = if (fromStr == null) to.minusDays(27) else parseDate(fromStr)
            ?: return errorJson("Invalid 'from' date '$fromStr'. Use yyyy-MM-dd.")
        if (from.isAfter(to)) return errorJson("'from' is after 'to'.")
        val groupBy = (argString(args, "groupBy") ?: "week").lowercase(Locale.UK)
        if (groupBy !in setOf("week", "month", "day", "type")) {
            return errorJson("Invalid groupBy '$groupBy'. Use week, month, day or type.")
        }

        val activities = store.activities().filter { inDateRange(it.startMs, from, to) }

        val groups: List<Pair<String, List<CoachActivity>>> = if (groupBy == "type") {
            activities.groupBy { it.type }.toSortedMap().map { it.key to it.value }
        } else {
            val buckets = LinkedHashMap<LocalDate, MutableList<CoachActivity>>()
            var cursor = bucketStart(from, groupBy)
            val last = bucketStart(to, groupBy)
            while (!cursor.isAfter(last)) {
                buckets[cursor] = mutableListOf()
                if (buckets.size > MAX_GROUPS) {
                    return errorJson("The date range has more than $MAX_GROUPS $groupBy groups. Use a shorter range or groupBy month.")
                }
                cursor = nextBucket(cursor, groupBy)
            }
            for (activity in activities) {
                val key = bucketStart(ProgressMath.localDate(activity.startMs, zone), groupBy)
                buckets[key]?.add(activity)
            }
            buckets.map { it.key.toString() to it.value.toList() }
        }

        return buildJsonObject {
            put("from", from.toString())
            put("to", to.toString())
            put("groupBy", groupBy)
            putJsonObject("totals") {
                put("distanceKm", round(activities.sumOf { it.distanceM?.takeIf { d -> d > 0.0 } ?: 0.0 } / 1000.0, 1))
                put("activeMin", round(activities.sumOf { it.durationMs } / 60000.0, 1))
                put("count", activities.size)
                putJsonObject("byType") {
                    activities.groupBy { it.type }.toSortedMap().forEach { (type, list) ->
                        putJsonObject(type) {
                            put("distanceKm", round(list.sumOf { it.distanceM?.takeIf { d -> d > 0.0 } ?: 0.0 } / 1000.0, 1))
                            put("activeMin", round(list.sumOf { it.durationMs } / 60000.0, 1))
                            put("count", list.size)
                        }
                    }
                }
            }
            putJsonArray("groups") {
                groups.forEach { (name, list) ->
                    add(
                        buildJsonObject {
                            put("period", name)
                            put("distanceKm", round(list.sumOf { it.distanceM?.takeIf { d -> d > 0.0 } ?: 0.0 } / 1000.0, 1))
                            put("activeMin", round(list.sumOf { it.durationMs } / 60000.0, 1))
                            put("count", list.size)
                        }
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------ get_recovery

    private suspend fun getRecovery(args: JsonObject): JsonObject {
        val toStr = argString(args, "to")
        val fromStr = argString(args, "from")
        val to = if (toStr == null) today() else parseDate(toStr)
            ?: return errorJson("Invalid 'to' date '$toStr'. Use yyyy-MM-dd.")
        val from = if (fromStr == null) to.minusDays(13) else parseDate(fromStr)
            ?: return errorJson("Invalid 'from' date '$fromStr'. Use yyyy-MM-dd.")
        if (from.isAfter(to)) return errorJson("'from' is after 'to'.")

        fun inRange(date: LocalDate): Boolean = !date.isBefore(from) && !date.isAfter(to)

        val hrDays = store.dailySummaries()
            .filter { inRange(it.date) && (it.restingHr ?: 0.0) > 0.0 }
            .sortedBy { it.date }
        val sleepNights = store.sleepNights()
            .filter { inRange(it.date) && it.durationMs > 0L }
            .sortedBy { it.date }
        val spo2ByDay = store.spo2Readings()
            .filter { inRange(it.date) }
            .groupBy { it.date }
            .toSortedMap()

        return buildJsonObject {
            put("from", from.toString())
            put("to", to.toString())
            put("listNote", "Lists show at most the $MAX_RECOVERY_ITEMS newest days; averages use the whole range.")

            putJsonObject("sleep") {
                put("nights", sleepNights.size)
                if (sleepNights.isNotEmpty()) {
                    put("avgHours", round(sleepNights.sumOf { it.durationMs } / 3_600_000.0 / sleepNights.size, 1))
                }
                putJsonArray("byNight") {
                    sleepNights.takeLast(MAX_RECOVERY_ITEMS).forEach { night ->
                        add(
                            buildJsonObject {
                                put("date", night.date.toString())
                                put("hours", round(night.durationMs / 3_600_000.0, 1))
                                night.sleepScore?.let { put("score", it) }
                            }
                        )
                    }
                }
            }

            putJsonObject("restingHr") {
                put("days", hrDays.size)
                if (hrDays.isNotEmpty()) {
                    put("avgBpm", round(hrDays.sumOf { it.restingHr!! } / hrDays.size, 0))
                }
                putJsonArray("byDay") {
                    hrDays.takeLast(MAX_RECOVERY_ITEMS).forEach { day ->
                        add(
                            buildJsonObject {
                                put("date", day.date.toString())
                                put("bpm", round(day.restingHr!!, 0))
                            }
                        )
                    }
                }
            }

            putJsonObject("spo2") {
                put("days", spo2ByDay.size)
                val dayAverages = spo2ByDay.values.mapNotNull { readings ->
                    val values = readings.mapNotNull { it.avgPercent?.takeIf { v -> v > 0.0 } }
                    if (values.isEmpty()) null else values.average()
                }
                if (dayAverages.isNotEmpty()) {
                    put("avgPct", round(dayAverages.average(), 1))
                }
                putJsonArray("byDay") {
                    spo2ByDay.entries.toList().takeLast(MAX_RECOVERY_ITEMS).forEach { (date, readings) ->
                        val averages = readings.mapNotNull { it.avgPercent?.takeIf { v -> v > 0.0 } }
                        val minimums = readings.mapNotNull { it.minPercent?.takeIf { v -> v > 0.0 } }
                        if (averages.isEmpty() && minimums.isEmpty()) return@forEach
                        add(
                            buildJsonObject {
                                put("date", date.toString())
                                if (averages.isNotEmpty()) put("avgPct", round(averages.average(), 1))
                                if (minimums.isNotEmpty()) put("minPct", round(minimums.min(), 1))
                            }
                        )
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ find_similar_runs

    private suspend fun findSimilarRuns(args: JsonObject): JsonObject {
        val id = argLong(args, "id") ?: return errorJson("'id' is required and must be a number.")
        val activities = store.activities()
        val target = activities.firstOrNull { it.id == id } ?: return errorJson("Activity $id was not found.")
        val targetDistance = target.distanceM?.takeIf { it > 0.0 }
            ?: return errorJson("Activity $id has no distance, so similar runs cannot be found.")
        val low = targetDistance * 0.85
        val high = targetDistance * 1.15
        val similar = activities
            .filter { other ->
                other.id != target.id &&
                    other.type == target.type &&
                    other.distanceM != null &&
                    other.distanceM >= low && other.distanceM <= high
            }
            .sortedByDescending { it.startMs }
            .take(5)
        val notesById = store.notes().associateBy { it.activityId }

        return buildJsonObject {
            put("activityId", target.id)
            put("type", target.type)
            put("date", ProgressMath.localDate(target.startMs, zone).toString())
            put("distanceKm", round(targetDistance / 1000.0, 2))
            put("distanceWindowPct", 15)
            put("similarCount", similar.size)
            putJsonArray("similar") {
                similar.forEach { add(activityJson(it, notesById[it.id]?.title)) }
            }
        }
    }

    // ------------------------------------------------------------ get_weather

    private suspend fun getWeather(args: JsonObject): JsonObject {
        val id = argLong(args, "activityId") ?: argLong(args, "id")
            ?: return errorJson("'activityId' is required and must be a number.")
        val activity = store.activities().firstOrNull { it.id == id }
            ?: return errorJson("Activity $id was not found.")
        val points = if (activity.hasRoute) store.routePoints(id) else emptyList()
        val startPoint = points.firstOrNull {
            it.lat.isFinite() && it.lon.isFinite() && !(it.lat == 0.0 && it.lon == 0.0)
        } ?: return errorJson("Activity $id has no route, so there is no location for weather.")
        // Round to 2 decimals before the request; the coordinates never go to the model.
        val lat = roundCoordinate(startPoint.lat)
        val lon = roundCoordinate(startPoint.lon)
        val start = Instant.ofEpochMilli(activity.startMs).atZone(zone)
        val date = start.toLocalDate()
        val hour = start.hour
        val hourWeather = try {
            weather.fetch(lat, lon, date, hour)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } ?: return errorJson("No weather data is available for activity $id (Open-Meteo had no data or could not be reached).")

        return buildJsonObject {
            put("activityId", id)
            put("date", date.toString())
            put("time", String.format(Locale.UK, "%02d:00", hour))
            put("temperatureC", round(hourWeather.temperatureC, 1))
            hourWeather.feelsLikeC?.let { put("feelsLikeC", round(it, 1)) }
            hourWeather.humidityPct?.let { put("humidityPct", round(it, 0)) }
            hourWeather.precipitationMm?.let { put("precipitationMm", round(it, 1)) }
            hourWeather.windKmh?.let { put("windKmh", round(it, 1)) }
            hourWeather.weatherCode?.let { put("conditions", weatherConditions(it)) }
            put("source", "Open-Meteo")
        }
    }

    // ------------------------------------------------------------ helpers

    private fun activityJson(activity: CoachActivity, noteTitle: String?): JsonObject {
        val durationMs = activity.durationMs
        return buildJsonObject {
            put("id", activity.id)
            put("type", activity.type)
            put("title", ActivityLabels.title(noteTitle, activity.customTitle, activity.type, activity.startMs, zone))
            put("date", ProgressMath.localDate(activity.startMs, zone).toString())
            put("start", startText(activity.startMs))
            activity.distanceM?.takeIf { it > 0.0 }?.let { put("distanceKm", round(it / 1000.0, 2)) }
            if (durationMs > 0L) {
                put("duration", TimeFormat.durationShort(durationMs))
                put("durationMin", round(durationMs / 60000.0, 1))
            }
            val pace = ActivityLabels.paceSecPerKm(durationMs, activity.distanceM)
            if (ActivityLabels.isCycling(activity.type)) {
                ActivityLabels.speedKmh(durationMs, activity.distanceM)?.let { put("speedKmh", round(it, 1)) }
            } else {
                pace?.let { put("pace", ActivityLabels.formatPace(it)) }
                pace?.let { put("paceSecPerKm", round(it, 1)) }
            }
            activity.avgHr?.let { put("avgHrBpm", Math.round(it)) }
            put("hasRoute", activity.hasRoute)
        }
    }

    private fun startText(startMs: Long): String =
        startFormatter.format(Instant.ofEpochMilli(startMs).atZone(zone))

    private fun inDateRange(startMs: Long, from: LocalDate?, to: LocalDate?): Boolean {
        val date = ProgressMath.localDate(startMs, zone)
        if (from != null && date.isBefore(from)) return false
        if (to != null && date.isAfter(to)) return false
        return true
    }

    private fun normalizeTypeFilter(raw: String?): String? {
        val t = raw?.trim()?.uppercase(Locale.UK) ?: return null
        if (t.isEmpty() || t == "ALL" || t == "ANY" || t == "*") return null
        return t
    }

    private fun matchesType(type: String, filter: String?): Boolean {
        if (filter == null) return true
        val t = type.uppercase(Locale.UK)
        if (filter == "RUN" || filter == "RUNNING") return ProgressMath.isRunType(type)
        if (filter == "BIKE" || filter == "BIKING" || filter == "CYCLING") {
            return t.contains("BIK") || t.contains("CYCL")
        }
        return t == filter || t.contains(filter)
    }

    private fun bucketStart(date: LocalDate, groupBy: String): LocalDate = when (groupBy) {
        "month" -> ProgressMath.monthStart(date)
        "day" -> date
        else -> ProgressMath.weekStart(date)
    }

    private fun nextBucket(date: LocalDate, groupBy: String): LocalDate = when (groupBy) {
        "month" -> date.plusMonths(1)
        "day" -> date.plusDays(1)
        else -> date.plusWeeks(1)
    }

    private fun argString(args: JsonObject, key: String): String? {
        val primitive = args[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return primitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun argLong(args: JsonObject, key: String): Long? {
        val primitive = args[key] as? JsonPrimitive ?: return null
        return primitive.contentOrNull?.trim()?.toLongOrNull()
    }

    private fun argInt(args: JsonObject, key: String): Int? {
        val primitive = args[key] as? JsonPrimitive ?: return null
        return primitive.contentOrNull?.trim()?.toIntOrNull()
    }

    private fun parseDate(text: String): LocalDate? = try {
        LocalDate.parse(text.trim())
    } catch (_: DateTimeParseException) {
        null
    }

    private fun round(value: Double, decimals: Int): Double {
        var factor = 1.0
        repeat(decimals) { factor *= 10.0 }
        return Math.round(value * factor) / factor
    }

    private fun roundCoordinate(value: Double): Double = Math.round(value * 100.0) / 100.0

    private fun errorJson(message: String): JsonObject = buildJsonObject { put("error", message) }

    private fun CoachActivity.toProgressActivity(): ProgressActivity = ProgressActivity(
        id = id,
        type = type,
        startMs = startMs,
        endMs = endMs,
        activeDurationMs = activeDurationMs,
        distanceM = distanceM,
        avgHr = avgHr,
        hasRoute = hasRoute
    )

    private fun weatherConditions(code: Int): String = when (code) {
        0 -> "Clear sky"
        1 -> "Mainly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61, 63, 65 -> "Rain"
        66, 67 -> "Freezing rain"
        71, 73, 75, 77 -> "Snow"
        80, 81, 82 -> "Rain showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm with hail"
        else -> "Weather code $code"
    }

    companion object {
        const val MAX_GROUPS = 400
        const val MAX_RECOVERY_ITEMS = 31
        const val MIN_PARTIAL_SPLIT_M = 5.0
    }
}
