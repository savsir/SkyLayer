package com.savsir.skylayer.domain.model

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** What the morning notification says about the day ahead at the current location. */
data class DailySummary(
    val maxCelsius: Double,
    val minCelsius: Double,
    /** The day's main weather; null in forecasts saved before it was fetched. */
    val effectType: WeatherEffectType?,
    /** Highest chance of rain or snow over the day, 0–100; null when not given. */
    val precipitationProbabilityMax: Int?,
    /** First hour still ahead today with a likely shower ([RAIN_LIKELY_PERCENT]); null when none. */
    val rainFromMillis: Long?
) {
    companion object {
        const val RAIN_LIKELY_PERCENT = 50

        /** Default time of day for the summary, minutes since midnight (07:30). */
        const val DEFAULT_MINUTES = 7 * 60 + 30

        /** A summary this long past its time is dropped (the phone slept through it). */
        const val LATE_LIMIT_MS = 3 * 3_600_000L

        /** A forecast older than this is not summarised: it may not cover today any more. */
        const val STALE_FORECAST_MS = 12 * 3_600_000L

        /** The summary of the day [nowMillis] is in, or null when the forecast has no such day. */
        fun of(forecast: WeatherForecast, nowMillis: Long): DailySummary? {
            val (day, dayEnd) = forecast.dayRangeAt(nowMillis) ?: return null
            val rainFrom = forecast.hourly.firstOrNull { hour ->
                hour.timeMillis + WeatherForecast.HOUR_MS > nowMillis &&
                    hour.timeMillis < dayEnd &&
                    (hour.precipitationProbability ?: 0) >= RAIN_LIKELY_PERCENT
            }?.timeMillis
            return DailySummary(
                maxCelsius = day.maxCelsius,
                minCelsius = day.minCelsius,
                effectType = day.effectType,
                precipitationProbabilityMax = day.precipitationProbabilityMax,
                rainFromMillis = rainFrom
            )
        }

        /** The next time after [nowMillis] that the clock in [zone] shows [minutesOfDay]. */
        fun nextRunMillis(nowMillis: Long, zone: ZoneId, minutesOfDay: Int): Long {
            val clamped = minutesOfDay.coerceIn(0, 24 * 60 - 1)
            val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zone)
            val time = LocalTime.of(clamped / 60, clamped % 60)
            var next = now.with(time)
            if (!next.isAfter(now)) next = next.plusDays(1).with(time)
            return next.toInstant().toEpochMilli()
        }
    }
}
