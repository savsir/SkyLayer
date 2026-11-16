package com.savsir.skylayer.data.weather

import com.savsir.skylayer.data.local.SkyLayerPreferences
import com.savsir.skylayer.data.location.LocationTracker
import com.savsir.skylayer.domain.model.CitySearchResult
import com.savsir.skylayer.domain.model.LocationMode
import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.domain.model.WeatherState
import kotlinx.coroutines.flow.first

class WeatherRepository(
    private val preferences: SkyLayerPreferences,
    private val locationTracker: LocationTracker,
    private val openMeteoProvider: OpenMeteoProvider,
    private val openWeatherProvider: OpenWeatherProvider
) {

    suspend fun refreshWeather(): Result<WeatherState> {
        val snapshot = preferences.snapshotFlow.first()
        val settings = snapshot.settings

        val coords = when (settings.locationMode) {
            LocationMode.MANUAL_CITY -> {
                val lat = settings.manualLatitude
                val lon = settings.manualLongitude
                if (lat != null && lon != null) {
                    Triple(lat, lon, settings.manualCityName)
                } else {
                    val gps = locationTracker.getCurrentLocation()
                    gps?.let { Triple(it.latitude, it.longitude, it.cityName) }
                }
            }
            LocationMode.GPS -> {
                val gps = locationTracker.getCurrentLocation()
                if (gps != null) {
                    Triple(gps.latitude, gps.longitude, gps.cityName)
                } else {
                    val cachedLat = snapshot.weather.latitude
                    val cachedLon = snapshot.weather.longitude
                    if (cachedLat != null && cachedLon != null) {
                        Triple(cachedLat, cachedLon, snapshot.weather.locationName)
                    } else {
                        null
                    }
                }
            }
        } ?: return Result.failure(IllegalStateException("Location unavailable"))

        val (lat, lon, nameHint) = coords

        val primaryProvider: WeatherProvider = when (settings.providerType) {
            WeatherProviderType.OPEN_WEATHER_MAP -> openWeatherProvider
            WeatherProviderType.OPEN_METEO -> openMeteoProvider
        }

        val fetched = runCatching {
            primaryProvider.fetchCurrentWeather(lat, lon, nameHint)
        }.recoverCatching { primaryError ->
            if (primaryProvider.providerType == WeatherProviderType.OPEN_WEATHER_MAP) {
                openMeteoProvider.fetchCurrentWeather(lat, lon, nameHint)
            } else {
                throw primaryError
            }
        }

        return fetched.onSuccess { state ->
            preferences.saveWeatherState(state)
        }
    }

    suspend fun searchCities(query: String, languageTag: String): Result<List<CitySearchResult>> =
        runCatching {
            openMeteoProvider.searchCities(query, languageTag)
        }
}
