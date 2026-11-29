package com.savsir.skylayer

import com.savsir.skylayer.domain.model.AqiLevel
import com.savsir.skylayer.domain.model.WeatherForecast
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AirQualityTest {
    @Test
    fun `european aqi bands`() {
        assertEquals(AqiLevel.GOOD, AqiLevel.fromEuropeanAqi(20))
        assertEquals(AqiLevel.FAIR, AqiLevel.fromEuropeanAqi(21))
        assertEquals(AqiLevel.MODERATE, AqiLevel.fromEuropeanAqi(60))
        assertEquals(AqiLevel.POOR, AqiLevel.fromEuropeanAqi(80))
        assertEquals(AqiLevel.VERY_POOR, AqiLevel.fromEuropeanAqi(100))
        assertEquals(AqiLevel.EXTREMELY_POOR, AqiLevel.fromEuropeanAqi(101))
    }

    @Test
    fun `old forecast json without air quality decodes`() {
        val json = Json { ignoreUnknownKeys = true }
        val fc = json.decodeFromString(
            WeatherForecast.serializer(),
            """{"updatedAtMillis":1,"hourly":[],"daily":[]}"""
        )
        assertNull(fc.airQuality)
    }
}
