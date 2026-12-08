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
import java.time.LocalDate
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

    @Test
    fun `spring-forward 23-hour DST day ends at next local midnight in daysFrom and DailySummary`() {
        val zone = ZoneId.of("America/New_York")
        val day0Start = LocalDate.of(2026, 3, 8).atStartOfDay(zone).toInstant().toEpochMilli()
        val day1Start = LocalDate.of(2026, 3, 9).atStartOfDay(zone).toInstant().toEpochMilli()
        val day2Start = LocalDate.of(2026, 3, 10).atStartOfDay(zone).toInstant().toEpochMilli()
        assertEquals(23 * hourMs, day1Start - day0Start)

        val forecast = WeatherForecast(
            hourly = listOf(
                HourlyForecast(
                    timeMillis = day1Start,
                    temperatureCelsius = 14.0,
                    effectType = WeatherEffectType.RAIN,
                    precipitationProbability = 80
                )
            ),
            daily = listOf(
                DailyForecast(startMillis = day0Start, maxCelsius = 18.0, minCelsius = 6.0),
                DailyForecast(startMillis = day1Start, maxCelsius = 21.0, minCelsius = 9.0),
                DailyForecast(startMillis = day2Start, maxCelsius = 22.0, minCelsius = 10.0)
            )
        )

        // During day0, the shower at day1Start (23h after day0Start) belongs to tomorrow, not today
        val duringDay0 = day0Start + 7 * hourMs
        val day0Summary = DailySummary.of(forecast, duringDay0)!!
        assertEquals(18.0, day0Summary.maxCelsius, 0.0)
        assertNull(day0Summary.rainFromMillis)

        // At day0Start + 23.5h we are already in day1 (00:30 local), so day0 is finished
        val earlyDay1 = day1Start + 30 * 60_000L
        assertEquals(listOf(day1Start, day2Start), forecast.daysFrom(earlyDay1, 2).map { it.startMillis })
        val day1Summary = DailySummary.of(forecast, earlyDay1)!!
        assertEquals(21.0, day1Summary.maxCelsius, 0.0)
        assertEquals(day1Start, day1Summary.rainFromMillis)
    }

    @Test
    fun `fall-back 25-hour DST day spans 25 hours in daysFrom and DailySummary`() {
        val zone = ZoneId.of("America/New_York")
        val day0Start = LocalDate.of(2026, 11, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val day1Start = LocalDate.of(2026, 11, 2).atStartOfDay(zone).toInstant().toEpochMilli()
        val day2Start = LocalDate.of(2026, 11, 3).atStartOfDay(zone).toInstant().toEpochMilli()
        assertEquals(25 * hourMs, day1Start - day0Start)

        val hour24 = day0Start + 24 * hourMs // 23:00 local time on the 25-hour day
        val forecast = WeatherForecast(
            hourly = listOf(
                HourlyForecast(
                    timeMillis = hour24,
                    temperatureCelsius = 11.0,
                    effectType = WeatherEffectType.RAIN,
                    precipitationProbability = 85
                )
            ),
            daily = listOf(
                DailyForecast(startMillis = day0Start, maxCelsius = 16.0, minCelsius = 5.0),
                DailyForecast(startMillis = day1Start, maxCelsius = 14.0, minCelsius = 4.0),
                DailyForecast(startMillis = day2Start, maxCelsius = 15.0, minCelsius = 6.0)
            )
        )

        // At 24.5h after day0Start (23:30 local), we are still inside day0
        val lateDay0 = day0Start + 24 * hourMs + 30 * 60_000L
        assertEquals(listOf(day0Start, day1Start), forecast.daysFrom(lateDay0, 2).map { it.startMillis })
        val day0Summary = DailySummary.of(forecast, lateDay0)!!
        assertEquals(16.0, day0Summary.maxCelsius, 0.0)
        assertEquals(hour24, day0Summary.rainFromMillis)
    }
}
