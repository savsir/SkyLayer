package com.savsir.skylayer.domain.model

import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.abs

/** A city the user keeps beside the current location, shown as its own page on the home screen. */
@Serializable
data class SavedPlace(
    /** [SavedPlaces.idFor] of the coordinates, so the same city is never kept twice. */
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double
)

/**
 * The last weather fetched for a [SavedPlace]. Kept apart from the current location's weather: it
 * never reaches the wallpaper, and is read by home screen widgets bound to that place.
 */
@Serializable
data class PlaceWeather(
    val weather: WeatherState,
    val forecast: WeatherForecast? = null
)

object SavedPlaces {
    const val MAX_PLACES = 10

    /** Coordinates rounded to three decimals (about 100 m), so a city found twice keeps one id. */
    fun idFor(latitude: Double, longitude: Double): String {
        val lat = if (abs(latitude) < 0.0005) 0.0 else latitude
        val lon = if (abs(longitude) < 0.0005) 0.0 else longitude
        return "%.3f,%.3f".format(Locale.ROOT, lat, lon)
    }

    fun fromSearch(result: CitySearchResult): SavedPlace {
        return SavedPlace(
            id = idFor(result.latitude, result.longitude),
            name = result.displayName(),
            latitude = result.latitude,
            longitude = result.longitude
        )
    }

    /**
     * A place already in the list is replaced where it stands; a new one goes to the end, and the
     * oldest is dropped when that would pass [MAX_PLACES].
     */
    fun add(places: List<SavedPlace>, place: SavedPlace): List<SavedPlace> {
        if (places.any { it.id == place.id }) {
            return places.map { if (it.id == place.id) place else it }
        }
        return (places + place).takeLast(MAX_PLACES)
    }

    fun remove(places: List<SavedPlace>, id: String): List<SavedPlace> =
        places.filterNot { it.id == id }

    /** Moves the element at [fromIndex] to [toIndex], returning [places] unchanged if indices match or are out of bounds. */
    fun move(places: List<SavedPlace>, fromIndex: Int, toIndex: Int): List<SavedPlace> {
        if (fromIndex == toIndex || fromIndex !in places.indices || toIndex !in places.indices) {
            return places
        }
        return places.toMutableList().apply {
            val item = removeAt(fromIndex)
            add(toIndex, item)
        }
    }

    /** Moves the place with [id] by [delta] positions, returning [places] unchanged if not found or out of bounds. */
    fun moveById(places: List<SavedPlace>, id: String, delta: Int): List<SavedPlace> {
        val index = places.indexOfFirst { it.id == id }
        if (index < 0) return places
        return move(places, index, index + delta)
    }

    /** Drops the weather of places no longer in [places]. */
    fun pruneCache(cache: Map<String, PlaceWeather>, places: List<SavedPlace>): Map<String, PlaceWeather> {
        val ids = places.mapTo(HashSet()) { it.id }
        return cache.filterKeys { it in ids }
    }
}
