package com.savsir.skylayer.domain.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToInt

enum class WeatherAlertType { RAIN_SOON, FROST, HEAT, HIGH_UV, POOR_AIR }

/**
 * One alert to send.
 *
 * @param value by type: chance of rain in percent, °C (rounded), UV index (rounded) or European AQI.
 * @param atMillis the hour the event is expected (now for air quality).
 */
data class WeatherAlert(val type: WeatherAlertType, val value: Int, val atMillis: Long)

/**
 * Decides which alerts a background sync sends for the current location. Every clock time is the
 * forecast place's, from [WeatherForecast.utcOffsetSeconds], not the phone's.
 */
object WeatherAlertEvaluator {
    /** No alerts from 22:00 up to 07:00, local time. */
    const val QUIET_START_HOUR = 22
    const val QUIET_END_HOUR = 7

    const val RAIN_PROBABILITY_MIN = 60
    const val RAIN_WINDOW_MS = 2 * WeatherForecast.HOUR_MS
    /** A rain alert is not repeated within this time. */
    const val RAIN_COOLDOWN_MS = 3 * WeatherForecast.HOUR_MS

    const val DAILY_WINDOW_MS = 12 * WeatherForecast.HOUR_MS
    const val FROST_MAX_CELSIUS = 0.0
    const val HEAT_MIN_CELSIUS = 35.0
    const val HIGH_UV_MIN = 8.0
    /** European AQI above this counts as poor air. */
    const val POOR_AIR_ABOVE = 80

    private val PRECIPITATING = setOf(
        WeatherEffectType.DRIZZLE,
        WeatherEffectType.RAIN,
        WeatherEffectType.HEAVY_RAIN,
        WeatherEffectType.THUNDERSTORM,
        WeatherEffectType.SNOW,
        WeatherEffectType.SLEET,
        WeatherEffectType.HAIL
    )

    fun evaluate(
        weather: WeatherState,
        forecast: WeatherForecast,
        enabled: Set<WeatherAlertType>,
        lastSent: Map<WeatherAlertType, Long>,
        nowMillis: Long
    ): List<WeatherAlert> {
        if (enabled.isEmpty()) return emptyList()
        val offset = ZoneOffset.ofTotalSeconds(forecast.utcOffsetSeconds)
        val localHour = Instant.ofEpochMilli(nowMillis).atOffset(offset).hour
        if (localHour >= QUIET_START_HOUR || localHour < QUIET_END_HOUR) return emptyList()

        val today = localDate(nowMillis, offset)
        val alerts = mutableListOf<WeatherAlert>()

        // Sent earlier on the same local day: once a day is enough for these
        fun sentToday(type: WeatherAlertType): Boolean =
            lastSent[type]?.let { localDate(it, offset) == today } ?: false

        if (WeatherAlertType.RAIN_SOON in enabled && weather.effectType !in PRECIPITATING) {
            val last = lastSent[WeatherAlertType.RAIN_SOON]
            val cooledDown = last == null || nowMillis - last >= RAIN_COOLDOWN_MS
            if (cooledDown) {
                forecast.hoursWithin(nowMillis, RAIN_WINDOW_MS)
                    .firstOrNull { (it.precipitationProbability ?: 0) >= RAIN_PROBABILITY_MIN }
                    ?.let { hour ->
                        alerts += WeatherAlert(
                            WeatherAlertType.RAIN_SOON,
                            hour.precipitationProbability ?: 0,
                            hour.timeMillis
                        )
                    }
            }
        }

        val nextHours = forecast.hoursWithin(nowMillis, DAILY_WINDOW_MS)

        if (WeatherAlertType.FROST in enabled && !sentToday(WeatherAlertType.FROST)) {
            nextHours.minByOrNull { it.temperatureCelsius }
                ?.takeIf { it.temperatureCelsius <= FROST_MAX_CELSIUS }
                ?.let { alerts += WeatherAlert(WeatherAlertType.FROST, it.temperatureCelsius.roundToInt(), it.timeMillis) }
        }

        if (WeatherAlertType.HEAT in enabled && !sentToday(WeatherAlertType.HEAT)) {
            nextHours.maxByOrNull { it.temperatureCelsius }
                ?.takeIf { it.temperatureCelsius >= HEAT_MIN_CELSIUS }
                ?.let { alerts += WeatherAlert(WeatherAlertType.HEAT, it.temperatureCelsius.roundToInt(), it.timeMillis) }
        }

        if (WeatherAlertType.HIGH_UV in enabled && !sentToday(WeatherAlertType.HIGH_UV)) {
            nextHours.filter { it.uvIndex != null }
                .maxByOrNull { it.uvIndex ?: 0.0 }
                ?.takeIf { (it.uvIndex ?: 0.0) >= HIGH_UV_MIN }
                ?.let { alerts += WeatherAlert(WeatherAlertType.HIGH_UV, (it.uvIndex ?: 0.0).roundToInt(), it.timeMillis) }
        }

        if (WeatherAlertType.POOR_AIR in enabled && !sentToday(WeatherAlertType.POOR_AIR)) {
            val aqi = forecast.airQuality?.europeanAqi
            if (aqi != null && aqi > POOR_AIR_ABOVE) {
                alerts += WeatherAlert(WeatherAlertType.POOR_AIR, aqi, nowMillis)
            }
        }

        return alerts
    }

    /** Hours whose time is in (now, now + [windowMs]]. */
    private fun WeatherForecast.hoursWithin(nowMillis: Long, windowMs: Long): List<HourlyForecast> =
        hourly.filter { it.timeMillis > nowMillis && it.timeMillis <= nowMillis + windowMs }

    private fun localDate(millis: Long, offset: ZoneOffset): LocalDate =
        Instant.ofEpochMilli(millis).atOffset(offset).toLocalDate()
}
