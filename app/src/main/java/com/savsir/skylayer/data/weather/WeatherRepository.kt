package com.savsir.skylayer.data.weather

import com.savsir.skylayer.data.local.SkyLayerPreferences
import com.savsir.skylayer.data.location.LocationTracker
import com.savsir.skylayer.domain.model.CitySearchResult
import com.savsir.skylayer.domain.model.ForecastModel
import com.savsir.skylayer.domain.model.ModelComparison
import com.savsir.skylayer.domain.model.LocationMode
import com.savsir.skylayer.domain.model.PlaceWeather
import com.savsir.skylayer.domain.model.SavedPlace
import com.savsir.skylayer.domain.model.WeatherForecast
import com.savsir.skylayer.domain.model.WeatherLevels
import com.savsir.skylayer.domain.model.WeatherProviderType
import com.savsir.skylayer.domain.model.WeatherState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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

        val nearPrevious = snapshot.weather.takeIf { it.isNear(lat, lon) }

        // The city name, air quality and weather/forecast are fetched together instead of one after
        // another; the refresh then takes as long as the slowest of them
        return coroutineScope {
            val cityName = async {
                target.knownName ?: locationTracker.resolveCityName(lat, lon, settings.language.tag)
                    .ifBlank { nearPrevious?.locationName.orEmpty() }
            }
            // Optional: a failed air quality request only means no dust haze and no AQI card, never a failed sync
            val airRequest = async { optional { openMeteoProvider.fetchAirQuality(lat, lon) } }

            if (settings.providerType == WeatherProviderType.OPEN_METEO) {
                val bundleResult = runCatching {
                    openMeteoProvider.fetchWeatherBundle(lat, lon, nameHint, settings.forecastModel)
                }
                (bundleResult.exceptionOrNull() as? CancellationException)?.let { throw it }
                if (bundleResult.isFailure) {
                    cityName.cancel()
                    airRequest.cancel()
                    return@coroutineScope Result.failure<WeatherRefresh>(bundleResult.exceptionOrNull()!!)
                }

                val bundle = bundleResult.getOrThrow()
                val air = airRequest.await()
                val resolvedName = if (bundle.weather.locationName.isNotBlank()) {
                    cityName.cancel()
                    bundle.weather.locationName
                } else {
                    cityName.await()
                }
                val forecastToSave = bundle.forecast.copy(airQuality = air)

                val state = WeatherLevels.settle(
                    fresh = bundle.weather.copy(
                        dustMicrograms = air?.dust,
                        locationName = resolvedName
                    ),
                    previous = nearPrevious
                )
                preferences.saveWeatherAndForecast(
                    weather = state,
                    forecast = forecastToSave,
                    clearForecast = nearPrevious == null && forecastToSave == null
                )
                return@coroutineScope Result.success(WeatherRefresh(state = state, apiKeyRejected = false))
            }

            // Optional as well: without a forecast the widgets only show the current weather
            val forecastRequest = async { optional { openMeteoProvider.fetchForecast(lat, lon, settings.forecastModel) } }

            var apiKeyRejected = false
            var fallbackForecast: WeatherForecast? = null
            val fetched = runCatching {
                openWeatherProvider.fetchCurrentWeather(lat, lon, nameHint)
            }.recoverCatching { primaryError ->
                if (primaryError is CancellationException) throw primaryError
                apiKeyRejected = primaryError is InvalidApiKeyException
                val existingForecast = forecastRequest.await()
                if (existingForecast == null) {
                    val bundle = openMeteoProvider.fetchWeatherBundle(lat, lon, nameHint, settings.forecastModel)
                    fallbackForecast = bundle.forecast
                    bundle.weather
                } else {
                    openMeteoProvider.fetchCurrentWeather(lat, lon, nameHint, settings.forecastModel)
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

            val fetchedState = fetched.getOrThrow()
            val air = airRequest.await()
            val forecastToSave = (fallbackForecast ?: forecastRequest.await())?.copy(airQuality = air)
            val preferredName = if (
                settings.locationMode == LocationMode.MANUAL_CITY &&
                settings.manualCityName.isNotBlank()
            ) {
                settings.manualCityName
            } else {
                fetchedState.locationName
            }
            val resolvedName = if (preferredName.isNotBlank()) {
                cityName.cancel()
                preferredName
            } else {
                cityName.await()
            }

            // Keep the last sync's levels while values stay near them, so effect clips are reused
            val state = WeatherLevels.settle(
                fresh = fetchedState.copy(
                    dustMicrograms = air?.dust,
                    locationName = resolvedName
                ),
                previous = nearPrevious
            )
            preferences.saveWeatherAndForecast(
                weather = state,
                forecast = forecastToSave,
                clearForecast = nearPrevious == null && forecastToSave == null
            )
            Result.success(WeatherRefresh(state = state, apiKeyRejected = apiKeyRejected))
        }
    }

    /**
     * Fetches the weather of a saved place from Open-Meteo and stores it in the places cache only.
     * Never touches the wallpaper's weather or the widget forecast.
     *
     * Fails when the weather bundle cannot be fetched; air quality is optional.
     * Cancellation is rethrown, never reported as a failure.
     */
    suspend fun refreshPlace(place: SavedPlace): Result<PlaceWeather> {
        val model = preferences.snapshotFlow.first().settings.forecastModel
        val (fetched, air) = coroutineScope {
            val airRequest = async { optional { openMeteoProvider.fetchAirQuality(place.latitude, place.longitude) } }
            val bundleResult = runCatching {
                openMeteoProvider.fetchWeatherBundle(place.latitude, place.longitude, place.name, model)
            }
            (bundleResult.exceptionOrNull() as? CancellationException)?.let { throw it }
            if (bundleResult.isFailure) {
                airRequest.cancel()
                bundleResult to null
            } else {
                bundleResult to airRequest.await()
            }
        }
        val bundle = fetched.getOrElse { return Result.failure(it) }

        // Only the next PLACE_HOURS_KEPT hours are stored, to keep the one Preferences string small
        val now = System.currentTimeMillis()
        val trimmed = bundle.forecast.copy(
            hourly = bundle.forecast.hourly.filter {
                it.timeMillis + WeatherForecast.HOUR_MS > now &&
                    it.timeMillis < now + PLACE_HOURS_KEPT * WeatherForecast.HOUR_MS
            },
            airQuality = air
        )
        val value = PlaceWeather(
            weather = WeatherLevels.settle(
                fresh = bundle.weather.copy(dustMicrograms = air?.dust),
                previous = null
            ),
            forecast = trimmed
        )
        preferences.savePlaceWeather(place.id, value)
        return Result.success(value)
    }

    /**
     * Asks every [ForecastModel] about the same spot at once, so they can be compared side by side.
     * The spot is the one the weather was last fetched for (what the home screen shows), or the
     * chosen city or current position when there is none yet. A model that fails only fails its
     * own row; the whole comparison fails only when there is no spot to ask about.
     */
    suspend fun compareModels(): Result<ModelComparison> {
        val snapshot = preferences.snapshotFlow.first()
        val settings = snapshot.settings
        val cachedLat = snapshot.weather.latitude
        val cachedLon = snapshot.weather.longitude
        val (lat, lon, name) = when {
            settings.locationMode == LocationMode.MANUAL_CITY &&
                settings.manualLatitude != null && settings.manualLongitude != null ->
                Triple(settings.manualLatitude, settings.manualLongitude, settings.manualCityName)
            cachedLat != null && cachedLon != null ->
                Triple(cachedLat, cachedLon, snapshot.weather.locationName)
            else -> locationTracker.getCurrentPosition()?.let { Triple(it.latitude, it.longitude, "") }
                ?: run {
                    currentCoroutineContext().ensureActive()
                    return Result.failure(LocationUnavailableException())
                }
        }
        val semaphore = Semaphore(3)
        val readings = coroutineScope {
            ForecastModel.entries.map { model ->
                async {
                    semaphore.withPermit {
                        val reading = runCatching { openMeteoProvider.fetchModelReading(lat, lon, model) }
                        (reading.exceptionOrNull() as? CancellationException)?.let { throw it }
                        model to reading
                    }
                }
            }.awaitAll()
        }
        return Result.success(ModelComparison(locationName = name, readings = readings))
    }

    suspend fun searchCities(query: String, languageTag: String): Result<List<CitySearchResult>> {
        val result = runCatching { openMeteoProvider.searchCities(query, languageTag) }
        // A search replaced by newer typing is cancelled; that must not show "search failed"
        (result.exceptionOrNull() as? CancellationException)?.let { throw it }
        return result
    }
}
