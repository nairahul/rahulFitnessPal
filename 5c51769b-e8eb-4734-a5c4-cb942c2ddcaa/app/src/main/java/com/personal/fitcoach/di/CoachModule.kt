package com.personal.fitcoach.di

import com.personal.fitcoach.data.coach.OpenMeteoWeatherFetcher
import com.personal.fitcoach.data.coach.RestGeminiApi
import com.personal.fitcoach.data.coach.RoomCoachStore
import com.personal.fitcoach.data.settings.UserSettingsStore
import com.personal.fitcoach.domain.coach.CoachEngine
import com.personal.fitcoach.domain.coach.CoachStore
import com.personal.fitcoach.domain.coach.CoachToolExecutor
import com.personal.fitcoach.domain.coach.CoachToolRunner
import com.personal.fitcoach.domain.coach.GeminiApi
import com.personal.fitcoach.domain.coach.WeatherFetcher
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class CoachModule {
    @Binds
    @Singleton
    abstract fun bindCoachStore(impl: RoomCoachStore): CoachStore

    @Binds
    @Singleton
    abstract fun bindWeatherFetcher(impl: OpenMeteoWeatherFetcher): WeatherFetcher

    @Binds
    @Singleton
    abstract fun bindGeminiApi(impl: RestGeminiApi): GeminiApi

    companion object {
        @Provides
        @Singleton
        fun provideToolRunner(
            store: CoachStore,
            weather: WeatherFetcher,
            settings: UserSettingsStore
        ): CoachToolRunner = CoachToolExecutor(
            store = store,
            weather = weather,
            maxHr = { settings.settings.value.maxHr }
        )

        @Provides
        @Singleton
        fun provideCoachEngine(api: GeminiApi, tools: CoachToolRunner): CoachEngine =
            CoachEngine(api = api, tools = tools)
    }
}
