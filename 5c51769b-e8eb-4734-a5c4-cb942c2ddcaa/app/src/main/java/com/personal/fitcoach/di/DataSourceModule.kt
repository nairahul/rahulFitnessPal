package com.personal.fitcoach.di

import com.personal.fitcoach.data.source.healthconnect.HealthConnectDataSource
import com.personal.fitcoach.data.source.samsung.SamsungHealthDataSource
import com.personal.fitcoach.domain.FitnessDataSource
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

@Module
@InstallIn(SingletonComponent::class)
abstract class DataSourceModule {

    @Binds
    @IntoSet
    abstract fun bindSamsungHealth(impl: SamsungHealthDataSource): FitnessDataSource

    @Binds
    @IntoSet
    abstract fun bindHealthConnect(impl: HealthConnectDataSource): FitnessDataSource
}
