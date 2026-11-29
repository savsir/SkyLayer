package com.savsir.skylayer.domain.model

import kotlinx.serialization.Serializable
import java.util.Locale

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
 * never reaches the wallpaper or the widgets.
 */
@Serializable
data class PlaceWeather(
    val weather: WeatherState,
    val forecast: WeatherForecast? = null
)

object SavedPlaces {
    const val MAX_PLACES = 10

    /** Coordinates rounded to three decimals (about 100 m), so a city found twice keeps one id. */
    fun idFor(latitude: Double, longitude: Double): String =
        "%.3f,%.3f".format(Locale.ROOT, latitude, longitude)

    fun fromSearch(result: CitySearchResult): SavedPlace {
        val name = if (result.country.isNotBlank()) "${result.name}, ${result.country}" else result.name
        return SavedPlace(
            id = idFor(result.latitude, result.longitude),
            name = name,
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

    /** Drops the weather of places no longer in [places]. */
    fun pruneCache(cache: Map<String, PlaceWeather>, places: List<SavedPlace>): Map<String, PlaceWeather> {
        val ids = places.mapTo(HashSet()) { it.id }
        return cache.filterKeys { it in ids }
    }
}
