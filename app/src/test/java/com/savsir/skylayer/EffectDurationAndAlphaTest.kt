package com.savsir.skylayer

import com.savsir.skylayer.domain.model.EffectDuration
import com.savsir.skylayer.domain.model.EffectSourceMode
import com.savsir.skylayer.domain.model.PreviewDaylightMode
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.domain.model.UserSettings
import com.savsir.skylayer.domain.model.WallpaperConfig
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherState
import com.savsir.skylayer.engine.canvas.CssWeatherOverlayRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectDurationAndAlphaTest {

    @Test
    fun `effect duration options are 5 and 10 seconds with 5 as default`() {
        assertEquals(listOf(5, 10), EffectDuration.entries.map { it.seconds })
        assertEquals(EffectDuration.FIVE_SECONDS, EffectDuration.DEFAULT)
        assertEquals(EffectDuration.FIVE_SECONDS, UserSettings().effectDuration)
    }

    @Test
    fun `stored duration maps to option and removed legacy values fall back to 5 seconds`() {
        assertEquals(EffectDuration.FIVE_SECONDS, EffectDuration.fromSeconds(5))
        assertEquals(EffectDuration.TEN_SECONDS, EffectDuration.fromSeconds(10))
        assertEquals(EffectDuration.FIVE_SECONDS, EffectDuration.fromSeconds(15))
        assertEquals(EffectDuration.FIVE_SECONDS, EffectDuration.fromSeconds(20))
        assertEquals(EffectDuration.FIVE_SECONDS, EffectDuration.fromSeconds(30))
        assertEquals(EffectDuration.FIVE_SECONDS, EffectDuration.fromSeconds(null))
    }

    @Test
    fun `effect alpha honors startup delay, css fade in, hold, and cubic bezier fade out`() {
        val delay = CssWeatherOverlayRenderer.FADE_START_DELAY_SECONDS
        val fadeIn = CssWeatherOverlayRenderer.FADE_IN_SECONDS
        val fadeOut = CssWeatherOverlayRenderer.FADE_OUT_SECONDS
        val duration = 10f

        assertEquals(0.50f, delay, 0.0001f)
        assertEquals(0.35f, fadeIn, 0.0001f)
        assertEquals(0.80f, fadeOut, 0.0001f)

        // Remains zero during startup delay
        assertEquals(0f, CssWeatherOverlayRenderer.computeEffectAlpha(0f, duration), 0.0001f)
        assertEquals(0f, CssWeatherOverlayRenderer.computeEffectAlpha(delay - 0.05f, duration), 0.0001f)

        // Smooth ease-out fade in over 0.35s
        val midFadeIn = CssWeatherOverlayRenderer.computeEffectAlpha(delay + fadeIn * 0.5f, duration)
        assertTrue(midFadeIn > 0.5f && midFadeIn < 1f)

        assertEquals(1f, CssWeatherOverlayRenderer.computeEffectAlpha(delay + fadeIn, duration), 0.0001f)
        assertEquals(1f, CssWeatherOverlayRenderer.computeEffectAlpha(delay + duration, duration), 0.0001f)

        // Smooth cubic-bezier(0.22, 1, 0.36, 1) fade out over 0.80s
        val midFadeOut = CssWeatherOverlayRenderer.computeEffectAlpha(delay + duration + fadeOut * 0.5f, duration)
        assertTrue(midFadeOut > 0f && midFadeOut < 1f)

        assertEquals(
            0f,
            CssWeatherOverlayRenderer.computeEffectAlpha(delay + duration + fadeOut, duration),
            0.0001f
        )
        assertEquals(
            0f,
            CssWeatherOverlayRenderer.computeEffectAlpha(delay + duration + 5f, duration),
            0.0001f
        )
    }

    @Test
    fun `live wallpaper always uses live weather while studio preview respects override`() {
        val snapshot = SkyLayerSnapshot(
            config = WallpaperConfig(
                sourceMode = EffectSourceMode.PREVIEW,
                previewEffectType = WeatherEffectType.CLEAR_NIGHT
            ),
            weather = WeatherState(
                effectType = WeatherEffectType.RAIN,
                isDaylight = true
            )
        )
        assertEquals(WeatherEffectType.RAIN, snapshot.activeEffectType)
        assertEquals(true, snapshot.activeIsDaylight)

        assertEquals(WeatherEffectType.CLEAR_NIGHT, snapshot.studioPreviewEffectType)
        assertEquals(false, snapshot.studioPreviewIsDaylight)
    }

    @Test
    fun `sunrise and sunset timestamps drive real-time daylight and clear sky transition`() {
        val sunrise = 1_700_028_000_000L // e.g. 07:00
        val sunset = sunrise + 10 * 3_600_000L // 17:00
        val state = WeatherState(
            effectType = WeatherEffectType.CLEAR_DAY,
            isDaylight = true,
            sunriseEpochMillis = sunrise,
            sunsetEpochMillis = sunset
        )

        // During daylight hours
        assertTrue(state.isDaylightAt(sunrise + 3 * 3_600_000L))
        assertEquals(WeatherEffectType.CLEAR_DAY, state.resolveEffectType(sunrise + 3 * 3_600_000L))

        // After sunset without waiting for a new API sync
        assertFalse(state.isDaylightAt(sunset + 30 * 60_000L))
        assertEquals(WeatherEffectType.CLEAR_NIGHT, state.resolveEffectType(sunset + 30 * 60_000L))

        // Next day after sunrise wraps cleanly
        val nextDayNoon = sunrise + 24 * 3_600_000L + 5 * 3_600_000L
        assertTrue(state.isDaylightAt(nextDayNoon))
        assertEquals(WeatherEffectType.CLEAR_DAY, state.resolveEffectType(nextDayNoon))
    }

    @Test
    fun `preview daylight mode overrides day or night across any effect condition`() {
        val rainAtNight = SkyLayerSnapshot(
            config = WallpaperConfig(
                sourceMode = EffectSourceMode.PREVIEW,
                previewEffectType = WeatherEffectType.RAIN,
                previewDaylightMode = PreviewDaylightMode.NIGHT
            ),
            weather = WeatherState(effectType = WeatherEffectType.CLEAR_DAY, isDaylight = true)
        )
        assertEquals(WeatherEffectType.RAIN, rainAtNight.studioPreviewEffectType)
        assertFalse(rainAtNight.studioPreviewIsDaylight)

        val clearForcedDay = SkyLayerSnapshot(
            config = WallpaperConfig(
                sourceMode = EffectSourceMode.PREVIEW,
                previewEffectType = WeatherEffectType.CLEAR_NIGHT,
                previewDaylightMode = PreviewDaylightMode.DAY
            ),
            weather = WeatherState(effectType = WeatherEffectType.CLEAR_NIGHT, isDaylight = false)
        )
        assertEquals(WeatherEffectType.CLEAR_DAY, clearForcedDay.studioPreviewEffectType)
        assertTrue(clearForcedDay.studioPreviewIsDaylight)
    }
}
