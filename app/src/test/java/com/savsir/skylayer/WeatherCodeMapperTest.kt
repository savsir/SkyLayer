package com.savsir.skylayer

import com.savsir.skylayer.data.weather.WeatherCodeMapper
import com.savsir.skylayer.domain.model.WeatherEffectType
import org.junit.Assert.assertEquals
import org.junit.Test

class WeatherCodeMapperTest {

    @Test
    fun `wmo clear code maps to day or night based on daylight`() {
        assertEquals(
            WeatherEffectType.CLEAR_DAY,
            WeatherCodeMapper.fromWmoCode(wmoCode = 0, isDaylight = true, windSpeedKmh = 10.0)
        )
        assertEquals(
            WeatherEffectType.CLEAR_NIGHT,
            WeatherCodeMapper.fromWmoCode(wmoCode = 0, isDaylight = false, windSpeedKmh = 10.0)
        )
    }

    @Test
    fun `wmo high wind preserves clear or partly cloudy state`() {
        assertEquals(
            WeatherEffectType.PARTLY_CLOUDY,
            WeatherCodeMapper.fromWmoCode(wmoCode = 1, isDaylight = true, windSpeedKmh = 42.0)
        )
    }

    @Test
    fun `wmo precipitation and storm codes map accurately`() {
        assertEquals(WeatherEffectType.FOG, WeatherCodeMapper.fromWmoCode(45, true, 5.0))
        assertEquals(WeatherEffectType.DRIZZLE, WeatherCodeMapper.fromWmoCode(53, true, 8.0))
        assertEquals(WeatherEffectType.RAIN, WeatherCodeMapper.fromWmoCode(61, true, 12.0))
        assertEquals(WeatherEffectType.HEAVY_RAIN, WeatherCodeMapper.fromWmoCode(65, false, 20.0))
        assertEquals(WeatherEffectType.SNOW, WeatherCodeMapper.fromWmoCode(73, true, 9.0))
        assertEquals(WeatherEffectType.THUNDERSTORM, WeatherCodeMapper.fromWmoCode(95, false, 30.0))
    }

    @Test
    fun `openweather condition ids map accurately`() {
        assertEquals(WeatherEffectType.THUNDERSTORM, WeatherCodeMapper.fromOpenWeatherId(211, false, 25.0))
        assertEquals(WeatherEffectType.DRIZZLE, WeatherCodeMapper.fromOpenWeatherId(301, true, 7.0))
        assertEquals(WeatherEffectType.RAIN, WeatherCodeMapper.fromOpenWeatherId(500, true, 14.0))
        assertEquals(WeatherEffectType.HEAVY_RAIN, WeatherCodeMapper.fromOpenWeatherId(502, true, 18.0))
        assertEquals(WeatherEffectType.SNOW, WeatherCodeMapper.fromOpenWeatherId(601, true, 10.0))
        assertEquals(WeatherEffectType.FOG, WeatherCodeMapper.fromOpenWeatherId(741, true, 3.0))
        assertEquals(WeatherEffectType.CLEAR_DAY, WeatherCodeMapper.fromOpenWeatherId(800, true, 6.0))
        assertEquals(WeatherEffectType.CLEAR_NIGHT, WeatherCodeMapper.fromOpenWeatherId(800, false, 6.0))
        assertEquals(WeatherEffectType.CLOUDY, WeatherCodeMapper.fromOpenWeatherId(804, true, 12.0))
    }

    @Test
    fun `thunderstorms with hail map to hail`() {
        assertEquals(WeatherEffectType.THUNDERSTORM, WeatherCodeMapper.fromWmoCode(95, true, 20.0))
        assertEquals(WeatherEffectType.HAIL, WeatherCodeMapper.fromWmoCode(96, true, 20.0))
        assertEquals(WeatherEffectType.HAIL, WeatherCodeMapper.fromWmoCode(99, false, 20.0))
    }

    @Test
    fun `freezing rain and mixed rain and snow map to sleet`() {
        assertEquals(WeatherEffectType.SLEET, WeatherCodeMapper.fromWmoCode(66, true, 5.0))
        assertEquals(WeatherEffectType.SLEET, WeatherCodeMapper.fromWmoCode(67, true, 5.0))
        assertEquals(WeatherEffectType.SLEET, WeatherCodeMapper.fromOpenWeatherId(511, true, 5.0))
        assertEquals(WeatherEffectType.SLEET, WeatherCodeMapper.fromOpenWeatherId(611, true, 5.0))
        assertEquals(WeatherEffectType.SLEET, WeatherCodeMapper.fromOpenWeatherId(616, true, 5.0))
        // Plain snow and the heavy rain range around 511 are unchanged
        assertEquals(WeatherEffectType.SNOW, WeatherCodeMapper.fromOpenWeatherId(620, true, 5.0))
        assertEquals(WeatherEffectType.HEAVY_RAIN, WeatherCodeMapper.fromOpenWeatherId(504, true, 5.0))
        assertEquals(WeatherEffectType.HEAVY_RAIN, WeatherCodeMapper.fromOpenWeatherId(522, true, 5.0))
    }

    @Test
    fun `all weather effect types have valid string labels`() {
        assertEquals(12, WeatherEffectType.entries.size)
        WeatherEffectType.entries.forEach { effect ->
            assert(effect.labelRes != 0)
        }
    }
}
