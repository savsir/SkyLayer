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
        check(httpResponse.status.isSuccess()) { "OpenWeatherMap returned ${httpResponse.status}" }
        val response: OpenWeatherResponse = httpResponse.body()

        val conditionId = response.weather.firstOrNull()?.id ?: 800
        val windKmh = (response.wind?.speed ?: 0.0) * 3.6
        val sunrise = response.sys?.sunrise ?: 0L
        val sunset = response.sys?.sunset ?: Long.MAX_VALUE
        val isDay = response.dt in sunrise until sunset
        val sunriseMillis = response.sys?.sunrise?.takeIf { it > 0L }?.times(1000L)
        val sunsetMillis = response.sys?.sunset?.takeIf { it > 0L }?.times(1000L)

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
            cloudCoverPercent = response.clouds?.all ?: 0,
            isDaylight = isDay,
            sunriseEpochMillis = sunriseMillis,
            sunsetEpochMillis = sunsetMillis,
            locationName = resolvedName,
            latitude = latitude,
            longitude = longitude,
            updatedAtMillis = System.currentTimeMillis(),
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
        val speed: Double = 0.0,
        val deg: Double? = null,
        val gust: Double? = null
    )

    @Serializable
    internal data class CloudsDto(
        val all: Int = 0
    )

    @Serializable
    internal data class SysDto(
        val sunrise: Long = 0L,
        val sunset: Long = Long.MAX_VALUE
    )
}
