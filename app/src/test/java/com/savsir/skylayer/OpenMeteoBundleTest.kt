package com.savsir.skylayer

import com.savsir.skylayer.data.weather.HttpStatusException
import com.savsir.skylayer.data.weather.OpenMeteoProvider
import com.savsir.skylayer.data.weather.RetryableHttpException
import com.savsir.skylayer.domain.model.WeatherEffectType
import com.savsir.skylayer.domain.model.WeatherProviderType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OpenMeteoBundleTest {

    private fun createClient(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
        onRequest: (HttpRequestData) -> Unit = {}
    ): HttpClient = HttpClient(
        MockEngine { request ->
            onRequest(request)
            respond(
                content = body,
                status = status,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
    ) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }

    @Test
    fun `fetchWeatherBundle makes a single request with unixtime and parses all fields`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val body = """
            {
              "utc_offset_seconds": 10800,
              "current": {
                "temperature_2m": 22.4,
                "apparent_temperature": 23.1,
                "relative_humidity_2m": 64,
                "pressure_msl": 1015.6,
                "weather_code": 2,
                "is_day": 1,
                "cloud_cover": 40,
                "wind_speed_10m": 18.5,
                "wind_direction_10m": 210.0,
                "wind_gusts_10m": 34.2,
                "dew_point_2m": 15.3,
                "visibility": 14500.0
              },
              "hourly": {
                "time": [1782900000, 1782903600],
                "temperature_2m": [22.4, 21.0],
                "weather_code": [2, 61],
                "precipitation_probability": [15, 75],
                "is_day": [1, 0],
                "apparent_temperature": [23.1, 20.5],
                "relative_humidity_2m": [64, 78],
                "uv_index": [5.2, 0.0],
                "pressure_msl": [1015.6, 1014.2],
                "precipitation": [0.0, 1.8],
                "wind_speed_10m": [18.5, 24.0],
                "wind_gusts_10m": [34.2, 46.5],
                "dew_point_2m": [15.3, 16.9],
                "visibility": [14500.0, 8200.0]
              },
              "daily": {
                "time": [1782853200],
                "sunrise": [1782873000],
                "sunset": [1782927000],
                "weather_code": [2],
                "temperature_2m_max": [26.0],
                "temperature_2m_min": [16.5],
                "precipitation_probability_max": [75],
                "precipitation_sum": [3.4],
                "uv_index_max": [7.8],
                "wind_speed_10m_max": [28.4],
                "precipitation_hours": [2.5]
              }
            }
        """.trimIndent()

        val provider = OpenMeteoProvider(createClient(body) { requests += it })
        val bundle = provider.fetchWeatherBundle(41.01, 28.97, "Istanbul")

        // Single HTTP request with expected path & query params
        assertEquals(1, requests.size)
        val url = requests.single().url
        assertEquals("/v1/forecast", url.encodedPath)
        assertEquals("unixtime", url.parameters["timeformat"])
        assertEquals("auto", url.parameters["timezone"])
        assertEquals("7", url.parameters["forecast_days"])

        val currentParam = url.parameters["current"].orEmpty().split(',')
        assertTrue(
            currentParam.containsAll(
                listOf(
                    "apparent_temperature",
                    "relative_humidity_2m",
                    "pressure_msl",
                    "wind_gusts_10m",
                    "dew_point_2m",
                    "visibility"
                )
            )
        )
        val hourlyParam = url.parameters["hourly"].orEmpty().split(',')
        assertTrue(
            hourlyParam.containsAll(
                listOf("wind_speed_10m", "wind_gusts_10m", "dew_point_2m", "visibility")
            )
        )
        val dailyParam = url.parameters["daily"].orEmpty().split(',')
        assertTrue(
            dailyParam.containsAll(
                listOf("sunrise", "sunset", "uv_index_max", "wind_speed_10m_max", "precipitation_hours")
            )
        )

        // WeatherState fields
        val weather = bundle.weather
        assertEquals(WeatherProviderType.OPEN_METEO, weather.providerType)
        assertEquals("Istanbul", weather.locationName)
        assertEquals(22.4, weather.temperatureCelsius, 0.001)
        assertEquals(WeatherEffectType.PARTLY_CLOUDY, weather.effectType)
        assertEquals(18.5, weather.windSpeedKmh, 0.001)
        assertEquals(210.0, weather.windDirectionDegrees ?: Double.NaN, 0.001)
        assertEquals(23.1, weather.apparentTemperatureCelsius ?: Double.NaN, 0.001)
        assertEquals(64, weather.relativeHumidityPercent)
        assertEquals(1015.6, weather.pressureHpa ?: Double.NaN, 0.001)
        assertEquals(34.2, weather.windGustsKmh ?: Double.NaN, 0.001)
        assertEquals(15.3, weather.dewPointCelsius ?: Double.NaN, 0.001)
        assertEquals(14500.0, weather.visibilityMeters ?: Double.NaN, 0.001)
        assertEquals(1782873000L * 1000L, weather.sunriseEpochMillis)
        assertEquals(1782927000L * 1000L, weather.sunsetEpochMillis)

        // WeatherForecast metadata
        val forecast = bundle.forecast
        assertEquals(10800, forecast.utcOffsetSeconds)
        assertEquals(2, forecast.hourly.size)
        assertEquals(1, forecast.daily.size)

        // HourlyForecast new & existing fields
        val h0 = forecast.hourly[0]
        assertEquals(1782900000L * 1000L, h0.timeMillis)
        assertEquals(18.5, h0.windSpeedKmh ?: Double.NaN, 0.001)
        assertEquals(34.2, h0.windGustsKmh ?: Double.NaN, 0.001)
        assertEquals(15.3, h0.dewPointCelsius ?: Double.NaN, 0.001)
        assertEquals(14500.0, h0.visibilityMeters ?: Double.NaN, 0.001)

        val h1 = forecast.hourly[1]
        assertEquals(WeatherEffectType.RAIN, h1.effectType)
        assertEquals(24.0, h1.windSpeedKmh ?: Double.NaN, 0.001)
        assertEquals(46.5, h1.windGustsKmh ?: Double.NaN, 0.001)
        assertEquals(16.9, h1.dewPointCelsius ?: Double.NaN, 0.001)
        assertEquals(8200.0, h1.visibilityMeters ?: Double.NaN, 0.001)

        // DailyForecast new fields
        val d0 = forecast.daily[0]
        assertEquals(1782853200L * 1000L, d0.startMillis)
        assertEquals(1782873000L * 1000L, d0.sunriseMillis)
        assertEquals(1782927000L * 1000L, d0.sunsetMillis)
        assertEquals(7.8, d0.uvIndexMax ?: Double.NaN, 0.001)
        assertEquals(28.4, d0.windSpeedMaxKmh ?: Double.NaN, 0.001)
        assertEquals(2.5, d0.precipitationHours ?: Double.NaN, 0.001)
    }

    @Test
    fun `fetchWeatherBundle sanitizes out-of-range values`() = runTest {
        val body = """
            {
              "utc_offset_seconds": 0,
              "current": {
                "temperature_2m": 10.0,
                "relative_humidity_2m": 120,
                "pressure_msl": 0.0,
                "weather_code": 0,
                "is_day": 1,
                "wind_gusts_10m": -5.0,
                "visibility": -100.0
              },
              "hourly": {
                "time": [1782900000],
                "temperature_2m": [10.0],
                "weather_code": [0],
                "relative_humidity_2m": [-10],
                "wind_speed_10m": [-1.0],
                "wind_gusts_10m": [-2.0],
                "visibility": [-50.0]
              },
              "daily": {
                "time": [1782853200],
                "sunrise": [0],
                "sunset": [0],
                "temperature_2m_max": [15.0],
                "temperature_2m_min": [5.0],
                "uv_index_max": [-0.5],
                "wind_speed_10m_max": [-1.0],
                "precipitation_hours": [-3.0]
              }
            }
        """.trimIndent()

        val bundle = OpenMeteoProvider(createClient(body)).fetchWeatherBundle(0.0, 0.0)

        assertEquals(100, bundle.weather.relativeHumidityPercent)
        assertNull(bundle.weather.pressureHpa)
        assertNull(bundle.weather.windGustsKmh)
        assertNull(bundle.weather.visibilityMeters)
        assertNull(bundle.weather.sunriseEpochMillis)
        assertNull(bundle.weather.sunsetEpochMillis)

        val h0 = bundle.forecast.hourly.single()
        assertEquals(0, h0.relativeHumidityPercent)
        assertNull(h0.windSpeedKmh)
        assertNull(h0.windGustsKmh)
        assertNull(h0.visibilityMeters)

        val d0 = bundle.forecast.daily.single()
        assertNull(d0.sunriseMillis)
        assertNull(d0.sunsetMillis)
        assertNull(d0.uvIndexMax)
        assertNull(d0.windSpeedMaxKmh)
        assertNull(d0.precipitationHours)
    }

    @Test
    fun `fetchWeatherBundle throws RetryableHttpException on 429 and 503`() = runTest {
        for (status in listOf(HttpStatusCode.TooManyRequests, HttpStatusCode.ServiceUnavailable)) {
            val provider = OpenMeteoProvider(createClient("""{"error":true}""", status = status))
            try {
                provider.fetchWeatherBundle(41.01, 28.97)
                fail("Expected RetryableHttpException for $status")
            } catch (e: RetryableHttpException) {
                assertEquals(status.value, e.statusCode)
            }
        }
    }

    @Test
    fun `fetchWeatherBundle throws HttpStatusException on 400`() = runTest {
        val provider = OpenMeteoProvider(createClient("""{"error":true}""", status = HttpStatusCode.BadRequest))
        try {
            provider.fetchWeatherBundle(41.01, 28.97)
            fail("Expected HttpStatusException for 400")
        } catch (e: HttpStatusException) {
            assertEquals(400, e.statusCode)
        }
    }

    @Test
    fun `fetchWeatherBundle handles explicit JSON null for cloud_cover wind_speed_10m and sunrise`() = runTest {
        val body = """
            {
              "utc_offset_seconds": 0,
              "current": {
                "temperature_2m": 15.0,
                "weather_code": 1,
                "is_day": 1,
                "cloud_cover": null,
                "wind_speed_10m": null
              },
              "hourly": {
                "time": [1782900000],
                "temperature_2m": [15.0],
                "weather_code": [1],
                "wind_speed_10m": [null]
              },
              "daily": {
                "time": [1782853200],
                "sunrise": [null],
                "sunset": [1782927000],
                "temperature_2m_max": [20.0],
                "temperature_2m_min": [10.0]
              }
            }
        """.trimIndent()

        val bundle = OpenMeteoProvider(createClient(body)).fetchWeatherBundle(41.01, 28.97)

        assertEquals(0, bundle.weather.cloudCoverPercent)
        assertEquals(0.0, bundle.weather.windSpeedKmh, 0.001)
        assertNull(bundle.weather.sunriseEpochMillis)
        assertEquals(1782927000L * 1000L, bundle.weather.sunsetEpochMillis)
        assertNull(bundle.forecast.hourly.single().windSpeedKmh)
        assertNull(bundle.forecast.daily.single().sunriseMillis)
    }
}
