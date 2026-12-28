package com.personal.fitcoach.data.coach

import com.personal.fitcoach.data.db.AppDatabase
import com.personal.fitcoach.domain.coach.CoachActivity
import com.personal.fitcoach.domain.coach.CoachDailyRow
import com.personal.fitcoach.domain.coach.CoachNote
import com.personal.fitcoach.domain.coach.CoachSleepNight
import com.personal.fitcoach.domain.coach.CoachSpo2Reading
import com.personal.fitcoach.domain.coach.CoachStore
import com.personal.fitcoach.domain.progress.ProgressMath
import com.personal.fitcoach.domain.track.TrackPoint
import com.personal.fitcoach.domain.track.TrackSample
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** Room implementation of the read access of the coach tools. */
@Singleton
class RoomCoachStore @Inject constructor(
    private val database: AppDatabase
) : CoachStore {

    private val zone: ZoneId get() = ZoneId.systemDefault()

    override suspend fun activities(): List<CoachActivity> =
        database.activityDao().all().map { row ->
            CoachActivity(
                id = row.id,
                type = row.type,
                startMs = row.start,
                endMs = row.end,
                activeDurationMs = row.activeDurationMs,
                distanceM = row.distanceM,
                calories = row.calories,
                avgHr = row.avgHr,
                maxHr = row.maxHr,
                avgCadence = row.avgCadence,
                elevationGainM = row.elevationGainM,
                hasRoute = row.hasRoute,
                customTitle = row.customTitle,
                deviceName = row.deviceName
            )
        }

    override suspend fun routePoints(activityId: Long): List<TrackPoint> =
        database.routePointDao().routePoints(activityId).map { row ->
            TrackPoint(time = row.time, lat = row.lat, lon = row.lon, altitudeM = row.altitudeM)
        }

    override suspend fun samples(activityId: Long): List<TrackSample> =
        database.sampleDao().samples(activityId).map { row ->
            TrackSample(
                time = row.time,
                heartRate = row.heartRate,
                speed = row.speed,
                cadence = row.cadence,
                power = row.power
            )
        }

    override suspend fun dailySummaries(): List<CoachDailyRow> =
        database.dailySummaryDao().all().mapNotNull { row ->
            val date = parseDate(row.date) ?: return@mapNotNull null
            CoachDailyRow(date = date, restingHr = row.restingHr)
        }

    override suspend fun sleepNights(): List<CoachSleepNight> =
        database.sleepDao().all().map { row ->
            // A night belongs to the local date of wake-up.
            CoachSleepNight(
                date = ProgressMath.localDate(row.end, zone),
                durationMs = row.durationMs ?: (row.end - row.start).coerceAtLeast(0L),
                sleepScore = row.sleepScore
            )
        }.filter { it.durationMs > 0L }

    override suspend fun spo2Readings(): List<CoachSpo2Reading> =
        database.spo2Dao().all().map { row ->
            CoachSpo2Reading(
                date = ProgressMath.localDate(row.start, zone),
                timeMs = row.start,
                avgPercent = row.avgPercent,
                minPercent = row.minPercent
            )
        }

    override suspend fun notes(): List<CoachNote> =
        database.userNoteDao().all().map { row ->
            CoachNote(
                activityId = row.activityId,
                title = row.title,
                notes = row.notes,
                effort1to10 = row.effort1to10,
                feeling = row.feeling,
                shoes = row.shoes
            )
        }

    private fun parseDate(text: String): LocalDate? = try {
        LocalDate.parse(text)
    } catch (_: Throwable) {
        null
    }
}
