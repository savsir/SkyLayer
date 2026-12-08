package com.savsir.skylayer

import com.savsir.skylayer.domain.model.DaylightPhase
import com.savsir.skylayer.domain.model.EffectSourceMode
import com.savsir.skylayer.domain.model.MoonPhase
import com.savsir.skylayer.domain.model.PreviewDaylightMode
import com.savsir.skylayer.domain.model.SkyCalendar
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.domain.model.SkyMoment
import com.savsir.skylayer.domain.model.SkyPalette
import com.savsir.skylayer.domain.model.SunPosition
import com.savsir.skylayer.domain.model.WallpaperConfig
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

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
    fun `sky moments run through the whole day and agree with day and night`() {
        val w = weather()
        assertEquals(SkyMoment.DAWN, w.skyMomentAt(sunrise - 60 * minute))
        assertEquals(SkyMoment.BLUE_HOUR, w.skyMomentAt(sunrise - 20 * minute))
        assertEquals(SkyMoment.SUNRISE, w.skyMomentAt(sunrise + 30 * minute))
        assertEquals(SkyMoment.MORNING, w.skyMomentAt(sunrise + 3 * hour))
        assertEquals(SkyMoment.NOON, w.skyMomentAt(sunrise + 8 * hour))
        assertEquals(SkyMoment.AFTERNOON, w.skyMomentAt(sunset - 3 * hour))
        assertEquals(SkyMoment.GOLDEN_HOUR, w.skyMomentAt(sunset - 40 * minute))
        assertEquals(SkyMoment.SUNSET, w.skyMomentAt(sunset - 10 * minute))
        assertEquals(SkyMoment.DUSK, w.skyMomentAt(sunset + 20 * minute))
        assertEquals(SkyMoment.NIGHT, w.skyMomentAt(sunset + 2 * hour))
        // Also on very short and very long days: every change is announced, none is skipped
        for (span in listOf(hour, 8 * hour, 16 * hour, 23 * hour, 24 * hour)) {
            val day = w.copy(sunsetEpochMillis = sunrise + span)
            var t = sunrise
            while (t < sunrise + 24 * hour) {
                val next = day.nextSkyMomentChangeAt(t)!!
                assertTrue(next > t)
                assertEquals(day.skyMomentAt(t), day.skyMomentAt(next - 1))
                assertEquals(day.isDaylightAt(t), day.skyMomentAt(t).isDay)
                t = next
            }
        }
        assertNull(WeatherState().nextSkyMomentChangeAt(sunrise))
        assertEquals(SkyMoment.NIGHT, WeatherState(isDaylight = false).skyMomentAt(sunrise))
    }

    @Test
    fun `the sky shows the sun's colors only when it is open`() {
        assertEquals(SkyPalette.SUNSET, SkyPalette.of(SkyMoment.SUNSET, WeatherEffectType.PARTLY_CLOUDY))
        assertEquals(SkyPalette.OVERCAST_DAY, SkyPalette.of(SkyMoment.SUNSET, WeatherEffectType.RAIN))
        assertEquals(SkyPalette.OVERCAST_TWILIGHT, SkyPalette.of(SkyMoment.DUSK, WeatherEffectType.SNOW))
        assertEquals(SkyPalette.STORM_NIGHT, SkyPalette.of(SkyMoment.DAWN, WeatherEffectType.THUNDERSTORM))
    }

    @Test
    fun `the sky palette is only set with the sky background and follows the studio preview`() {
        val photo = SkyLayerSnapshot(weather = weather(), clockOverrideMillis = sunset - 10 * minute)
        assertNull(photo.activeSkyPalette)
        assertNull(photo.studioPreviewSkyPalette)
        val sky = photo.copy(config = WallpaperConfig(wallpaperPath = "photo.jpg", skyBackground = true))
        assertFalse(sky.config.showsPhoto)
        assertEquals(SkyPalette.SUNSET, sky.activeSkyPalette)
        val forcedNight = sky.copy(
            config = sky.config.copy(
                sourceMode = EffectSourceMode.PREVIEW,
                previewEffectType = WeatherEffectType.PARTLY_CLOUDY,
                previewDaylightMode = PreviewDaylightMode.NIGHT
            )
        )
        assertEquals(SkyPalette.NIGHT, forcedNight.studioPreviewSkyPalette)
        // The wallpaper itself never follows the preview
        assertEquals(SkyPalette.SUNSET, forcedNight.activeSkyPalette)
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
    fun `the sun moves through three slots and mirrors in the south`() {
        val w = weather().copy(latitude = 41.0)
        assertEquals(SunPosition.MORNING, w.sunPositionAt(sunrise + 2 * hour).slot)
        assertEquals(SunPosition.MIDDAY, w.sunPositionAt(sunrise + 8 * hour).slot)
        assertEquals(SunPosition.AFTERNOON, w.sunPositionAt(sunset - 2 * hour).slot)
        assertTrue(w.sunPositionAt(sunrise + 2 * hour).onLeft)
        assertFalse(w.sunPositionAt(sunset - 2 * hour).onLeft)
        val south = w.copy(latitude = -34.0)
        assertFalse(south.sunPositionAt(sunrise + 2 * hour).onLeft)
        assertTrue(south.sunPositionAt(sunset - 2 * hour).onLeft)
        // The slots change at a third and two thirds of the day; none at night
        val third = 16 * hour / 3
        assertEquals(sunrise + third, w.nextSunSlotChangeAt(sunrise + hour))
        assertEquals(sunrise + 2 * third, w.nextSunSlotChangeAt(sunrise + third + hour))
        assertNull(w.nextSunSlotChangeAt(sunset - hour))
        assertNull(w.nextSunSlotChangeAt(sunset + 2 * hour))
    }

    @Test
    fun `untilNextSlot never returns 0L when daylightSpan is not divisible by 3`() {
        for (span in listOf(10L, 11L, 100L, 101L)) {
            for (elapsed in 0L until span) {
                val delta = SunPosition.untilNextSlot(elapsed, span) ?: continue
                assertTrue("delta must be positive for elapsed=$elapsed span=$span", delta > 0L)
                val currentSlot = SunPosition.slotFor(elapsed, span)
                assertEquals(currentSlot, SunPosition.slotFor(elapsed + delta - 1, span))
                assertNotEquals(currentSlot, SunPosition.slotFor(elapsed + delta, span))
            }
        }

        for (span in listOf(10 * hour + 1L, 10 * hour + 2L)) {
            assertTrue(span % 3L != 0L)
            var elapsed = 0L
            var transitions = 0
            while (true) {
                val delta = SunPosition.untilNextSlot(elapsed, span) ?: break
                assertTrue("delta must be positive for elapsed=$elapsed span=$span", delta > 0L)
                val currentSlot = SunPosition.slotFor(elapsed, span)
                assertEquals(currentSlot, SunPosition.slotFor(elapsed + delta - 1, span))
                assertNotEquals(currentSlot, SunPosition.slotFor(elapsed + delta, span))
                elapsed += delta
                transitions++
            }
            assertEquals(2, transitions)
        }
    }

    @Test
    fun `meteor showers on their nights only`() {
        val zone = ZoneId.of("Europe/Istanbul")
        fun at(iso: String) = java.time.LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli()
        // Perseids: the nights of 11-14 August evening; the morning after belongs to that night
        assertTrue(SkyCalendar.isMeteorShowerNight(at("2026-08-12T23:30"), zone))
        assertTrue(SkyCalendar.isMeteorShowerNight(at("2026-08-13T03:00"), zone))
        assertTrue(SkyCalendar.isMeteorShowerNight(at("2026-08-11T22:00"), zone))
        assertFalse(SkyCalendar.isMeteorShowerNight(at("2026-08-16T22:00"), zone))
        // Quadrantids just after New Year, but not New Year's Eve
        assertTrue(SkyCalendar.isMeteorShowerNight(at("2027-01-02T23:00"), zone))
        assertFalse(SkyCalendar.isMeteorShowerNight(at("2026-12-31T23:00"), zone))
        assertFalse(SkyCalendar.isMeteorShowerNight(at("2026-07-01T23:00"), zone))
        // The night changes at the next local noon
        assertEquals(at("2026-08-13T12:00"), SkyCalendar.nextNightChangeAt(at("2026-08-13T03:00"), zone))
    }

    @Test
    fun `the moon turns red only during totality`() {
        val mid = Instant.parse("2028-12-31T16:52:00Z").toEpochMilli()
        assertTrue(SkyCalendar.isTotalLunarEclipseAt(mid))
        assertTrue(SkyCalendar.isTotalLunarEclipseAt(mid + 20 * minute))
        assertFalse(SkyCalendar.isTotalLunarEclipseAt(mid + 2 * hour))
        val before = mid - 3 * hour
        assertEquals(mid - 30 * minute, SkyCalendar.nextEclipseChangeAt(before))
        // Total eclipses happen at full moon; the mean phase must agree
        assertEquals(4, MoonPhase.at(mid, 41.0).index)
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
