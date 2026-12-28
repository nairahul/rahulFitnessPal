package com.personal.fitcoach.data.repo

import com.personal.fitcoach.data.db.AppDatabase
import com.personal.fitcoach.domain.progress.ProgressActivity
import com.personal.fitcoach.domain.progress.ProgressMath
import com.personal.fitcoach.domain.track.TrackPoint
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** Everything the Progress tab needs, loaded once per screen visit. */
data class ProgressData(
    val activities: List<ProgressActivity>,
    /** Route points of the running activities that have a route (activity id to points). */
    val routes: Map<Long, List<TrackPoint>>,
    /** Date to resting heart rate (bpm) for days that have a value. */
    val restingDays: List<Pair<LocalDate, Double>>,
    /** Wake-up date to sleep duration in hours for nights that have a value. */
    val sleepNights: List<Pair<LocalDate, Double>>
)

@Singleton
class ProgressRepository @Inject constructor(
    private val database: AppDatabase
) {
    suspend fun loadAll(): ProgressData {
        val zone = ZoneId.systemDefault()
        val entities = database.activityDao().all()
        val activities = entities.map {
            ProgressActivity(
                id = it.id,
                type = it.type,
                startMs = it.start,
                endMs = it.end,
                activeDurationMs = it.activeDurationMs,
                distanceM = it.distanceM,
                avgHr = it.avgHr,
                hasRoute = it.hasRoute
            )
        }

        val runIds = activities
            .filter { ProgressMath.isRunType(it.type) && it.hasRoute }
            .map { it.id }
        val routes = HashMap<Long, List<TrackPoint>>()
        for (chunk in runIds.chunked(200)) {
            database.routePointDao().routePointsFor(chunk)
                .groupBy { it.activityId }
                .forEach { (activityId, points) ->
                    routes[activityId] = points.map {
                        TrackPoint(time = it.time, lat = it.lat, lon = it.lon, altitudeM = it.altitudeM)
                    }
                }
        }

        val restingDays = database.dailySummaryDao().all().mapNotNull { row ->
            val hr = row.restingHr?.takeIf { it > 0.0 } ?: return@mapNotNull null
            val date = try {
                LocalDate.parse(row.date)
            } catch (_: Throwable) {
                return@mapNotNull null
            }
            date to hr
        }

        val sleepNights = database.sleepDao().all().mapNotNull { row ->
            val duration = row.durationMs?.takeIf { it > 0L }
                ?: (row.end - row.start).takeIf { it > 0L }
                ?: return@mapNotNull null
            ProgressMath.localDate(row.end, zone) to duration / 3_600_000.0
        }

        return ProgressData(
            activities = activities,
            routes = routes,
            restingDays = restingDays,
            sleepNights = sleepNights
        )
    }
}
