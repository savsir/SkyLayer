package com.savsir.skylayer.data.weather

import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.domain.model.WeatherState
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

class OpenWeatherProvider(
    private val httpClient: HttpClient,
    private val apiKeyProvider: suspend () -> String
) : WeatherProvider {

    override val providerType: WeatherProviderType = WeatherProviderType.OPEN_WEATHER_MAP

    override suspend fun fetchCurrentWeather(
        latitude: Double,
        longitude: Double,
        locationNameHint: String
    ): WeatherState {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) throw InvalidApiKeyException("OpenWeatherMap API key is missing")

        val httpResponse = httpClient.get("https://api.openweathermap.org/data/2.5/weather") {
            parameter("lat", latitude)
            parameter("lon", longitude)
            parameter("appid", apiKey)
            parameter("units", "metric")
        }
        // A rejected key answers 401 with an error object, which would otherwise surface as an
        // unrelated JSON parsing error
        if (httpResponse.status == HttpStatusCode.Unauthorized) {
            throw InvalidApiKeyException("OpenWeatherMap rejected the API key")
        }
        if (!httpResponse.status.isSuccess()) {
            val message = "OpenWeatherMap returned ${httpResponse.status}"
            if (httpResponse.status.value == 429 || httpResponse.status.value in 500..599) {
                throw RetryableHttpException(httpResponse.status.value, message)
            }
            throw HttpStatusException(httpResponse.status.value, message)
        }
        val response: OpenWeatherResponse = httpResponse.body()

        val conditionId = response.weather.firstOrNull()?.id ?: 800
        val windKmh = (response.wind?.speed ?: 0.0)
            .takeIf { it.isFinite() && it >= 0.0 }
            ?.times(3.6)
            ?: 0.0
        val sunriseMillis = response.sys?.sunrise?.takeIf { it > 0L }?.times(1000L)
        val sunsetMillis = response.sys?.sunset?.takeIf { it > 0L }?.times(1000L)
        val nowMillis = System.currentTimeMillis()
        val dtMillis = response.dt.takeIf { it > 0L }?.times(1000L) ?: nowMillis
        val isDay = if (sunriseMillis != null && sunsetMillis != null && sunsetMillis > sunriseMillis) {
            dtMillis in sunriseMillis until sunsetMillis
        } else {
            true
        }
        val cloudCoverPercent = (response.clouds?.all ?: 0).coerceIn(0, 100)

        val effect = WeatherCodeMapper.fromOpenWeatherId(
            conditionId = conditionId,
            isDaylight = isDay,
            windSpeedKmh = windKmh
        )

        val resolvedName = response.name.takeIf { it.isNotBlank() } ?: locationNameHint

        return WeatherState(
            effectType = effect,
            temperatureCelsius = response.main.temp,
            windSpeedKmh = windKmh,
            cloudCoverPercent = cloudCoverPercent,
            isDaylight = isDay,
            sunriseEpochMillis = sunriseMillis,
            sunsetEpochMillis = sunsetMillis,
            locationName = resolvedName,
            latitude = latitude,
            longitude = longitude,
            updatedAtMillis = nowMillis,
            providerType = WeatherProviderType.OPEN_WEATHER_MAP,
            windDirectionDegrees = response.wind?.deg,
            precipitationLevel = WeatherCodeMapper.precipitationLevelFromOpenWeatherId(conditionId),
            apparentTemperatureCelsius = response.main.feelsLike?.takeIf { it.isFinite() },
            relativeHumidityPercent = response.main.humidity?.coerceIn(0, 100),
            pressureHpa = response.main.pressure?.takeIf { it.isFinite() && it > 0.0 },
            windGustsKmh = response.wind?.gust?.takeIf { it.isFinite() && it >= 0.0 }?.times(3.6),
            visibilityMeters = response.visibility?.takeIf { it.isFinite() && it >= 0.0 }
        )
    }

    @Serializable
    internal data class OpenWeatherResponse(
        val weather: List<WeatherConditionDto> = emptyList(),
        val main: MainDto,
        val wind: WindDto? = null,
        val clouds: CloudsDto? = null,
        val dt: Long = 0L,
        val sys: SysDto? = null,
        val visibility: Double? = null,
        val name: String = ""
    )

    @Serializable
    internal data class WeatherConditionDto(
        val id: Int
    )

    @Serializable
    internal data class MainDto(
        val temp: Double,
        @SerialName("feels_like") val feelsLike: Double? = null,
        val humidity: Int? = null,
        val pressure: Double? = null
    )

    @Serializable
    internal data class WindDto(
        val speed: Double? = null,
        val deg: Double? = null,
        val gust: Double? = null
    )

    @Serializable
    internal data class CloudsDto(
        val all: Int? = null
    )

    @Serializable
    internal data class SysDto(
        val sunrise: Long? = null,
        val sunset: Long? = null
    )
}
