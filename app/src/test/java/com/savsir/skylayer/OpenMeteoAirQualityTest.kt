package com.savsir.skylayer

import com.savsir.skylayer.data.weather.OpenMeteoProvider
import com.savsir.skylayer.domain.model.AirQuality
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenMeteoAirQualityTest {
    private fun provider(body: String) = OpenMeteoProvider(
        HttpClient(
            MockEngine {
                respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        ) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
    )

    @Test
    fun `air quality parses`() = runTest {
        val air = provider("""{"current":{"european_aqi":42,"pm2_5":12.5,"pm10":20.0,"dust":3.0}}""")
            .fetchAirQuality(48.0, 2.0)
        assertEquals(AirQuality(42, 12.5, 20.0, 3.0), air)
    }

    @Test
    fun `negative dust is null`() = runTest {
        val air = provider("""{"current":{"european_aqi":42,"pm2_5":12.5,"pm10":20.0,"dust":-1.0}}""")
            .fetchAirQuality(48.0, 2.0)
        assertNull(air.dust)
    }
}
