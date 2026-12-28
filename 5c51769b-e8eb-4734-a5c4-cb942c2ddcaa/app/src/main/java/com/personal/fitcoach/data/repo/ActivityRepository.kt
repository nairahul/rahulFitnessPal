package com.personal.fitcoach.data.repo

import com.personal.fitcoach.data.db.ActivityEntity
import com.personal.fitcoach.data.db.AppDatabase
import com.personal.fitcoach.data.db.UserNoteEntity
import com.personal.fitcoach.domain.sync.ActivityRow
import com.personal.fitcoach.domain.track.TrackPoint
import com.personal.fitcoach.domain.track.TrackSample
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

/** The user's own notes and fields for one activity. */
data class UserNote(
    val activityId: Long,
    val title: String? = null,
    val notes: String? = null,
    val effort1to10: Int? = null,
    val feeling: String? = null,
    val shoes: String? = null
)

/** Everything the detail screen needs about one activity, with its route and samples. */
data class ActivityDetail(
    val id: Long,
    val source: String,
    val type: String,
    val start: Long,
    val end: Long,
    val activeDurationMs: Long?,
    val distanceM: Double?,
    val calories: Double?,
    val avgHr: Double?,
    val maxHr: Double?,
    val avgSpeed: Double?,
    val maxSpeed: Double?,
    val avgCadence: Double?,
    val elevationGainM: Double?,
    val elevationLossM: Double?,
    val customTitle: String?,
    val comment: String?,
    val deviceName: String?,
    val hasRoute: Boolean,
    val route: List<TrackPoint>,
    val samples: List<TrackSample>,
    val note: UserNote?
)

/** Read side of the stored activities for the Feed and the Detail screen. */
@Singleton
class ActivityRepository @Inject constructor(
    private val database: AppDatabase
) {
    private val activityDao = database.activityDao()
    private val routePointDao = database.routePointDao()
    private val sampleDao = database.sampleDao()
    private val userNoteDao = database.userNoteDao()

    fun observeTypes(): Flow<List<String>> = activityDao.observeTypes()

    fun observeFeed(type: String?, fromMs: Long?, toMs: Long?, limit: Int): Flow<List<ActivityRow>> =
        combine(
            activityDao.observeFeed(type, fromMs, toMs, limit),
            activityDao.observeNoteTitles()
        ) { activities, notes ->
            val titles = notes.associate { it.activityId to it.title }
            activities.map { it.toRow(titles[it.id]) }
        }

    suspend fun detail(id: Long): ActivityDetail? {
        val entity = activityDao.getById(id) ?: return null
        val route = routePointDao.routePoints(id).map {
            TrackPoint(time = it.time, lat = it.lat, lon = it.lon, altitudeM = it.altitudeM)
        }
        val samples = sampleDao.samples(id).map {
            TrackSample(
                time = it.time,
                heartRate = it.heartRate,
                speed = it.speed,
                cadence = it.cadence,
                power = it.power
            )
        }
        return ActivityDetail(
            id = entity.id,
            source = entity.source,
            type = entity.type,
            start = entity.start,
            end = entity.end,
            activeDurationMs = entity.activeDurationMs,
            distanceM = entity.distanceM,
            calories = entity.calories,
            avgHr = entity.avgHr,
            maxHr = entity.maxHr,
            avgSpeed = entity.avgSpeed,
            maxSpeed = entity.maxSpeed,
            avgCadence = entity.avgCadence,
            elevationGainM = entity.elevationGainM,
            elevationLossM = entity.elevationLossM,
            customTitle = entity.customTitle,
            comment = entity.comment,
            deviceName = entity.deviceName,
            hasRoute = entity.hasRoute,
            route = route,
            samples = samples,
            note = userNoteDao.get(id)?.toDomain()
        )
    }

    suspend fun routePoints(id: Long): List<TrackPoint> =
        routePointDao.routePoints(id).map {
            TrackPoint(time = it.time, lat = it.lat, lon = it.lon, altitudeM = it.altitudeM)
        }

    suspend fun saveNote(note: UserNote) {
        userNoteDao.upsert(
            UserNoteEntity(
                activityId = note.activityId,
                title = note.title?.trim()?.takeIf { it.isNotEmpty() },
                notes = note.notes?.trim()?.takeIf { it.isNotEmpty() },
                effort1to10 = note.effort1to10,
                feeling = note.feeling?.trim()?.takeIf { it.isNotEmpty() },
                shoes = note.shoes?.trim()?.takeIf { it.isNotEmpty() }
            )
        )
    }
}

private fun UserNoteEntity.toDomain(): UserNote = UserNote(
    activityId = activityId,
    title = title,
    notes = notes,
    effort1to10 = effort1to10,
    feeling = feeling,
    shoes = shoes
)

private fun ActivityEntity.toRow(noteTitle: String?): ActivityRow = ActivityRow(
    id = id,
    source = source,
    type = type,
    start = start,
    end = end,
    activeDurationMs = activeDurationMs,
    distanceM = distanceM,
    calories = calories,
    avgHr = avgHr,
    maxHr = maxHr,
    hasRoute = hasRoute,
    customTitle = customTitle,
    deviceName = deviceName,
    noteTitle = noteTitle
)
