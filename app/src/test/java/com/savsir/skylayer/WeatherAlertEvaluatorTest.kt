package com.savsir.skylayer

import com.savsir.skylayer.domain.model.AirQuality
import com.savsir.skylayer.domain.model.AlertThresholds
import com.savsir.skylayer.domain.model.HourlyForecast
import com.savsir.skylayer.domain.model.WeatherAlert
import com.savsir.skylayer.domain.model.WeatherAlertEvaluator
import com.savsir.skylayer.domain.model.WeatherAlertType
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherForecast
import com.savsir.skylayer.domain.model.WeatherState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class WeatherAlertEvaluatorTest {

    private val hourMs = 3_600_000L
    private val now = Instant.parse("2026-07-01T12:00:00Z").toEpochMilli()
    private val allTypes = WeatherAlertType.entries.toSet()
    private val dry = WeatherState(effectType = WeatherEffectType.CLEAR_DAY)

    /** Index i is [base] + i hours, for i in 0..12: mild, dry, low UV, so no alert fires. */
    private fun mildHours(base: Long = now): List<HourlyForecast> =
        (0..12).map { i ->
            HourlyForecast(
                timeMillis = base + i * hourMs,
                temperatureCelsius = 20.0,
                effectType = WeatherEffectType.CLEAR_DAY,
                precipitationProbability = 0,
                uvIndex = 1.0
            )
        }

    private fun List<HourlyForecast>.at(index: Int, change: (HourlyForecast) -> HourlyForecast) =
        mapIndexed { i, hour -> if (i == index) change(hour) else hour }

    private fun forecast(
        hourly: List<HourlyForecast> = mildHours(),
        aqi: Int? = 20,
        utcOffsetSeconds: Int = 0
    ) = WeatherForecast(
        utcOffsetSeconds = utcOffsetSeconds,
        hourly = hourly,
        airQuality = AirQuality(europeanAqi = aqi)
    )

    private fun evaluate(
        forecast: WeatherForecast,
        weather: WeatherState = dry,
        enabled: Set<WeatherAlertType> = allTypes,
        lastSent: Map<WeatherAlertType, Long> = emptyMap(),
        nowMillis: Long = now,
        quietHoursEnabled: Boolean = true,
        quietStartMinutes: Int = WeatherAlertEvaluator.QUIET_START_HOUR * 60,
        quietEndMinutes: Int = WeatherAlertEvaluator.QUIET_END_HOUR * 60,
        thresholds: AlertThresholds = AlertThresholds(),
        quietZone: ZoneId = ZoneOffset.UTC
    ) = WeatherAlertEvaluator.evaluate(
        weather = weather,
        forecast = forecast,
        enabled = enabled,
        lastSent = lastSent,
        nowMillis = nowMillis,
        quietHoursEnabled = quietHoursEnabled,
        quietStartMinutes = quietStartMinutes,
        quietEndMinutes = quietEndMinutes,
        thresholds = thresholds,
        quietZone = quietZone
    )

    private val rainAtOne = mildHours().at(1) { it.copy(precipitationProbability = 60) }

    @Test
    fun `rain soon fires when dry and an hour ahead is 60 percent`() {
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.RAIN_SOON, 60.0, now + hourMs)),
            evaluate(forecast(rainAtOne))
        )
    }

    @Test
    fun `rain soon skips null precipitation probability`() {
        val allNull = mildHours().at(1) { it.copy(precipitationProbability = null) }
        assertTrue(evaluate(forecast(allNull)).isEmpty())

        val nullThenRain = mildHours()
            .at(1) { it.copy(precipitationProbability = null) }
            .at(2) { it.copy(precipitationProbability = 75) }
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.RAIN_SOON, 75.0, now + 2 * hourMs)),
            evaluate(forecast(nullThenRain))
        )
    }

    @Test
    fun `no rain alert while it already rains`() {
        val raining = WeatherState(effectType = WeatherEffectType.RAIN)
        assertTrue(evaluate(forecast(rainAtOne), weather = raining).isEmpty())
    }

    @Test
    fun `rain alert waits three hours`() {
        assertTrue(
            evaluate(
                forecast(rainAtOne),
                lastSent = mapOf(WeatherAlertType.RAIN_SOON to now - 2 * hourMs)
            ).isEmpty()
        )
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.RAIN_SOON, 60.0, now + hourMs)),
            evaluate(
                forecast(rainAtOne),
                lastSent = mapOf(WeatherAlertType.RAIN_SOON to now - 3 * hourMs - 1)
            )
        )
    }

    @Test
    fun `frost heat and uv thresholds`() {
        val hours = mildHours()
            .at(3) { it.copy(temperatureCelsius = -0.4) }
            .at(6) { it.copy(temperatureCelsius = 35.0, uvIndex = 8.0) }
        assertEquals(
            listOf(
                WeatherAlert(WeatherAlertType.FROST, -0.4, now + 3 * hourMs),
                WeatherAlert(WeatherAlertType.HEAT, 35.0, now + 6 * hourMs),
                WeatherAlert(WeatherAlertType.HIGH_UV, 8.0, now + 6 * hourMs)
            ),
            evaluate(forecast(hours))
        )
    }

    @Test
    fun `poor air above eighty`() {
        assertTrue(evaluate(forecast(aqi = 80)).isEmpty())
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.POOR_AIR, 81.0, now)),
            evaluate(forecast(aqi = 81))
        )
    }

    @Test
    fun `daily alert once per local day`() {
        val hot = forecast(mildHours().at(4) { it.copy(temperatureCelsius = 36.0) })
        val sameDay = Instant.parse("2026-07-01T08:00:00Z").toEpochMilli()
        val dayBefore = Instant.parse("2026-06-30T23:00:00Z").toEpochMilli()

        assertTrue(evaluate(hot, lastSent = mapOf(WeatherAlertType.HEAT to sameDay)).isEmpty())
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.HEAT, 36.0, now + 4 * hourMs)),
            evaluate(hot, lastSent = mapOf(WeatherAlertType.HEAT to dayBefore))
        )
    }

    @Test
    fun `quiet hours use the phone zone rather than the forecast place offset`() {
        val evening = Instant.parse("2026-07-01T20:30:00Z").toEpochMilli()
        val hours = mildHours(base = evening).at(2) { it.copy(temperatureCelsius = 36.0) }

        // 23:30 on phone clock -> silenced even when forecast place is UTC+0
        assertTrue(
            evaluate(forecast(hours, utcOffsetSeconds = 0), nowMillis = evening, quietZone = ZoneOffset.ofHours(3)).isEmpty()
        )
        // 20:30 on phone clock -> allowed even when forecast place is UTC+3 (23:30 there)
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.HEAT, 36.0, evening + 2 * hourMs)),
            evaluate(forecast(hours, utcOffsetSeconds = 3 * 3600), nowMillis = evening, quietZone = ZoneOffset.UTC)
        )
    }

    @Test
    fun `disabled types are ignored`() {
        val hours = rainAtOne.at(5) { it.copy(temperatureCelsius = 36.0) }
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.HEAT, 36.0, now + 5 * hourMs)),
            evaluate(forecast(hours), enabled = setOf(WeatherAlertType.HEAT))
        )
    }

    @Test
    fun `strong wind fires from sustained wind speed`() {
        val hours = mildHours()
            .at(2) { it.copy(windSpeedKmh = 52.4, windGustsKmh = 40.0) }
            .at(4) { it.copy(windSpeedKmh = 49.9) }
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.STRONG_WIND, 52.4, now + 2 * hourMs)),
            evaluate(forecast(hours))
        )
    }

    @Test
    fun `strong wind checks sustained speed and ignores ordinary gusts below sustained threshold`() {
        val breezyGusts = mildHours().at(3) { it.copy(windSpeedKmh = 30.0, windGustsKmh = 64.6) }
        assertTrue(evaluate(forecast(breezyGusts)).isEmpty())

        val sustained = mildHours().at(3) { it.copy(windSpeedKmh = 64.6, windGustsKmh = 85.0) }
        val windy = forecast(sustained)
        val sameDay = Instant.parse("2026-07-01T05:00:00Z").toEpochMilli()
        val dayBefore = Instant.parse("2026-06-30T23:00:00Z").toEpochMilli()

        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.STRONG_WIND, 64.6, now + 3 * hourMs)),
            evaluate(windy)
        )
        assertTrue(evaluate(windy, lastSent = mapOf(WeatherAlertType.STRONG_WIND to sameDay)).isEmpty())
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.STRONG_WIND, 64.6, now + 3 * hourMs)),
            evaluate(windy, lastSent = mapOf(WeatherAlertType.STRONG_WIND to dayBefore))
        )
    }

    @Test
    fun `custom alert thresholds override defaults`() {
        val hours = mildHours()
            .at(1) { it.copy(precipitationProbability = 35) }
            .at(4) { it.copy(temperatureCelsius = 36.0) }
            .at(6) { it.copy(windSpeedKmh = 38.0) }
        val custom = AlertThresholds(
            rainProbabilityMin = 30,
            heatMinCelsius = 38.0,
            strongWindMinKmh = 35.0
        )

        assertEquals(
            listOf(
                WeatherAlert(WeatherAlertType.RAIN_SOON, 35.0, now + hourMs),
                WeatherAlert(WeatherAlertType.STRONG_WIND, 38.0, now + 6 * hourMs)
            ),
            evaluate(forecast(hours), thresholds = custom)
        )
    }

    @Test
    fun `quiet hours disabled allows alerts at night`() {
        val night = Instant.parse("2026-07-01T23:30:00Z").toEpochMilli()
        val hours = mildHours(base = night).at(1) { it.copy(precipitationProbability = 80) }

        assertTrue(evaluate(forecast(hours), nowMillis = night, quietHoursEnabled = true).isEmpty())
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.RAIN_SOON, 80.0, night + hourMs)),
            evaluate(forecast(hours), nowMillis = night, quietHoursEnabled = false)
        )
    }

    @Test
    fun `custom daytime and overnight quiet hours plus equal start and end`() {
        // now is 12:00Z; test 13:30Z inside daytime quiet hours 13:00..15:00
        val earlyAfternoon = Instant.parse("2026-07-01T13:30:00Z").toEpochMilli()
        val afternoonEnd = Instant.parse("2026-07-01T15:00:00Z").toEpochMilli()
        val afternoonHours = mildHours(base = earlyAfternoon).at(1) { it.copy(temperatureCelsius = 36.0) }
        val afterWindowHours = mildHours(base = afternoonEnd).at(1) { it.copy(temperatureCelsius = 36.0) }

        assertTrue(
            evaluate(
                forecast(afternoonHours),
                nowMillis = earlyAfternoon,
                quietStartMinutes = 13 * 60,
                quietEndMinutes = 15 * 60
            ).isEmpty()
        )
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.HEAT, 36.0, afternoonEnd + hourMs)),
            evaluate(
                forecast(afterWindowHours),
                nowMillis = afternoonEnd,
                quietStartMinutes = 13 * 60,
                quietEndMinutes = 15 * 60
            )
        )

        // Custom overnight quiet hours 23:00..05:00: muted at 04:30, allowed at 05:00
        val preDawn = Instant.parse("2026-07-02T04:30:00Z").toEpochMilli()
        val dawn = Instant.parse("2026-07-02T05:00:00Z").toEpochMilli()
        val preDawnHours = mildHours(base = preDawn).at(1) { it.copy(precipitationProbability = 70) }
        val dawnHours = mildHours(base = dawn).at(1) { it.copy(precipitationProbability = 70) }

        assertTrue(
            evaluate(
                forecast(preDawnHours),
                nowMillis = preDawn,
                quietStartMinutes = 23 * 60,
                quietEndMinutes = 5 * 60
            ).isEmpty()
        )
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.RAIN_SOON, 70.0, dawn + hourMs)),
            evaluate(
                forecast(dawnHours),
                nowMillis = dawn,
                quietStartMinutes = 23 * 60,
                quietEndMinutes = 5 * 60
            )
        )

        // start == end disables the quiet window even when quietHoursEnabled is true
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.RAIN_SOON, 70.0, preDawn + hourMs)),
            evaluate(
                forecast(preDawnHours),
                nowMillis = preDawn,
                quietHoursEnabled = true,
                quietStartMinutes = 22 * 60,
                quietEndMinutes = 22 * 60
            )
        )
    }
}
