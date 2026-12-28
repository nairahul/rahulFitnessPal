package com.personal.fitcoach.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.personal.fitcoach.domain.sync.ActivityHeader
import kotlinx.coroutines.flow.Flow

@Dao
interface ActivityDao {
    @Query("SELECT id, source, sourceId, type, start, end FROM activity")
    suspend fun headers(): List<ActivityHeader>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(activity: ActivityEntity): Long

    @Update
    suspend fun update(activity: ActivityEntity)

    @Query("DELETE FROM activity WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM activity WHERE source = :source AND sourceId IN (:sourceIds)")
    suspend fun deleteBySourceIds(source: String, sourceIds: List<String>): Int

    @Query("SELECT * FROM activity ORDER BY start DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<ActivityEntity>>

    @Query("SELECT * FROM activity WHERE id = :id")
    suspend fun getById(id: Long): ActivityEntity?

    @Query(
        "SELECT * FROM activity " +
            "WHERE (:type IS NULL OR type = :type) " +
            "AND (:fromMs IS NULL OR start >= :fromMs) " +
            "AND (:toMs IS NULL OR start < :toMs) " +
            "ORDER BY start DESC LIMIT :limit"
    )
    fun observeFeed(type: String?, fromMs: Long?, toMs: Long?, limit: Int): Flow<List<ActivityEntity>>

    @Query("SELECT DISTINCT type FROM activity ORDER BY type")
    fun observeTypes(): Flow<List<String>>

    @Query("SELECT activityId, title FROM user_note")
    fun observeNoteTitles(): Flow<List<NoteTitle>>

    @Query("SELECT * FROM activity ORDER BY start")
    suspend fun all(): List<ActivityEntity>
}

/** Id and user title of one note row; used to show the edited title in the Feed. */
data class NoteTitle(val activityId: Long, val title: String?)

@Dao
interface RoutePointDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(points: List<RoutePointEntity>)

    @Query("DELETE FROM route_point WHERE activityId = :activityId")
    suspend fun deleteForActivity(activityId: Long)

    @Query("SELECT * FROM route_point WHERE activityId = :activityId ORDER BY time")
    suspend fun routePoints(activityId: Long): List<RoutePointEntity>

    @Query("SELECT * FROM route_point WHERE activityId IN (:activityIds) ORDER BY activityId, time")
    suspend fun routePointsFor(activityIds: List<Long>): List<RoutePointEntity>
}

@Dao
interface SampleDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(samples: List<SampleEntity>)

    @Query("DELETE FROM sample WHERE activityId = :activityId")
    suspend fun deleteForActivity(activityId: Long)

    @Query("SELECT * FROM sample WHERE activityId = :activityId ORDER BY time")
    suspend fun samples(activityId: Long): List<SampleEntity>
}

@Dao
interface UserNoteDao {
    @Query("SELECT * FROM user_note WHERE activityId = :activityId")
    suspend fun get(activityId: Long): UserNoteEntity?

    @Query("SELECT * FROM user_note WHERE activityId = :activityId")
    fun observe(activityId: Long): Flow<UserNoteEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(note: UserNoteEntity)

    @Query("SELECT * FROM user_note ORDER BY activityId")
    suspend fun all(): List<UserNoteEntity>

    /** Copies a note to a new activity only when that activity has no note yet. */
    @Query(
        "INSERT OR IGNORE INTO user_note (activityId, title, notes, effort1to10, feeling, shoes) " +
            "SELECT :toActivityId, title, notes, effort1to10, feeling, shoes FROM user_note " +
            "WHERE activityId = :fromActivityId"
    )
    suspend fun copyNote(fromActivityId: Long, toActivityId: Long)
}

@Dao
interface DailySummaryDao {
    @Query("SELECT * FROM daily_summary WHERE date = :date")
    suspend fun get(date: String): DailySummaryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: DailySummaryEntity)

    @Query("SELECT * FROM daily_summary ORDER BY date")
    suspend fun all(): List<DailySummaryEntity>
}

@Dao
interface SleepDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<SleepEntity>)

    @Query("DELETE FROM sleep WHERE source = :source AND sourceId = :sourceId")
    suspend fun deleteBySourceId(source: String, sourceId: String): Int

    @Query("SELECT * FROM sleep ORDER BY start")
    suspend fun all(): List<SleepEntity>
}

@Dao
interface Spo2Dao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<Spo2Entity>)

    @Query("DELETE FROM spo2 WHERE source = :source AND sourceId = :sourceId")
    suspend fun deleteBySourceId(source: String, sourceId: String): Int

    @Query("SELECT * FROM spo2 ORDER BY start")
    suspend fun all(): List<Spo2Entity>
}

@Dao
interface SyncStateDao {
    @Query("SELECT * FROM sync_state WHERE source = :source")
    suspend fun get(source: String): SyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: SyncStateEntity)

    @Query("SELECT * FROM sync_state")
    fun observeAll(): Flow<List<SyncStateEntity>>
}
