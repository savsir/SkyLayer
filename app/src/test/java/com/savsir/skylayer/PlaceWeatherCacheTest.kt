package com.savsir.skylayer

import com.savsir.skylayer.domain.model.PlaceWeather
import com.savsir.skylayer.domain.model.SavedPlace
import com.savsir.skylayer.domain.model.SavedPlaces
import com.savsir.skylayer.domain.model.WeatherState
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceWeatherCacheTest {
    @Test fun `prune drops weather of removed places only`() {
        val keep = SavedPlace("a", "A", 0.0, 0.0)
        val cache = mapOf("a" to PlaceWeather(WeatherState()), "b" to PlaceWeather(WeatherState()))
        assertEquals(setOf("a"), SavedPlaces.pruneCache(cache, listOf(keep)).keys)
    }
}
