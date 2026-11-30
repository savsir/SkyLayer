package com.savsir.skylayer

import com.savsir.skylayer.domain.model.DailyForecast
import com.savsir.skylayer.domain.model.DailySummary
import com.savsir.skylayer.domain.model.HourlyForecast
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherForecast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class DailySummaryTest {

    private val hourMs = 3_600_000L
    private val midnight = Instant.parse("2026-07-01T00:00:00Z").toEpochMilli()
    private val morning = midnight + 7 * hourMs

    private fun forecast(rainAtHour: Int? = null) = WeatherForecast(
        hourly = (0 until 48).map { h ->
            HourlyForecast(
                timeMillis = midnight + h * hourMs,
                temperatureCelsius = 20.0,
                effectType = WeatherEffectType.CLEAR_DAY,
                precipitationProbability = if (h == rainAtHour) 70 else 10
            )
        },
        daily = listOf(
            DailyForecast(
                startMillis = midnight,
                maxCelsius = 27.0,
                minCelsius = 15.0,
                effectType = WeatherEffectType.PARTLY_CLOUDY,
                precipitationProbabilityMax = 70
            ),
            DailyForecast(startMillis = midnight + 24 * hourMs, maxCelsius = 22.0, minCelsius = 12.0)
        )
    )

    @Test
    fun `summarises the day now is in`() {
        val summary = DailySummary.of(forecast(), morning)!!
        assertEquals(27.0, summary.maxCelsius, 0.0)
        assertEquals(15.0, summary.minCelsius, 0.0)
        assertEquals(WeatherEffectType.PARTLY_CLOUDY, summary.effectType)
        assertNull(summary.rainFromMillis)
    }

    @Test
    fun `names the first likely shower still ahead today`() {
        val summary = DailySummary.of(forecast(rainAtHour = 15), morning)!!
        assertEquals(midnight + 15 * hourMs, summary.rainFromMillis)
    }

    @Test
    fun `ignores showers already past or tomorrow`() {
        assertNull(DailySummary.of(forecast(rainAtHour = 5), morning)!!.rainFromMillis)
        assertNull(DailySummary.of(forecast(rainAtHour = 30), morning)!!.rainFromMillis)
    }

    @Test
    fun `no summary without today in the forecast`() {
        assertNull(DailySummary.of(forecast(), midnight + 3 * 24 * hourMs))
    }

    @Test
    fun `next run is later today or else tomorrow`() {
        val zone: ZoneId = ZoneOffset.UTC
        val at730 = 7 * 60 + 30
        assertEquals(midnight + 7 * hourMs + 30 * 60_000L, DailySummary.nextRunMillis(morning, zone, at730))
        val after = midnight + 8 * hourMs
        assertEquals(
            midnight + 24 * hourMs + 7 * hourMs + 30 * 60_000L,
            DailySummary.nextRunMillis(after, zone, at730)
        )
    }
}
