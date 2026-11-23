package com.savsir.skylayer

import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.engine.ThermalMonitor
import com.savsir.skylayer.engine.canvas.EffectCycleTracker
import com.savsir.skylayer.engine.canvas.RenderPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderPolicyTest {

    @Test
    fun `frame intervals are capped at 30 fps for precipitation and slower for calm skies`() {
        val precip = listOf(
            WeatherEffectType.DRIZZLE, WeatherEffectType.RAIN, WeatherEffectType.HEAVY_RAIN,
            WeatherEffectType.THUNDERSTORM, WeatherEffectType.SNOW, WeatherEffectType.SLEET,
            WeatherEffectType.HAIL
        )
        precip.forEach {
            assertEquals(33L, RenderPolicy.frameIntervalMs(it, lowPower = false, thermalLevel = 0))
            assertEquals(50L, RenderPolicy.frameIntervalMs(it, lowPower = true, thermalLevel = 0))
        }
        listOf(WeatherEffectType.PARTLY_CLOUDY, WeatherEffectType.CLOUDY, WeatherEffectType.FOG).forEach {
            assertEquals(50L, RenderPolicy.frameIntervalMs(it, false, 0))
            assertEquals(66L, RenderPolicy.frameIntervalMs(it, true, 0))
        }
        listOf(WeatherEffectType.CLEAR_DAY, WeatherEffectType.CLEAR_NIGHT).forEach {
            assertEquals(80L, RenderPolicy.frameIntervalMs(it, false, 0))
            assertEquals(100L, RenderPolicy.frameIntervalMs(it, true, 0))
        }
    }

    @Test
    fun `moderate thermal slows frames and severe thermal effectively pauses`() {
        val normal = RenderPolicy.frameIntervalMs(WeatherEffectType.RAIN, false, 0)
        val light = RenderPolicy.frameIntervalMs(WeatherEffectType.RAIN, false, 1)
        val moderate = RenderPolicy.frameIntervalMs(WeatherEffectType.RAIN, false, 2)
        val severe = RenderPolicy.frameIntervalMs(WeatherEffectType.RAIN, false, 3)
        assertEquals(normal, light)
        assertTrue(moderate > normal)
        assertEquals(49L, moderate)
        assertEquals(500L, severe)
    }

    @Test
    fun `smooth precipitation runs at 60 fps only while cool and not in battery saver`() {
        val rain = WeatherEffectType.RAIN
        assertEquals(16L, RenderPolicy.frameIntervalMs(rain, false, 0, smoothPrecipitation = true))
        assertEquals(33L, RenderPolicy.frameIntervalMs(rain, false, 1, smoothPrecipitation = true))
        assertEquals(49L, RenderPolicy.frameIntervalMs(rain, false, 2, smoothPrecipitation = true))
        assertEquals(500L, RenderPolicy.frameIntervalMs(rain, false, 3, smoothPrecipitation = true))
        assertEquals(50L, RenderPolicy.frameIntervalMs(rain, true, 0, smoothPrecipitation = true))
        // Calm skies never use the smooth mode
        assertEquals(50L, RenderPolicy.frameIntervalMs(WeatherEffectType.CLOUDY, false, 0, smoothPrecipitation = true))
        assertEquals(80L, RenderPolicy.frameIntervalMs(WeatherEffectType.CLEAR_DAY, false, 0, smoothPrecipitation = true))
    }

    @Test
    fun `frame rate hint only votes for 30 and 60 fps`() {
        assertEquals(60f, RenderPolicy.frameRateHint(16L), 0f)
        assertEquals(30f, RenderPolicy.frameRateHint(33L), 0f)
        assertEquals(0f, RenderPolicy.frameRateHint(49L), 0f)
        assertEquals(0f, RenderPolicy.frameRateHint(500L), 0f)
    }

    @Test
    fun `particle scale shrinks with battery saver and thermal pressure`() {
        assertEquals(0.80f, RenderPolicy.particleScale(false, 0), 0.0001f)
        assertEquals(0.65f, RenderPolicy.particleScale(true, 0), 0.0001f)
        assertEquals(0.70f, RenderPolicy.particleScale(false, 1), 0.0001f)
        assertEquals(0.65f, RenderPolicy.particleScale(true, 1), 0.0001f)
        assertEquals(0.60f, RenderPolicy.particleScale(false, 2), 0.0001f)
        assertEquals(0.60f, RenderPolicy.particleScale(true, 3), 0.0001f)
    }

    @Test
    fun `offline bakes use the full particle budget only while cool`() {
        assertEquals(1.0f, RenderPolicy.particleScale(false, 0, offline = true), 0.0001f)
        assertEquals(0.65f, RenderPolicy.particleScale(true, 0, offline = true), 0.0001f)
        assertEquals(0.70f, RenderPolicy.particleScale(false, 1, offline = true), 0.0001f)
        assertEquals(0.60f, RenderPolicy.particleScale(false, 2, offline = true), 0.0001f)
    }

    @Test
    fun `thermal status maps to coarse level`() {
        assertEquals(0, ThermalMonitor.levelForStatus(0)) // NONE
        assertEquals(1, ThermalMonitor.levelForStatus(1)) // LIGHT
        assertEquals(2, ThermalMonitor.levelForStatus(2)) // MODERATE
        assertEquals(3, ThermalMonitor.levelForStatus(3)) // SEVERE
        assertEquals(3, ThermalMonitor.levelForStatus(5)) // EMERGENCY
    }
}

class EffectCycleTrackerTest {

    private class FakeClock(var nowNs: Long = 10_000_000_000L) {
        fun advanceMs(ms: Long) { nowNs += ms * 1_000_000L }
    }

    @Test
    fun `near simultaneous restart requests merge into one running cycle`() {
        val clock = FakeClock()
        val tracker = EffectCycleTracker(clockNs = { clock.nowNs })
        val startGeneration = tracker.generation
        val startNs = tracker.cycleStartNs

        clock.advanceMs(300)
        assertFalse(tracker.restart())
        assertEquals(startGeneration, tracker.generation)
        assertEquals(startNs, tracker.cycleStartNs)
    }

    @Test
    fun `restart after debounce window starts a fresh cycle`() {
        val clock = FakeClock()
        val tracker = EffectCycleTracker(clockNs = { clock.nowNs })
        val startGeneration = tracker.generation

        clock.advanceMs(2_000)
        assertTrue(tracker.restart())
        assertEquals(startGeneration + 1, tracker.generation)
        assertEquals(clock.nowNs, tracker.cycleStartNs)
    }

    @Test
    fun `restart right after stop is never debounced`() {
        val clock = FakeClock()
        val tracker = EffectCycleTracker(clockNs = { clock.nowNs })
        tracker.stop()
        assertTrue(tracker.isStopped)

        clock.advanceMs(100)
        assertTrue(tracker.restart())
        assertFalse(tracker.isStopped)
    }
}
