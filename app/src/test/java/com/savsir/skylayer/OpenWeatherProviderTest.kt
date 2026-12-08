package com.savsir.skylayer

import com.savsir.skylayer.data.weather.InvalidApiKeyException
import com.savsir.skylayer.data.weather.OpenWeatherProvider
import com.savsir.skylayer.data.weather.RetryableHttpException
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherProviderType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OpenWeatherProviderTest {

    private fun provider(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
        apiKey: String = "test-api-key"
    ) = OpenWeatherProvider(
        httpClient = HttpClient(
            MockEngine {
                respond(
                    content = body,
                    status = status,
                    headers = headersOf(HttpHeaders.ContentType, "application/json")
                )
            }
        ) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        },
        apiKeyProvider = { apiKey }
    )

    @Test
    fun `fetchCurrentWeather parses feels_like humidity pressure wind gust and visibility`() = runTest {
        val body = """
            {
              "weather": [{"id": 501}],
              "main": {
                "temp": 18.4,
                "feels_like": 17.9,
                "humidity": 76,
                "pressure": 1009.0
              },
              "wind": {
                "speed": 5.0,
                "deg": 180.0,
                "gust": 12.5
              },
              "clouds": {"all": 85},
              "dt": 1782900000,
              "sys": {
                "sunrise": 1782873000,
                "sunset": 1782927000
              },
              "visibility": 9500.0,
              "name": "Kadikoy"
            }
        """.trimIndent()

        val state = provider(body).fetchCurrentWeather(40.99, 29.02, "Fallback")

        assertEquals(WeatherProviderType.OPEN_WEATHER_MAP, state.providerType)
        assertEquals(WeatherEffectType.RAIN, state.effectType)
        assertEquals(18.4, state.temperatureCelsius, 0.001)
        assertEquals(17.9, state.apparentTemperatureCelsius ?: Double.NaN, 0.001)
        assertEquals(76, state.relativeHumidityPercent)
        assertEquals(1009.0, state.pressureHpa ?: Double.NaN, 0.001)
        assertEquals(5.0 * 3.6, state.windSpeedKmh, 0.001)
        assertEquals(12.5 * 3.6, state.windGustsKmh ?: Double.NaN, 0.001)
        assertEquals(9500.0, state.visibilityMeters ?: Double.NaN, 0.001)
        assertEquals(180.0, state.windDirectionDegrees ?: Double.NaN, 0.001)
        assertEquals(85, state.cloudCoverPercent)
        assertTrue(state.isDaylight)
        assertEquals(1782873000L * 1000L, state.sunriseEpochMillis)
        assertEquals(1782927000L * 1000L, state.sunsetEpochMillis)
        assertEquals("Kadikoy", state.locationName)
    }

    @Test
    fun `fetchCurrentWeather handles missing and out-of-range optional fields`() = runTest {
        val body = """
            {
              "weather": [{"id": 800}],
              "main": {
                "temp": 12.0,
                "humidity": 150,
                "pressure": 0.0
              },
              "wind": {
                "speed": 2.0,
                "gust": -3.0
              },
              "dt": 1782930000,
              "sys": {
                "sunrise": 1782873000,
                "sunset": 1782927000
              },
              "visibility": -10.0,
              "name": ""
            }
        """.trimIndent()

        val state = provider(body).fetchCurrentWeather(40.99, 29.02, "Hint Name")

        assertEquals(WeatherEffectType.CLEAR_NIGHT, state.effectType)
        assertFalse(state.isDaylight)
        assertEquals("Hint Name", state.locationName)
        assertNull(state.apparentTemperatureCelsius)
        assertEquals(100, state.relativeHumidityPercent)
        assertNull(state.pressureHpa)
        assertNull(state.windGustsKmh)
        assertNull(state.visibilityMeters)
    }

    @Test(expected = InvalidApiKeyException::class)
    fun `blank api key throws InvalidApiKeyException`() = runTest {
        provider("{}", apiKey = "   ").fetchCurrentWeather(0.0, 0.0, "")
    }

    @Test(expected = InvalidApiKeyException::class)
    fun `unauthorized response throws InvalidApiKeyException`() = runTest {
        provider("""{"cod":401,"message":"Invalid API key"}""", status = HttpStatusCode.Unauthorized)
            .fetchCurrentWeather(0.0, 0.0, "")
    }

    @Test
    fun `missing sys sunset produces null sunsetEpochMillis without overflow`() = runTest {
        val body = """
            {
              "weather": [{"id": 800}],
              "main": {"temp": 14.0},
              "dt": 1782900000,
              "sys": {"sunrise": 1782873000},
              "name": "Test"
            }
        """.trimIndent()

        val state = provider(body).fetchCurrentWeather(40.99, 29.02, "Fallback")

        assertEquals(1782873000L * 1000L, state.sunriseEpochMillis)
        assertNull(state.sunsetEpochMillis)
    }

    @Test
    fun `service unavailable response throws RetryableHttpException`() = runTest {
        try {
            provider("""{"cod":503,"message":"Service Unavailable"}""", status = HttpStatusCode.ServiceUnavailable)
                .fetchCurrentWeather(0.0, 0.0, "")
            fail("Expected RetryableHttpException for 503")
        } catch (e: RetryableHttpException) {
            assertEquals(503, e.statusCode)
        }
    }
}
