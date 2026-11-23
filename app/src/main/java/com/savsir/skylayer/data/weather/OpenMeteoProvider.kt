package com.savsir.skylayer.data.weather

import com.savsir.skylayer.domain.model.CitySearchResult
import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.domain.model.WeatherState
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDateTime
import java.time.ZoneOffset

class OpenMeteoProvider(
    private val httpClient: HttpClient
) : WeatherProvider {

    override val providerType: WeatherProviderType = WeatherProviderType.OPEN_METEO

    override suspend fun fetchCurrentWeather(
        latitude: Double,
        longitude: Double,
        locationNameHint: String
    ): WeatherState {
        val response: OpenMeteoResponse = httpClient.get("https://api.open-meteo.com/v1/forecast") {
            parameter("latitude", latitude)
            parameter("longitude", longitude)
            parameter("current", "temperature_2m,weather_code,is_day,cloud_cover,wind_speed_10m,wind_direction_10m")
            parameter("daily", "sunrise,sunset")
            parameter("forecast_days", 1)
            parameter("timezone", "auto")
        }.body()

        val current = response.current
        val nowMillis = System.currentTimeMillis()
        val sunriseMillis = parseDailyIsoToEpochMillis(
            iso = response.daily?.sunrise?.firstOrNull(),
            utcOffsetSeconds = response.utcOffsetSeconds
        )
        val sunsetMillis = parseDailyIsoToEpochMillis(
            iso = response.daily?.sunset?.firstOrNull(),
            utcOffsetSeconds = response.utcOffsetSeconds
        )
        val isDay = if (sunriseMillis != null && sunsetMillis != null && sunsetMillis > sunriseMillis) {
            nowMillis in sunriseMillis until sunsetMillis
        } else {
            current.isDay == 1
        }
        val effect = WeatherCodeMapper.fromWmoCode(
            wmoCode = current.weatherCode,
            isDaylight = isDay,
            windSpeedKmh = current.windSpeed10m
        )

        return WeatherState(
            effectType = effect,
            temperatureCelsius = current.temperature2m,
            windSpeedKmh = current.windSpeed10m,
            cloudCoverPercent = current.cloudCover,
            isDaylight = isDay,
            sunriseEpochMillis = sunriseMillis,
            sunsetEpochMillis = sunsetMillis,
            locationName = locationNameHint,
            latitude = latitude,
            longitude = longitude,
            updatedAtMillis = nowMillis,
            providerType = WeatherProviderType.OPEN_METEO,
            windDirectionDegrees = current.windDirection10m,
            precipitationLevel = WeatherCodeMapper.precipitationLevelFromWmoCode(current.weatherCode)
        )
    }

    private fun parseDailyIsoToEpochMillis(iso: String?, utcOffsetSeconds: Int): Long? {
        if (iso.isNullOrBlank()) return null
        return runCatching {
            val ldt = LocalDateTime.parse(iso)
            val offset = ZoneOffset.ofTotalSeconds(utcOffsetSeconds)
            ldt.toInstant(offset).toEpochMilli()
        }.getOrNull()
    }

    suspend fun searchCities(query: String, languageTag: String): List<CitySearchResult> {
        val trimmed = query.trim()
        if (trimmed.length < 2) return emptyList()

        val lang = if (languageTag.startsWith("tr")) "tr" else "en"
        val response: GeocodingResponse = httpClient.get("https://geocoding-api.open-meteo.com/v1/search") {
            parameter("name", trimmed)
            parameter("count", 10)
            parameter("language", lang)
            parameter("format", "json")
        }.body()

        return response.results.orEmpty().map { item ->
            CitySearchResult(
                name = item.name,
                country = item.country.orEmpty(),
                admin1 = item.admin1,
                latitude = item.latitude,
                longitude = item.longitude
            )
        }
    }

    @Serializable
    internal data class OpenMeteoResponse(
        @SerialName("utc_offset_seconds") val utcOffsetSeconds: Int = 0,
        val current: CurrentBlock,
        val daily: DailyBlock? = null
    )

    @Serializable
    internal data class DailyBlock(
        val sunrise: List<String> = emptyList(),
        val sunset: List<String> = emptyList()
    )

    @Serializable
    internal data class CurrentBlock(
        @SerialName("temperature_2m") val temperature2m: Double,
        @SerialName("weather_code") val weatherCode: Int,
        @SerialName("is_day") val isDay: Int,
        @SerialName("cloud_cover") val cloudCover: Int = 0,
        @SerialName("wind_speed_10m") val windSpeed10m: Double = 0.0,
        @SerialName("wind_direction_10m") val windDirection10m: Double? = null
    )

    @Serializable
    internal data class GeocodingResponse(
        val results: List<GeocodingItem>? = null
    )

    @Serializable
    internal data class GeocodingItem(
        val name: String,
        val country: String? = null,
        val admin1: String? = null,
        val latitude: Double,
        val longitude: Double
    )
}
