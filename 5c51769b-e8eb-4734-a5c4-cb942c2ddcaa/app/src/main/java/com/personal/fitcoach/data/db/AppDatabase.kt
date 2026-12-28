package com.personal.fitcoach.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ActivityEntity::class,
        RoutePointEntity::class,
        SampleEntity::class,
        UserNoteEntity::class,
        DailySummaryEntity::class,
        SleepEntity::class,
        Spo2Entity::class,
        SyncStateEntity::class,
        CoachMessageEntity::class,
        CoachStateEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun activityDao(): ActivityDao
    abstract fun routePointDao(): RoutePointDao
    abstract fun sampleDao(): SampleDao
    abstract fun userNoteDao(): UserNoteDao
    abstract fun dailySummaryDao(): DailySummaryDao
    abstract fun sleepDao(): SleepDao
    abstract fun spo2Dao(): Spo2Dao
    abstract fun syncStateDao(): SyncStateDao
    abstract fun coachDao(): CoachDao

    companion object {
        /** Version 2 adds the coach chat tables. Existing data stays unchanged. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `coach_message` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`role` TEXT NOT NULL, " +
                        "`text` TEXT NOT NULL, " +
                        "`isError` INTEGER NOT NULL, " +
                        "`createdAtMs` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `coach_state` (" +
                        "`id` INTEGER NOT NULL, " +
                        "`contentsJson` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
            }
        }
    }
}
