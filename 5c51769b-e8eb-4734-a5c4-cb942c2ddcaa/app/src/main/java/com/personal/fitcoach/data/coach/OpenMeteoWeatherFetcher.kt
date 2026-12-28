package com.personal.fitcoach.data.coach

import com.personal.fitcoach.domain.coach.WeatherFetcher
import com.personal.fitcoach.domain.coach.WeatherHour
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Open-Meteo weather at the start hour of an activity.
 * Uses the forecast endpoint for recent dates (it also serves the past) and the archive
 * endpoint for older dates. Returns null when there is no data.
 */
@Singleton
class OpenMeteoWeatherFetcher @Inject constructor() : WeatherFetcher {

    override suspend fun fetch(latRounded: Double, lonRounded: Double, date: LocalDate, hour: Int): WeatherHour? =
        withContext(Dispatchers.IO) {
            try {
                val today = LocalDate.now()
                val base = if (!date.isBefore(today.minusDays(FORECAST_PAST_DAYS))) {
                    "https://api.open-meteo.com/v1/forecast"
                } else {
                    "https://archive-api.open-meteo.com/v1/archive"
                }
                val url = base +
                    "?latitude=$latRounded&longitude=$lonRounded" +
                    "&start_date=$date&end_date=$date" +
                    "&hourly=temperature_2m,apparent_temperature,relative_humidity_2m," +
                    "precipitation,wind_speed_10m,weather_code" +
                    "&wind_speed_unit=kmh&timezone=auto"
                val result = httpRequest(url = url, method = "GET", headers = emptyMap(), body = null)
                if (result.code !in 200..299) return@withContext null
                val root = Json.parseToJsonElement(result.body) as? JsonObject ?: return@withContext null
                val hourly = root["hourly"] as? JsonObject ?: return@withContext null
                val times = hourly["time"] as? JsonArray ?: return@withContext null
                val index = hourIndex(times, date, hour) ?: return@withContext null

                fun number(name: String): Double? =
                    (hourly[name] as? JsonArray)?.getOrNull(index)
                        ?.let { (it as? JsonPrimitive)?.doubleOrNull }

                val temperature = number("temperature_2m") ?: return@withContext null
                WeatherHour(
                    temperatureC = temperature,
                    feelsLikeC = number("apparent_temperature"),
                    humidityPct = number("relative_humidity_2m"),
                    precipitationMm = number("precipitation"),
                    windKmh = number("wind_speed_10m"),
                    weatherCode = number("weather_code")?.toInt()
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }

    /** Open-Meteo hourly times look like "2026-02-09T07:00" in the local time zone. */
    private fun hourIndex(times: JsonArray, date: LocalDate, hour: Int): Int? {
        val wanted = date.toString() + "T" + String.format(Locale.UK, "%02d:00", hour)
        val exact = times.indexOfFirst { (it as? JsonPrimitive)?.contentOrNull == wanted }
        if (exact >= 0) return exact
        // Some archive responses use a different minute part. Take the first value of that day.
        val prefix = date.toString() + "T"
        return times.indexOfFirst { (it as? JsonPrimitive)?.contentOrNull?.startsWith(prefix) == true }
            .takeIf { it >= 0 }
    }

    private companion object {
        const val FORECAST_PAST_DAYS = 85L
    }
}
