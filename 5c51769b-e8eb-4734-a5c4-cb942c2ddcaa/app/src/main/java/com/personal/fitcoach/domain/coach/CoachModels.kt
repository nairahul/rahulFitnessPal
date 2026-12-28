package com.personal.fitcoach.domain.coach

import com.personal.fitcoach.domain.track.TrackPoint
import com.personal.fitcoach.domain.track.TrackSample
import java.time.LocalDate

/** One activity as the coach tools see it. It holds no coordinates. */
data class CoachActivity(
    val id: Long,
    val type: String,
    val startMs: Long,
    val endMs: Long,
    val activeDurationMs: Long?,
    val distanceM: Double?,
    val calories: Double?,
    val avgHr: Double?,
    val maxHr: Double?,
    val avgCadence: Double?,
    val elevationGainM: Double?,
    val hasRoute: Boolean,
    val customTitle: String?,
    val deviceName: String?
) {
    val durationMs: Long
        get() = activeDurationMs?.takeIf { it > 0L } ?: (endMs - startMs).coerceAtLeast(0L)
}

/** The user's notes for one activity. */
data class CoachNote(
    val activityId: Long,
    val title: String? = null,
    val notes: String? = null,
    val effort1to10: Int? = null,
    val feeling: String? = null,
    val shoes: String? = null
)

data class CoachDailyRow(val date: LocalDate, val restingHr: Double?)

/** One night of sleep. [date] is the local wake-up date. */
data class CoachSleepNight(val date: LocalDate, val durationMs: Long, val sleepScore: Int?)

data class CoachSpo2Reading(val date: LocalDate, val timeMs: Long, val avgPercent: Double?, val minPercent: Double?)

/** Read access of the coach tools to the local database. */
interface CoachStore {
    suspend fun activities(): List<CoachActivity>

    /** Raw GPS points. Used for splits and weather only; never sent to the model. */
    suspend fun routePoints(activityId: Long): List<TrackPoint>

    suspend fun samples(activityId: Long): List<TrackSample>

    suspend fun dailySummaries(): List<CoachDailyRow>

    suspend fun sleepNights(): List<CoachSleepNight>

    suspend fun spo2Readings(): List<CoachSpo2Reading>

    suspend fun notes(): List<CoachNote>
}

/** Weather at one hour of one day. */
data class WeatherHour(
    val temperatureC: Double,
    val feelsLikeC: Double? = null,
    val humidityPct: Double? = null,
    val precipitationMm: Double? = null,
    val windKmh: Double? = null,
    val weatherCode: Int? = null
)

/** Weather service. The coordinates are already rounded to 2 decimals. */
interface WeatherFetcher {
    suspend fun fetch(latRounded: Double, lonRounded: Double, date: LocalDate, hour: Int): WeatherHour?
}
