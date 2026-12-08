package com.savsir.skylayer.domain.model

import kotlinx.serialization.Serializable

/**
 * The hours and days ahead, for the weather screen and the home screen widgets. Kept apart from [WeatherState]: the
 * wallpaper never draws it, and it must not take part in [WeatherLevels.settle].
 */
@Serializable
data class WeatherForecast(
    val updatedAtMillis: Long = 0L,
    /** Offset of the forecast place from UTC, so hours and "today" follow the place, not the phone. */
    val utcOffsetSeconds: Int = 0,
    val hourly: List<HourlyForecast> = emptyList(),
    val daily: List<DailyForecast> = emptyList(),
    /** Air quality at the forecast place; null when not fetched or in forecasts saved before it existed. */
    val airQuality: AirQuality? = null
) {
    fun dayEndMillis(index: Int): Long =
        daily.getOrNull(index + 1)?.startMillis ?: (daily[index].startMillis + DAY_MS)

    /** The day [nowMillis] falls in at the forecast place and its end time, or null when the forecast has no such day. */
    fun dayRangeAt(nowMillis: Long): Pair<DailyForecast, Long>? {
        for (i in daily.indices) {
            val start = daily[i].startMillis
            val end = dayEndMillis(i)
            if (nowMillis >= start && nowMillis < end) return daily[i] to end
        }
        return null
    }

    /** The day [nowMillis] falls in at the forecast place, or null when the forecast has no such day. */
    fun dayAt(nowMillis: Long): DailyForecast? = dayRangeAt(nowMillis)?.first

    /** Up to [count] days from the one [nowMillis] is in. */
    fun daysFrom(nowMillis: Long, count: Int): List<DailyForecast> =
        daily.indices.asSequence()
            .filter { i -> dayEndMillis(i) > nowMillis }
            .take(count)
            .map { daily[it] }
            .toList()

    /** Up to [count] hours from the one [nowMillis] is in. */
    fun hoursFrom(nowMillis: Long, count: Int): List<HourlyForecast> =
        hourly.asSequence()
            .filter { it.timeMillis + HOUR_MS > nowMillis }
            .take(count)
            .toList()

    companion object {
        const val HOUR_MS = 3_600_000L
        const val DAY_MS = 86_400_000L
    }
}

@Serializable
data class HourlyForecast(
    val timeMillis: Long,
    val temperatureCelsius: Double,
    val effectType: WeatherEffectType,
    /** Chance of rain or snow in this hour, 0–100; null when the model does not give one. */
    val precipitationProbability: Int? = null,
    /** "Feels like" temperature; null in forecasts saved before it was fetched. */
    val apparentTemperatureCelsius: Double? = null,
    /** Relative humidity, 0–100; null when not given. */
    val relativeHumidityPercent: Int? = null,
    /** UV index; null when not given. */
    val uvIndex: Double? = null,
    /** Sea-level pressure in hPa; null when not given. */
    val pressureHpa: Double? = null,
    /** Rain and snow water equivalent in this hour, in mm; null when not given. */
    val precipitationMm: Double? = null,
    val windSpeedKmh: Double? = null,
    val windGustsKmh: Double? = null,
    val dewPointCelsius: Double? = null,
    val visibilityMeters: Double? = null
)

@Serializable
data class DailyForecast(
    /** Local midnight at the forecast place. */
    val startMillis: Long,
    val maxCelsius: Double,
    val minCelsius: Double,
    /** The day's main weather (as by day); null in forecasts saved before it was fetched. */
    val effectType: WeatherEffectType? = null,
    /** Highest hourly chance of rain or snow in the day, 0–100; null when not given. */
    val precipitationProbabilityMax: Int? = null,
    /** Total rain and snow water equivalent over the day, in mm; null when not given. */
    val precipitationSumMm: Double? = null,
    val sunriseMillis: Long? = null,
    val sunsetMillis: Long? = null,
    val uvIndexMax: Double? = null,
    val windSpeedMaxKmh: Double? = null,
    val precipitationHours: Double? = null
)
