package com.savsir.skylayer.domain.model

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

enum class WeatherAlertType { RAIN_SOON, FROST, HEAT, HIGH_UV, POOR_AIR, STRONG_WIND }

@Serializable
data class AlertThresholds(
    val rainProbabilityMin: Int = WeatherAlertEvaluator.RAIN_PROBABILITY_MIN,
    val frostMaxCelsius: Double = WeatherAlertEvaluator.FROST_MAX_CELSIUS,
    val heatMinCelsius: Double = WeatherAlertEvaluator.HEAT_MIN_CELSIUS,
    val highUvMin: Double = WeatherAlertEvaluator.HIGH_UV_MIN,
    val poorAirAbove: Int = WeatherAlertEvaluator.POOR_AIR_ABOVE,
    val strongWindMinKmh: Double = WeatherAlertEvaluator.STRONG_WIND_MIN_KMH
)

/**
 * One alert to send.
 *
 * @param value by type: chance of rain in percent, °C, UV index, European AQI, or wind km/h.
 * @param atMillis the hour the event is expected (now for air quality).
 */
data class WeatherAlert(val type: WeatherAlertType, val value: Double, val atMillis: Long)

/**
 * Decides which alerts a background sync sends for the current location. Forecast windows and
 * per-day cooldown checks use the forecast place's time zone from [WeatherForecast.utcOffsetSeconds],
 * while quiet hours use [quietZone] (the phone's clock).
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
    const val STRONG_WIND_MIN_KMH = 50.0

    private val PRECIPITATING = setOf(
        WeatherEffectType.DRIZZLE,
        WeatherEffectType.RAIN,
        WeatherEffectType.HEAVY_RAIN,
        WeatherEffectType.THUNDERSTORM,
        WeatherEffectType.SNOW,
        WeatherEffectType.SLEET,
        WeatherEffectType.HAIL
    )

    fun isQuietMinute(minuteOfDay: Int, startMinutes: Int, endMinutes: Int): Boolean {
        if (startMinutes == endMinutes) return false
        return if (startMinutes < endMinutes) {
            minuteOfDay in startMinutes until endMinutes
        } else {
            minuteOfDay >= startMinutes || minuteOfDay < endMinutes
        }
    }

    fun evaluate(
        weather: WeatherState,
        forecast: WeatherForecast,
        enabled: Set<WeatherAlertType>,
        lastSent: Map<WeatherAlertType, Long>,
        nowMillis: Long,
        quietHoursEnabled: Boolean = true,
        quietStartMinutes: Int = QUIET_START_HOUR * 60,
        quietEndMinutes: Int = QUIET_END_HOUR * 60,
        thresholds: AlertThresholds = AlertThresholds(),
        quietZone: ZoneId = ZoneId.systemDefault()
    ): List<WeatherAlert> {
        if (enabled.isEmpty()) return emptyList()
        val offset = ZoneOffset.ofTotalSeconds(forecast.utcOffsetSeconds)
        if (quietHoursEnabled) {
            // Quiet hours follow the user's phone clock, not a distant manual city's time zone
            val local = Instant.ofEpochMilli(nowMillis).atZone(quietZone)
            val minuteOfDay = local.hour * 60 + local.minute
            if (isQuietMinute(minuteOfDay, quietStartMinutes, quietEndMinutes)) return emptyList()
        }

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
                    .firstOrNull { it.precipitationProbability != null && it.precipitationProbability >= thresholds.rainProbabilityMin }
                    ?.let { hour ->
                        val prob = hour.precipitationProbability ?: 0
                        alerts += WeatherAlert(
                            WeatherAlertType.RAIN_SOON,
                            prob.toDouble(),
                            hour.timeMillis
                        )
                    }
            }
        }

        val nextHours = forecast.hoursWithin(nowMillis, DAILY_WINDOW_MS)

        if (WeatherAlertType.FROST in enabled && !sentToday(WeatherAlertType.FROST)) {
            nextHours.minByOrNull { it.temperatureCelsius }
                ?.takeIf { it.temperatureCelsius <= thresholds.frostMaxCelsius }
                ?.let { alerts += WeatherAlert(WeatherAlertType.FROST, it.temperatureCelsius, it.timeMillis) }
        }

        if (WeatherAlertType.HEAT in enabled && !sentToday(WeatherAlertType.HEAT)) {
            nextHours.maxByOrNull { it.temperatureCelsius }
                ?.takeIf { it.temperatureCelsius >= thresholds.heatMinCelsius }
                ?.let { alerts += WeatherAlert(WeatherAlertType.HEAT, it.temperatureCelsius, it.timeMillis) }
        }

        if (WeatherAlertType.HIGH_UV in enabled && !sentToday(WeatherAlertType.HIGH_UV)) {
            nextHours.filter { it.uvIndex != null }
                .maxByOrNull { it.uvIndex ?: 0.0 }
                ?.takeIf { (it.uvIndex ?: 0.0) >= thresholds.highUvMin }
                ?.let { alerts += WeatherAlert(WeatherAlertType.HIGH_UV, it.uvIndex ?: 0.0, it.timeMillis) }
        }

        if (WeatherAlertType.POOR_AIR in enabled && !sentToday(WeatherAlertType.POOR_AIR)) {
            val aqi = forecast.airQuality?.europeanAqi
            if (aqi != null && aqi > thresholds.poorAirAbove) {
                alerts += WeatherAlert(WeatherAlertType.POOR_AIR, aqi.toDouble(), nowMillis)
            }
        }

        if (WeatherAlertType.STRONG_WIND in enabled && !sentToday(WeatherAlertType.STRONG_WIND)) {
            nextHours.filter { it.windSpeedKmh != null }
                .maxByOrNull { it.windSpeedKmh ?: 0.0 }
                ?.takeIf { (it.windSpeedKmh ?: 0.0) >= thresholds.strongWindMinKmh }
                ?.let { peakHour ->
                    val peak = peakHour.windSpeedKmh ?: 0.0
                    alerts += WeatherAlert(WeatherAlertType.STRONG_WIND, peak, peakHour.timeMillis)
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
