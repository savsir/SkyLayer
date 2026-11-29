package com.savsir.skylayer.data.weather

import com.savsir.skylayer.data.local.SkyLayerPreferences
import com.savsir.skylayer.data.location.LocationTracker
import com.savsir.skylayer.domain.model.AirQuality
import com.savsir.skylayer.domain.model.CitySearchResult
import com.savsir.skylayer.domain.model.LocationMode
import com.savsir.skylayer.domain.model.PlaceWeather
import com.savsir.skylayer.domain.model.SavedPlace
import com.savsir.skylayer.domain.model.WeatherForecast
import com.savsir.skylayer.domain.model.WeatherLevels
import com.savsir.skylayer.domain.model.WeatherProviderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first

private const val PLACE_HOURS_KEPT = 48

class WeatherRepository(
    private val preferences: SkyLayerPreferences,
    private val locationTracker: LocationTracker,
    private val openMeteoProvider: OpenMeteoProvider,
    private val openWeatherProvider: OpenWeatherProvider
) {

    /**
     * Fails with [LocationUnavailableException] when there is nothing to ask for, and with the
     * provider's error otherwise. Cancellation is rethrown, never reported as a failure.
     */
    suspend fun refreshWeather(): Result<WeatherRefresh> {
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
        } ?: run {
            currentCoroutineContext().ensureActive()
            return Result.failure(LocationUnavailableException())
        }

        val (lat, lon, nameHint) = coords

        val primaryProvider: WeatherProvider = when (settings.providerType) {
            WeatherProviderType.OPEN_WEATHER_MAP -> openWeatherProvider
            WeatherProviderType.OPEN_METEO -> openMeteoProvider
        }

        var apiKeyRejected = false
        val fetched = runCatching {
            primaryProvider.fetchCurrentWeather(lat, lon, nameHint)
        }.recoverCatching { primaryError ->
            if (primaryError is CancellationException) throw primaryError
            if (primaryProvider.providerType == WeatherProviderType.OPEN_WEATHER_MAP) {
                apiKeyRejected = primaryError is InvalidApiKeyException
                openMeteoProvider.fetchCurrentWeather(lat, lon, nameHint)
            } else {
                throw primaryError
            }
        }
        // runCatching also catches cancellation; it must not turn into a "weather error"
        (fetched.exceptionOrNull() as? CancellationException)?.let { throw it }

        // Optional: a failed air quality request only means no dust haze and no AQI card, never a failed sync
        val air: AirQuality? = if (fetched.isSuccess) {
            runCatching { openMeteoProvider.fetchAirQuality(lat, lon) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
        } else {
            null
        }

        // Optional as well: without a forecast the widgets only show the current weather
        val forecast = if (fetched.isSuccess) {
            runCatching { openMeteoProvider.fetchForecast(lat, lon) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
        } else {
            null
        }
        forecast?.copy(airQuality = air)?.let { preferences.saveForecast(it) }

        return fetched.map { fetchedState ->
            // Keep the last sync's levels while values stay near them, so effect clips are reused
            val state = WeatherLevels.settle(
                fresh = fetchedState.copy(dustMicrograms = air?.dust),
                previous = snapshot.weather
            )
            preferences.saveWeatherState(state)
            WeatherRefresh(state = state, apiKeyRejected = apiKeyRejected)
        }
    }

    /**
     * Fetches the weather of a saved place from Open-Meteo and stores it in the places cache only.
     * Never touches the wallpaper's weather or the widget forecast.
     *
     * Fails when the current weather cannot be fetched; air quality and forecast are optional.
     * Cancellation is rethrown, never reported as a failure.
     */
    suspend fun refreshPlace(place: SavedPlace): Result<PlaceWeather> {
        val fetched = runCatching {
            openMeteoProvider.fetchCurrentWeather(place.latitude, place.longitude, place.name)
        }
        (fetched.exceptionOrNull() as? CancellationException)?.let { throw it }
        val state = fetched.getOrElse { return Result.failure(it) }

        val air: AirQuality? = runCatching { openMeteoProvider.fetchAirQuality(place.latitude, place.longitude) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
        val forecast = runCatching { openMeteoProvider.fetchForecast(place.latitude, place.longitude) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()

        // Only the next PLACE_HOURS_KEPT hours are stored, to keep the one Preferences string small
        val now = System.currentTimeMillis()
        val trimmed = forecast?.copy(
            hourly = forecast.hourly.filter {
                it.timeMillis + WeatherForecast.HOUR_MS > now &&
                    it.timeMillis < now + PLACE_HOURS_KEPT * WeatherForecast.HOUR_MS
            },
            airQuality = air
        )
        val value = PlaceWeather(
            weather = state.copy(dustMicrograms = air?.dust),
            forecast = trimmed
        )
        preferences.savePlaceWeather(place.id, value)
        return Result.success(value)
    }

    suspend fun searchCities(query: String, languageTag: String): Result<List<CitySearchResult>> {
        val result = runCatching { openMeteoProvider.searchCities(query, languageTag) }
        // A search replaced by newer typing is cancelled; that must not show "search failed"
        (result.exceptionOrNull() as? CancellationException)?.let { throw it }
        return result
    }
}
