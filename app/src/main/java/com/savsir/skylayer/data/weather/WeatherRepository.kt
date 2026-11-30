package com.savsir.skylayer.data.weather

import com.savsir.skylayer.data.local.SkyLayerPreferences
import com.savsir.skylayer.data.location.LocationTracker
import com.savsir.skylayer.domain.model.CitySearchResult
import com.savsir.skylayer.domain.model.LocationMode
import com.savsir.skylayer.domain.model.PlaceWeather
import com.savsir.skylayer.domain.model.SavedPlace
import com.savsir.skylayer.domain.model.WeatherForecast
import com.savsir.skylayer.domain.model.WeatherLevels
import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.domain.model.WeatherState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlin.math.abs

private const val PLACE_HOURS_KEPT = 48

private data class RefreshTarget(
    val latitude: Double,
    val longitude: Double,
    val knownName: String?
)

/** Runs an optional request: its failure gives null, cancellation still propagates. */
private suspend fun <T> optional(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    null
}

/** Roughly the same spot (a few km), so a cached place name still fits the new position. */
private fun WeatherState.isNear(latitude: Double, longitude: Double): Boolean {
    val lat = this.latitude ?: return false
    val lon = this.longitude ?: return false
    return abs(lat - latitude) < NEAR_DEGREES && abs(lon - longitude) < NEAR_DEGREES
}

private const val NEAR_DEGREES = 0.05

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

        // knownName is null when the city name still has to be looked up from the position
        val target: RefreshTarget = when (settings.locationMode) {
            LocationMode.MANUAL_CITY -> {
                val lat = settings.manualLatitude
                val lon = settings.manualLongitude
                if (lat != null && lon != null) {
                    RefreshTarget(lat, lon, settings.manualCityName)
                } else {
                    locationTracker.getCurrentPosition()?.let { RefreshTarget(it.latitude, it.longitude, null) }
                }
            }
            LocationMode.GPS -> {
                val gps = locationTracker.getCurrentPosition()
                if (gps != null) {
                    RefreshTarget(gps.latitude, gps.longitude, null)
                } else {
                    val cachedLat = snapshot.weather.latitude
                    val cachedLon = snapshot.weather.longitude
                    if (cachedLat != null && cachedLon != null) {
                        RefreshTarget(cachedLat, cachedLon, snapshot.weather.locationName)
                    } else {
                        null
                    }
                }
            }
        } ?: run {
            currentCoroutineContext().ensureActive()
            return Result.failure(LocationUnavailableException())
        }

        val lat = target.latitude
        val lon = target.longitude
        val nameHint = target.knownName.orEmpty()

        val primaryProvider: WeatherProvider = when (settings.providerType) {
            WeatherProviderType.OPEN_WEATHER_MAP -> openWeatherProvider
            WeatherProviderType.OPEN_METEO -> openMeteoProvider
        }

        // The city name, air quality and forecast are fetched together with the current weather
        // instead of one after another; the refresh then takes as long as the slowest of them
        return coroutineScope {
            val cityName = async {
                target.knownName ?: locationTracker.resolveCityName(lat, lon)
                    .ifBlank { snapshot.weather.locationName.takeIf { snapshot.weather.isNear(lat, lon) }.orEmpty() }
            }
            // Optional: a failed air quality request only means no dust haze and no AQI card, never a failed sync
            val airRequest = async { optional { openMeteoProvider.fetchAirQuality(lat, lon) } }
            // Optional as well: without a forecast the widgets only show the current weather
            val forecastRequest = async { optional { openMeteoProvider.fetchForecast(lat, lon) } }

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

            if (fetched.isFailure) {
                cityName.cancel()
                airRequest.cancel()
                forecastRequest.cancel()
                return@coroutineScope Result.failure<WeatherRefresh>(fetched.exceptionOrNull()!!)
            }

            val air = airRequest.await()
            val forecast = forecastRequest.await()
            val name = cityName.await()
            forecast?.copy(airQuality = air)?.let { preferences.saveForecast(it) }

            fetched.map { fetchedState ->
                // Keep the last sync's levels while values stay near them, so effect clips are reused
                val state = WeatherLevels.settle(
                    fresh = fetchedState.copy(
                        dustMicrograms = air?.dust,
                        locationName = fetchedState.locationName.ifBlank { name }
                    ),
                    previous = snapshot.weather
                )
                preferences.saveWeatherState(state)
                WeatherRefresh(state = state, apiKeyRejected = apiKeyRejected)
            }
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
        val (fetched, air, forecast) = coroutineScope {
            val airRequest = async { optional { openMeteoProvider.fetchAirQuality(place.latitude, place.longitude) } }
            val forecastRequest = async { optional { openMeteoProvider.fetchForecast(place.latitude, place.longitude) } }
            val current = runCatching {
                openMeteoProvider.fetchCurrentWeather(place.latitude, place.longitude, place.name)
            }
            (current.exceptionOrNull() as? CancellationException)?.let { throw it }
            if (current.isFailure) {
                airRequest.cancel()
                forecastRequest.cancel()
                Triple(current, null, null)
            } else {
                Triple(current, airRequest.await(), forecastRequest.await())
            }
        }
        val state = fetched.getOrElse { return Result.failure(it) }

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
