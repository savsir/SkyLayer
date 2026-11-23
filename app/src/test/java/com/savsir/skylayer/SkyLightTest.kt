package com.savsir.skylayer

import com.savsir.skylayer.domain.model.DaylightPhase
import com.savsir.skylayer.domain.model.MoonPhase
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SkyLightTest {

    private val minute = 60_000L
    private val hour = 60 * minute
    private val sunrise = Instant.parse("2026-06-21T03:30:00Z").toEpochMilli()
    private val sunset = sunrise + 16 * hour

    private fun weather(effect: WeatherEffectType = WeatherEffectType.CLEAR_DAY) = WeatherState(
        effectType = effect,
        sunriseEpochMillis = sunrise,
        sunsetEpochMillis = sunset,
        updatedAtMillis = 1L
    )

    @Test
    fun `phases follow sunrise and sunset`() {
        val w = weather()
        assertEquals(DaylightPhase.TWILIGHT, w.daylightPhaseAt(sunrise - 20 * minute))
        assertEquals(DaylightPhase.GOLDEN, w.daylightPhaseAt(sunrise + 30 * minute))
        assertEquals(DaylightPhase.DAY, w.daylightPhaseAt(sunrise + 5 * hour))
        assertEquals(DaylightPhase.GOLDEN, w.daylightPhaseAt(sunset - 30 * minute))
        assertEquals(DaylightPhase.TWILIGHT, w.daylightPhaseAt(sunset + 20 * minute))
        assertEquals(DaylightPhase.NIGHT, w.daylightPhaseAt(sunset + 2 * hour))
        // Day/night of the phase always agrees with isDaylightAt
        for (offset in -2L..26L) {
            val t = sunrise + offset * hour + 7 * minute
            assertEquals(w.isDaylightAt(t), w.daylightPhaseAt(t).isDay)
        }
    }

    @Test
    fun `the studio clock override moves the light and day night`() {
        val atNoon = SkyLayerSnapshot(weather = weather(), clockOverrideMillis = sunrise + 8 * hour)
        assertEquals(DaylightPhase.DAY, atNoon.activeDaylightPhase)
        assertTrue(atNoon.activeIsDaylight)
        val atDusk = atNoon.copy(clockOverrideMillis = sunset + 20 * minute)
        assertEquals(DaylightPhase.TWILIGHT, atDusk.activeDaylightPhase)
        assertEquals(WeatherEffectType.CLEAR_NIGHT, atDusk.activeEffectType)
        assertTrue(atDusk.activeMoonPhase != null)
        assertEquals(DaylightPhase.GOLDEN, atNoon.copy(clockOverrideMillis = sunset - 30 * minute).activeDaylightPhase)
    }

    @Test
    fun `next light change lands on the phase boundaries`() {
        val w = weather()
        assertEquals(sunrise + hour, w.nextLightChangeAt(sunrise + 10 * minute))
        assertEquals(sunset - hour, w.nextLightChangeAt(sunrise + 2 * hour))
        assertEquals(sunset, w.nextLightChangeAt(sunset - 10 * minute))
        assertEquals(sunset + 40 * minute, w.nextLightChangeAt(sunset + minute))
        assertEquals(sunrise + 24 * hour - 40 * minute, w.nextLightChangeAt(sunset + 2 * hour))
        assertNull(WeatherState().nextLightChangeAt(sunrise))
    }

    @Test
    fun `short days shorten the golden hours instead of overlapping them`() {
        val winter = WeatherState(sunriseEpochMillis = sunrise, sunsetEpochMillis = sunrise + 2 * hour)
        // Golden is a quarter of the day (30 min) on each end, leaving one hour of plain day
        assertEquals(DaylightPhase.GOLDEN, winter.daylightPhaseAt(sunrise + 20 * minute))
        assertEquals(DaylightPhase.DAY, winter.daylightPhaseAt(sunrise + hour))
        assertEquals(DaylightPhase.GOLDEN, winter.daylightPhaseAt(sunrise + 100 * minute))
    }

    @Test
    fun `golden light only under a clear or partly cloudy sky`() {
        assertEquals(DaylightPhase.GOLDEN, DaylightPhase.GOLDEN.under(WeatherEffectType.CLEAR_DAY))
        assertEquals(DaylightPhase.GOLDEN, DaylightPhase.GOLDEN.under(WeatherEffectType.PARTLY_CLOUDY))
        assertEquals(DaylightPhase.DAY, DaylightPhase.GOLDEN.under(WeatherEffectType.CLOUDY))
        assertEquals(DaylightPhase.DAY, DaylightPhase.GOLDEN.under(WeatherEffectType.RAIN))
        // Twilight and night darken every sky
        assertEquals(DaylightPhase.TWILIGHT, DaylightPhase.TWILIGHT.under(WeatherEffectType.RAIN))
        assertEquals(DaylightPhase.NIGHT, DaylightPhase.NIGHT.under(WeatherEffectType.SNOW))
    }

    @Test
    fun `moon phase matches known lunar dates`() {
        // New moon 2024-01-11 11:57 UTC, full moon 2024-01-25 17:54 UTC, first quarter 2024-01-18
        assertEquals(0, MoonPhase.at(Instant.parse("2024-01-11T12:00:00Z").toEpochMilli(), 41.0).index)
        assertEquals(2, MoonPhase.at(Instant.parse("2024-01-18T03:53:00Z").toEpochMilli(), 41.0).index)
        assertEquals(4, MoonPhase.at(Instant.parse("2024-01-25T18:00:00Z").toEpochMilli(), 41.0).index)
        assertEquals(1f, MoonPhase(4, southern = false).illumination, 0.001f)
        assertEquals(0f, MoonPhase(0, southern = false).illumination, 0.001f)
        assertTrue(MoonPhase.at(0L, -33.9).southern)
    }

    @Test
    fun `moon phase changes exactly at its next change time`() {
        var t = Instant.parse("2026-11-23T00:00:00Z").toEpochMilli()
        repeat(10) {
            val next = MoonPhase.nextChangeAt(t)
            val gapDays = (next - t) / 86_400_000.0
            assertTrue(gapDays in 0.0..3.8)
            assertEquals(MoonPhase.at(t, 0.0), MoonPhase.at(next - 60_000L, 0.0))
            assertNotEquals(MoonPhase.at(t, 0.0).index, MoonPhase.at(next + 60_000L, 0.0).index)
            t = next + 60_000L
        }
    }

    @Test
    fun `moon only matters to skies that show it`() {
        val night = WeatherState(effectType = WeatherEffectType.CLEAR_NIGHT, isDaylight = false)
        assertTrue(SkyLayerSnapshot(weather = night).activeMoonPhase != null)
        val rainyNight = night.copy(effectType = WeatherEffectType.RAIN)
        assertNull(SkyLayerSnapshot(weather = rainyNight).activeMoonPhase)
        val day = WeatherState(effectType = WeatherEffectType.CLEAR_DAY, isDaylight = true)
        assertNull(SkyLayerSnapshot(weather = day).activeMoonPhase)
    }
}
