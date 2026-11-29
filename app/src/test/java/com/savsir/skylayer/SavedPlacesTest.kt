package com.savsir.skylayer

import com.savsir.skylayer.domain.model.SavedPlace
import com.savsir.skylayer.domain.model.SavedPlaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedPlacesTest {
    private fun p(lat: Double, lon: Double, name: String = "X") = SavedPlace(SavedPlaces.idFor(lat, lon), name, lat, lon)

    @Test fun `id rounds to three decimals`() = assertEquals("41.009,28.978", SavedPlaces.idFor(41.00912, 28.97835))

    @Test fun `adding a known place keeps one copy and the new name`() {
        val out = SavedPlaces.add(listOf(p(41.0, 29.0, "Old")), p(41.0, 29.0, "New"))
        assertEquals(listOf("New"), out.map { it.name })
    }

    @Test fun `list is capped at ten and the new place is kept`() {
        val ten = (0 until 10).map { p(it.toDouble(), 0.0) }
        val out = SavedPlaces.add(ten, p(50.0, 0.0))
        assertEquals(10, out.size); assertEquals(SavedPlaces.idFor(50.0, 0.0), out.last().id)
    }

    @Test fun `remove drops by id`() = assertTrue(SavedPlaces.remove(listOf(p(1.0, 1.0)), SavedPlaces.idFor(1.0, 1.0)).isEmpty())
}
