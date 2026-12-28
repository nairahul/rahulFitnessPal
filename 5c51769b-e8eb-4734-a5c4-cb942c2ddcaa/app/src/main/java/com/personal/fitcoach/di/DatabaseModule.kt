package com.personal.fitcoach.di

import android.content.Context
import androidx.room.Room
import com.personal.fitcoach.data.db.AppDatabase
import com.personal.fitcoach.data.db.RoomFitnessStore
import com.personal.fitcoach.data.source.healthconnect.HealthConnectSyncSource
import com.personal.fitcoach.data.source.samsung.SamsungSyncSource
import com.personal.fitcoach.domain.sync.FitnessStore
import com.personal.fitcoach.domain.sync.SyncSource
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "fitcoach.db")
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .build()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SyncModule {
    @Binds
    @Singleton
    abstract fun bindFitnessStore(impl: RoomFitnessStore): FitnessStore

    @Binds
    @IntoSet
    abstract fun bindSamsungSync(impl: SamsungSyncSource): SyncSource

    @Binds
    @IntoSet
    abstract fun bindHealthConnectSync(impl: HealthConnectSyncSource): SyncSource
}
