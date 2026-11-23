package com.savsir.skylayer

import com.savsir.skylayer.domain.model.EffectLevels
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherLevels
import com.savsir.skylayer.engine.canvas.CloudBitmapBaker
import com.savsir.skylayer.engine.canvas.CloudTone
import com.savsir.skylayer.engine.canvas.CssWeatherOverlayRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CssWeatherOverlayTest {

    @Test
    fun `every weather effect type maps to expected clean css overlay profile`() {
        val clearDay = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.CLEAR_DAY,
            isDaylight = true,
            intensity = 0.72f,
            levels = EffectLevels(wind = WeatherLevels.windLevel(10.0))
        )
        assertTrue(clearDay.showSun)
        assertTrue(clearDay.includeLensHalos)
        assertFalse(clearDay.showMoonAndStars)
        assertEquals(0, clearDay.rainCount)

        val clearNight = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.CLEAR_NIGHT,
            isDaylight = false,
            intensity = 0.72f,
            levels = EffectLevels(wind = WeatherLevels.windLevel(10.0))
        )
        assertFalse(clearNight.showSun)
        assertTrue(clearNight.showMoonAndStars)
        assertTrue(clearNight.cloudLayers.isEmpty())
        assertTrue(clearNight.showShootingStars)

        val partlyDay = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.PARTLY_CLOUDY,
            isDaylight = true,
            intensity = 0.72f,
            levels = EffectLevels(wind = WeatherLevels.windLevel(10.0))
        )
        assertTrue(partlyDay.showSun)
        assertEquals(2, partlyDay.cloudLayers.size)

        val cloudy = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.CLOUDY,
            isDaylight = true,
            intensity = 0.72f,
            levels = EffectLevels(wind = WeatherLevels.windLevel(10.0))
        )
        assertEquals(3, cloudy.cloudLayers.size)
        assertEquals(CloudTone.HEAVY, cloudy.cloudLayers.first().tone)

        val fog = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.FOG,
            isDaylight = true,
            intensity = 0.8f,
            levels = EffectLevels(wind = WeatherLevels.windLevel(5.0))
        )
        assertTrue(fog.fogBandCount in 3..4)
        assertTrue(fog.cloudLayers.isEmpty())

        val drizzle = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.DRIZZLE,
            isDaylight = true,
            intensity = 0.72f,
            levels = EffectLevels(wind = WeatherLevels.windLevel(12.0))
        )
        val rain = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.RAIN,
            isDaylight = true,
            intensity = 0.72f,
            levels = EffectLevels(wind = WeatherLevels.windLevel(12.0))
        )
        val heavyRain = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.HEAVY_RAIN,
            isDaylight = true,
            intensity = 0.72f,
            levels = EffectLevels(wind = WeatherLevels.windLevel(12.0))
        )
        assertTrue(drizzle.rainCount in 60..110)
        assertTrue(rain.rainCount > drizzle.rainCount)
        assertTrue(heavyRain.rainCount > rain.rainCount)
        assertTrue(heavyRain.rainCount <= CssWeatherOverlayRenderer.MAX_RAIN_DROPS)

        val storm = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.THUNDERSTORM,
            isDaylight = false,
            intensity = 0.8f,
            levels = EffectLevels(wind = WeatherLevels.windLevel(35.0))
        )
        assertTrue(storm.showLightning)
        assertTrue(storm.rainCount in 280..CssWeatherOverlayRenderer.MAX_RAIN_DROPS)
        // Stronger wind tilts the storm's rain more than the light breeze of the rain profile
        assertTrue(abs(storm.rainSlantDeg) > abs(rain.rainSlantDeg))
        assertTrue(abs(storm.rainSlantDeg) <= 14f)

        val snow = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.SNOW,
            isDaylight = true,
            intensity = 0.75f,
            levels = EffectLevels(wind = WeatherLevels.windLevel(8.0))
        )
        assertTrue(snow.snowCount in 90..CssWeatherOverlayRenderer.MAX_SNOW_FLAKES)
        assertTrue(abs(snow.snowWindFrac) in 0f..0.30f)
        assertEquals(2, snow.cloudLayers.size)
        // Snowflakes land on the glass and melt; rain has none
        assertTrue(snow.glassFlakeCount in 1..CssWeatherOverlayRenderer.MAX_GLASS_DROPS)
        assertEquals(0, rain.glassFlakeCount)

        // Sleet draws rain and snow together, each sparser than on its own
        val sleet = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.SLEET,
            isDaylight = true,
            intensity = 0.72f,
            levels = EffectLevels(wind = WeatherLevels.windLevel(12.0))
        )
        assertTrue(sleet.rainCount in 1 until rain.rainCount)
        assertTrue(sleet.snowCount in 1 until snow.snowCount)
        assertTrue(sleet.glassDropCount > 0)
        assertFalse(sleet.showLightning)

        // Hail: a storm with bouncing pellets and less rain than a plain storm
        val hail = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.HAIL,
            isDaylight = true,
            intensity = 0.8f,
            levels = EffectLevels(wind = WeatherLevels.windLevel(35.0))
        )
        assertTrue(hail.showLightning)
        assertTrue(hail.hailCount in 1..CssWeatherOverlayRenderer.MAX_HAIL_STONES)
        assertTrue(hail.rainCount in 1 until storm.rainCount)
        assertEquals(0, storm.hailCount)

        // The hour after rain: a dry sky keeps a few drops drying on the glass, rain is unchanged
        val dryingSky = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.PARTLY_CLOUDY,
            isDaylight = true,
            intensity = 0.72f,
            levels = EffectLevels(afterRain = true)
        )
        assertTrue(dryingSky.glassDropCount in 1 until rain.glassDropCount)
        assertTrue(dryingSky.glassDropsDrying)
        assertEquals(0, partlyDay.glassDropCount)
        val rainAfterRain = CssWeatherOverlayRenderer.profileFor(
            effectType = WeatherEffectType.RAIN,
            isDaylight = true,
            intensity = 0.72f,
            levels = EffectLevels(wind = WeatherLevels.windLevel(12.0), afterRain = true)
        )
        assertEquals(rain.glassDropCount, rainAfterRain.glassDropCount)
        assertFalse(rainAfterRain.glassDropsDrying)
    }

    @Test
    fun `cloud baker noise and smoothstep stay normalized`() {
        for (i in 0..20) {
            val v = CloudBitmapBaker.fbm2d(i * 0.37f, i * 0.21f, seed = 43)
            assertTrue(v in 0f..1f)
        }
        assertEquals(0f, CloudBitmapBaker.smoothstep(0.2f, 0.8f, 0.1f), 0.0001f)
        assertEquals(1f, CloudBitmapBaker.smoothstep(0.2f, 0.8f, 0.9f), 0.0001f)
        assertEquals(0.5f, CloudBitmapBaker.smoothstep(0.2f, 0.8f, 0.5f), 0.0001f)
    }

    @Test
    fun `wallpaper transform clamps pan bounds and computes scaled translation`() {
        // Landscape photo (2000x1000) on 1000x2000 screen -> baseScale = 2.0 -> 4000x2000
        val params = CssWeatherOverlayRenderer.computeTransformParams(
            srcW = 2000,
            srcH = 1000,
            dstW = 1000,
            dstH = 2000,
            userScale = 1f,
            offsetXNorm = 10f, // way past right edge, should clamp to maxPanX = 1500px
            offsetYNorm = 10f  // vertical fits exactly, should clamp to 0px
        )
        assertEquals(2.0f, params.totalScale, 0.0001f)
        assertEquals(0f, params.translateX, 0.01f)
        assertEquals(0f, params.translateY, 0.01f)

        val (clampedX, clampedY) = CssWeatherOverlayRenderer.clampNormalizedOffsets(
            srcW = 2000,
            srcH = 1000,
            dstW = 1000,
            dstH = 2000,
            userScale = 1.5f,
            offsetXNorm = -5f,
            offsetYNorm = 5f
        )
        assertTrue(clampedX < 0f && clampedX >= -2.5f)
        assertTrue(clampedY > 0f && clampedY <= 0.5f)
    }
}
