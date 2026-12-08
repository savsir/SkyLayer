package com.savsir.skylayer

import com.savsir.skylayer.data.weather.WeatherCodeMapper
import com.savsir.skylayer.domain.model.SkyLayerSnapshot
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherLevels
import com.savsir.skylayer.domain.model.WeatherState
import com.savsir.skylayer.engine.video.EffectClipBaker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherLevelsTest {

    private fun synced(
        effect: WeatherEffectType,
        windKmh: Double,
        windFrom: Double? = 270.0,
        cloud: Int = 50,
        previous: WeatherState? = null
    ): WeatherState = WeatherLevels.settle(
        fresh = WeatherState(
            effectType = effect,
            windSpeedKmh = windKmh,
            windDirectionDegrees = windFrom,
            cloudCoverPercent = cloud,
            updatedAtMillis = 1L
        ),
        previous = previous
    )

    private fun keyOf(weather: WeatherState, nowMillis: Long = System.currentTimeMillis()): String =
        EffectClipBaker.clipKey(SkyLayerSnapshot(weather = weather), 1080, 2400, "build", nowMillis = nowMillis)

    @Test
    fun `wind levels follow the edges without a previous level`() {
        assertEquals(0, WeatherLevels.windLevel(4.0))
        assertEquals(1, WeatherLevels.windLevel(12.0))
        assertEquals(2, WeatherLevels.windLevel(25.0))
        assertEquals(3, WeatherLevels.windLevel(35.0))
        assertEquals(WeatherLevels.WIND_LEVEL_MAX, WeatherLevels.windLevel(80.0))
    }

    @Test
    fun `a value hovering around an edge keeps its level`() {
        // 20 km/h is the light/moderate edge; within the margin nothing moves
        assertEquals(1, WeatherLevels.windLevel(21.5, previous = 1))
        assertEquals(2, WeatherLevels.windLevel(18.5, previous = 2))
        // Past the margin it moves, and as far as needed
        assertEquals(2, WeatherLevels.windLevel(23.5, previous = 1))
        assertEquals(4, WeatherLevels.windLevel(60.0, previous = 0))
        assertEquals(0, WeatherLevels.windLevel(2.0, previous = 3))
        // Cloud cover uses the same rule
        assertEquals(1, WeatherLevels.cloudLevel(63, previous = 1))
        assertEquals(2, WeatherLevels.cloudLevel(67, previous = 1))
    }

    @Test
    fun `wind direction flips only with a clear sideways share`() {
        assertTrue(WeatherLevels.windBlowsRight(270.0)!!)
        assertFalse(WeatherLevels.windBlowsRight(90.0)!!)
        // Nearly due north: the sideways share flips sign but is too small to matter
        assertTrue(WeatherLevels.windBlowsRight(5.0, previous = true)!!)
        assertFalse(WeatherLevels.windBlowsRight(355.0, previous = false)!!)
        // A clear turn to an easterly wind does flip it
        assertEquals(false, WeatherLevels.windBlowsRight(120.0, previous = true))
        assertEquals(true, WeatherLevels.windBlowsRight(null, previous = true))
    }

    @Test
    fun `small changes between syncs reuse the baked clip`() {
        val first = synced(WeatherEffectType.RAIN, windKmh = 19.0)
        val second = synced(WeatherEffectType.RAIN, windKmh = 21.0, windFrom = 280.0, previous = first)
        val third = synced(WeatherEffectType.RAIN, windKmh = 18.0, windFrom = 260.0, previous = second)
        assertEquals(keyOf(first), keyOf(second))
        assertEquals(keyOf(second), keyOf(third))

        val stormy = synced(WeatherEffectType.RAIN, windKmh = 38.0, previous = third)
        assertNotEquals(keyOf(third), keyOf(stormy))
    }

    @Test
    fun `fields an effect does not draw never split its clips`() {
        val calmSun = synced(WeatherEffectType.CLEAR_DAY, windKmh = 3.0, cloud = 5)
        val windySun = synced(WeatherEffectType.CLEAR_DAY, windKmh = 50.0, windFrom = 90.0, cloud = 20)
        assertEquals(keyOf(calmSun), keyOf(windySun))

        // Cloud cover matters to a cloudy sky, not to rain
        val thinRain = synced(WeatherEffectType.RAIN, windKmh = 12.0, cloud = 40)
        val thickRain = synced(WeatherEffectType.RAIN, windKmh = 12.0, cloud = 100)
        assertEquals(keyOf(thinRain), keyOf(thickRain))
        val brokenSky = synced(WeatherEffectType.CLOUDY, windKmh = 12.0, cloud = 70)
        val overcast = synced(WeatherEffectType.CLOUDY, windKmh = 12.0, cloud = 100)
        assertNotEquals(keyOf(brokenSky), keyOf(overcast))

        // Calm rain falls straight down, so its direction does not matter either
        val calmFromWest = synced(WeatherEffectType.RAIN, windKmh = 4.0, windFrom = 270.0)
        val calmFromEast = synced(WeatherEffectType.RAIN, windKmh = 4.0, windFrom = 90.0)
        assertEquals(keyOf(calmFromWest), keyOf(calmFromEast))
    }

    private fun syncedAt(effect: WeatherEffectType, celsius: Double, previous: WeatherState? = null) =
        WeatherLevels.settle(
            fresh = WeatherState(effectType = effect, temperatureCelsius = celsius, updatedAtMillis = 1L),
            previous = previous
        )

    @Test
    fun `rain and snow near freezing become sleet and stay so around the threshold`() {
        assertEquals(WeatherEffectType.RAIN, syncedAt(WeatherEffectType.RAIN, 1.5).effectType)
        val sleet = syncedAt(WeatherEffectType.RAIN, 0.5)
        assertEquals(WeatherEffectType.SLEET, sleet.effectType)
        // 1.5 °C alone would be rain, but after sleet it sticks until above 2 °C
        val stillSleet = syncedAt(WeatherEffectType.RAIN, 1.5, previous = sleet)
        assertEquals(WeatherEffectType.SLEET, stillSleet.effectType)
        assertEquals(WeatherEffectType.RAIN, syncedAt(WeatherEffectType.RAIN, 2.5, previous = stillSleet).effectType)

        assertEquals(WeatherEffectType.SNOW, syncedAt(WeatherEffectType.SNOW, 2.5).effectType)
        val wetSnow = syncedAt(WeatherEffectType.SNOW, 3.5)
        assertEquals(WeatherEffectType.SLEET, wetSnow.effectType)
        assertEquals(WeatherEffectType.SLEET, syncedAt(WeatherEffectType.SNOW, 2.5, previous = wetSnow).effectType)
        assertEquals(WeatherEffectType.SNOW, syncedAt(WeatherEffectType.SNOW, 1.0, previous = wetSnow).effectType)

        // Heavy rain keeps its look even when cold
        assertEquals(WeatherEffectType.HEAVY_RAIN, syncedAt(WeatherEffectType.HEAVY_RAIN, 0.0).effectType)
    }

    private fun syncedEffect(effect: WeatherEffectType, at: Long, previous: WeatherState? = null) =
        WeatherLevels.settle(
            fresh = WeatherState(effectType = effect, temperatureCelsius = -2.0, updatedAtMillis = at),
            previous = previous
        )

    @Test
    fun `drops dry on the glass for an hour after the rain stopped`() {
        val start = 10_000_000L
        val raining = syncedEffect(WeatherEffectType.RAIN, start)
        assertEquals(null, raining.rainEndedAtMillis)
        val stopped = syncedEffect(WeatherEffectType.PARTLY_CLOUDY, start + 30 * 60_000L, previous = raining)
        val endedAt = start + 30 * 60_000L
        assertEquals(endedAt, stopped.rainEndedAtMillis)
        assertTrue(stopped.isAfterRainAt(endedAt + 10 * 60_000L))
        assertFalse(stopped.isAfterRainAt(endedAt + WeatherLevels.AFTER_RAIN_MS))
        assertEquals(endedAt + WeatherLevels.AFTER_RAIN_MS, stopped.afterRainEndsAt(endedAt))
        // A later dry sync keeps the time; snow stopping is not rain stopping
        val stillDry = syncedEffect(WeatherEffectType.CLEAR_DAY, endedAt + 20 * 60_000L, previous = stopped)
        assertEquals(endedAt, stillDry.rainEndedAtMillis)
        val afterSnow = syncedEffect(
            WeatherEffectType.CLOUDY,
            start + 30 * 60_000L,
            previous = syncedEffect(WeatherEffectType.SNOW, start)
        )
        assertEquals(null, afterSnow.rainEndedAtMillis)
        // After a long gap between syncs nothing says the rain just stopped
        val gapped = syncedEffect(WeatherEffectType.CLEAR_DAY, start + 5 * 3_600_000L, previous = raining)
        assertEquals(null, gapped.rainEndedAtMillis)
    }

    @Test
    fun `drying drops split only the clips that show them`() {
        val now = System.currentTimeMillis()
        val dry = WeatherState(effectType = WeatherEffectType.CLEAR_DAY, isDaylight = true, updatedAtMillis = now)
        val afterRain = dry.copy(rainEndedAtMillis = now - 10 * 60_000L)
        assertNotEquals(keyOf(dry), keyOf(afterRain))
        // Rain itself ignores the flag
        val rain = dry.copy(effectType = WeatherEffectType.RAIN)
        assertEquals(keyOf(rain), keyOf(rain.copy(rainEndedAtMillis = now - 10 * 60_000L)))
    }

    @Test
    fun `frost forms below freezing and stays until clearly above`() {
        assertEquals(0, WeatherLevels.frostLevel(1.0))
        assertEquals(1, WeatherLevels.frostLevel(0.0))
        assertEquals(2, WeatherLevels.frostLevel(-6.0))
        // Around freezing it sticks: thawing needs more than 1 °C, a thicker frost below −6 °C
        assertEquals(1, WeatherLevels.frostLevel(0.8, previous = 1))
        assertEquals(0, WeatherLevels.frostLevel(1.5, previous = 1))
        assertEquals(1, WeatherLevels.frostLevel(-5.5, previous = 1))
        assertEquals(2, WeatherLevels.frostLevel(-6.5, previous = 1))
    }

    @Test
    fun `dust haze follows dust episodes with a margin`() {
        assertEquals(0, WeatherLevels.dustLevel(20.0))
        assertEquals(1, WeatherLevels.dustLevel(80.0))
        assertEquals(2, WeatherLevels.dustLevel(400.0))
        assertEquals(1, WeatherLevels.dustLevel(40.0, previous = 1))
        assertEquals(0, WeatherLevels.dustLevel(30.0, previous = 1))
        // No dust reading at all (request failed) means no haze
        assertEquals(0, WeatherLevels.effectLevels(WeatherState()).dust)
    }

    @Test
    fun `frost and dust split the clips of every effect`() {
        val mild = WeatherState(effectType = WeatherEffectType.CLOUDY, temperatureCelsius = 4.0, updatedAtMillis = 1L)
        val frozen = mild.copy(temperatureCelsius = -3.0)
        val dusty = mild.copy(dustMicrograms = 200.0)
        assertNotEquals(keyOf(mild), keyOf(frozen))
        assertNotEquals(keyOf(mild), keyOf(dusty))
        // But only by level: a slightly different reading keeps the clip
        assertEquals(keyOf(dusty), keyOf(mild.copy(dustMicrograms = 220.0)))
    }

    @Test
    fun `heat shimmer from 33 degrees, only under a sunny sky`() {
        assertEquals(0, WeatherLevels.heatLevel(32.0))
        assertEquals(1, WeatherLevels.heatLevel(33.5))
        assertEquals(1, WeatherLevels.heatLevel(32.0, previous = 1))
        assertEquals(0, WeatherLevels.heatLevel(31.0, previous = 1))
        val hot = WeatherState(effectType = WeatherEffectType.CLEAR_DAY, isDaylight = true, temperatureCelsius = 36.0, updatedAtMillis = 1L)
        assertNotEquals(keyOf(hot), keyOf(hot.copy(temperatureCelsius = 25.0)))
        // Rain on a hot day has no shimmer, so no split either
        val hotRain = hot.copy(effectType = WeatherEffectType.RAIN)
        assertEquals(keyOf(hotRain), keyOf(hotRain.copy(temperatureCelsius = 25.0)))
    }

    @Test
    fun `nighttime partly cloudy ignores heat in clipKey`() {
        val hotPartlyNight = WeatherState(
            effectType = WeatherEffectType.PARTLY_CLOUDY,
            isDaylight = false,
            temperatureCelsius = 36.0,
            updatedAtMillis = 1L
        )
        val mildPartlyNight = hotPartlyNight.copy(temperatureCelsius = 20.0)
        assertEquals(keyOf(hotPartlyNight, nowMillis = 1L), keyOf(mildPartlyNight, nowMillis = 1L))

        val hotPartlyDay = hotPartlyNight.copy(isDaylight = true)
        val mildPartlyDay = mildPartlyNight.copy(isDaylight = true)
        assertNotEquals(keyOf(hotPartlyDay, nowMillis = 1L), keyOf(mildPartlyDay, nowMillis = 1L))
    }

    @Test
    fun `backward clock jump does not trigger afterRain`() {
        val start = 10_000_000L
        val raining = syncedEffect(WeatherEffectType.RAIN, start)
        val jumpedBack = syncedEffect(WeatherEffectType.CLEAR_DAY, start - 60_000L, previous = raining)
        assertEquals(null, jumpedBack.rainEndedAtMillis)
        assertFalse(jumpedBack.isAfterRainAt(start - 60_000L))

        // Even an existing rainEndedAtMillis is dropped if the new sync timestamp jumps before it
        val ended = syncedEffect(WeatherEffectType.CLEAR_DAY, start + 10 * 60_000L, previous = raining)
        assertEquals(start + 10 * 60_000L, ended.rainEndedAtMillis)
        val jumpedBeforeEnd = syncedEffect(WeatherEffectType.CLEAR_DAY, start + 5 * 60_000L, previous = ended)
        assertEquals(null, jumpedBeforeEnd.rainEndedAtMillis)
    }

    @Test
    fun `transient null dustMicrograms retains recent prior dustLevel`() {
        val start = 10_000_000L
        val dusty = WeatherLevels.settle(
            fresh = WeatherState(
                effectType = WeatherEffectType.CLEAR_DAY,
                dustMicrograms = 200.0,
                updatedAtMillis = start
            ),
            previous = null
        )
        assertEquals(2, dusty.dustLevel)

        val transientNull = WeatherLevels.settle(
            fresh = WeatherState(
                effectType = WeatherEffectType.CLEAR_DAY,
                dustMicrograms = null,
                updatedAtMillis = start + 30 * 60_000L
            ),
            previous = dusty
        )
        assertEquals(2, transientNull.dustLevel)

        val staleNull = WeatherLevels.settle(
            fresh = WeatherState(
                effectType = WeatherEffectType.CLEAR_DAY,
                dustMicrograms = null,
                updatedAtMillis = start + 4 * 3_600_000L
            ),
            previous = dusty
        )
        assertEquals(null, staleNull.dustLevel)
    }

    @Test
    fun `states saved before levels existed still get levels`() {
        val legacy = WeatherState(effectType = WeatherEffectType.SNOW, windSpeedKmh = 33.0, updatedAtMillis = 1L)
        val levels = WeatherLevels.effectLevels(legacy)
        assertEquals(3, levels.wind)
        assertEquals(WeatherLevels.PRECIP_MODERATE, levels.precipitation)
    }

    @Test
    fun `condition codes give the intensity within their effect`() {
        assertEquals(WeatherLevels.PRECIP_LIGHT, WeatherCodeMapper.precipitationLevelFromWmoCode(61))
        assertEquals(WeatherLevels.PRECIP_MODERATE, WeatherCodeMapper.precipitationLevelFromWmoCode(63))
        assertEquals(WeatherLevels.PRECIP_MODERATE, WeatherCodeMapper.precipitationLevelFromWmoCode(65))
        assertEquals(WeatherLevels.PRECIP_HEAVY, WeatherCodeMapper.precipitationLevelFromWmoCode(82))
        assertEquals(WeatherLevels.PRECIP_HEAVY, WeatherCodeMapper.precipitationLevelFromWmoCode(75))
        assertEquals(WeatherLevels.PRECIP_LIGHT, WeatherCodeMapper.precipitationLevelFromOpenWeatherId(500))
        assertEquals(WeatherLevels.PRECIP_HEAVY, WeatherCodeMapper.precipitationLevelFromOpenWeatherId(504))
        assertEquals(WeatherLevels.PRECIP_MODERATE, WeatherCodeMapper.precipitationLevelFromOpenWeatherId(800))
        assertEquals(WeatherLevels.PRECIP_LIGHT, WeatherCodeMapper.precipitationLevelFromWmoCode(66))
        assertEquals(WeatherLevels.PRECIP_HEAVY, WeatherCodeMapper.precipitationLevelFromWmoCode(67))
    }
}
