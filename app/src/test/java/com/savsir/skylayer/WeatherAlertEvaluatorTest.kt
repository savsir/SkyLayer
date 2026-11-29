package com.savsir.skylayer

import com.savsir.skylayer.domain.model.AirQuality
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
        nowMillis: Long = now
    ) = WeatherAlertEvaluator.evaluate(weather, forecast, enabled, lastSent, nowMillis)

    private val rainAtOne = mildHours().at(1) { it.copy(precipitationProbability = 60) }

    @Test
    fun `rain soon fires when dry and an hour ahead is 60 percent`() {
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.RAIN_SOON, 60, now + hourMs)),
            evaluate(forecast(rainAtOne))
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
            listOf(WeatherAlert(WeatherAlertType.RAIN_SOON, 60, now + hourMs)),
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
                WeatherAlert(WeatherAlertType.FROST, 0, now + 3 * hourMs),
                WeatherAlert(WeatherAlertType.HEAT, 35, now + 6 * hourMs),
                WeatherAlert(WeatherAlertType.HIGH_UV, 8, now + 6 * hourMs)
            ),
            evaluate(forecast(hours))
        )
    }

    @Test
    fun `poor air above eighty`() {
        assertTrue(evaluate(forecast(aqi = 80)).isEmpty())
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.POOR_AIR, 81, now)),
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
            listOf(WeatherAlert(WeatherAlertType.HEAT, 36, now + 4 * hourMs)),
            evaluate(hot, lastSent = mapOf(WeatherAlertType.HEAT to dayBefore))
        )
    }

    @Test
    fun `quiet hours use the forecast place offset`() {
        val evening = Instant.parse("2026-07-01T20:30:00Z").toEpochMilli()
        val hours = mildHours(base = evening).at(2) { it.copy(temperatureCelsius = 36.0) }

        // 23:30 at the forecast place
        assertTrue(
            evaluate(forecast(hours, utcOffsetSeconds = 3 * 3600), nowMillis = evening).isEmpty()
        )
        // 20:30 at the forecast place
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.HEAT, 36, evening + 2 * hourMs)),
            evaluate(forecast(hours, utcOffsetSeconds = 0), nowMillis = evening)
        )
    }

    @Test
    fun `disabled types are ignored`() {
        val hours = rainAtOne.at(5) { it.copy(temperatureCelsius = 36.0) }
        assertEquals(
            listOf(WeatherAlert(WeatherAlertType.HEAT, 36, now + 5 * hourMs)),
            evaluate(forecast(hours), enabled = setOf(WeatherAlertType.HEAT))
        )
    }
}
