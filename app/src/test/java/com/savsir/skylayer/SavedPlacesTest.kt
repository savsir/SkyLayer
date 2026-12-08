package com.savsir.skylayer

import com.savsir.skylayer.domain.model.CitySearchResult
import com.savsir.skylayer.domain.model.SavedPlace
import com.savsir.skylayer.domain.model.SavedPlaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedPlacesTest {
    private fun p(lat: Double, lon: Double, name: String = "X") = SavedPlace(SavedPlaces.idFor(lat, lon), name, lat, lon)

    @Test fun `id rounds to three decimals`() = assertEquals("41.009,28.978", SavedPlaces.idFor(41.00912, 28.97835))

    @Test fun `id normalizes negative zero near origin`() = assertEquals("0.000,0.000", SavedPlaces.idFor(-0.0001, 0.0001))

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

    private fun city(name: String, admin1: String?, country: String = "Türkiye") =
        CitySearchResult(name = name, country = country, admin1 = admin1, latitude = 0.0, longitude = 0.0)

    @Test fun `picked city reads as city and province`() =
        assertEquals("Altınova, Yalova", SavedPlaces.fromSearch(city("Altınova", "Yalova")).name)

    @Test fun `province repeating the city falls back to the country`() =
        assertEquals("İstanbul, Türkiye", city("İstanbul", "İstanbul").displayName())

    @Test fun `no province or country leaves the bare name`() =
        assertEquals("Atlantis", city("Atlantis", null, country = "").displayName())

    @Test fun `move forward shifts item to later index`() {
        val list = listOf(p(1.0, 0.0, "A"), p(2.0, 0.0, "B"), p(3.0, 0.0, "C"))
        assertEquals(listOf("B", "C", "A"), SavedPlaces.move(list, 0, 2).map { it.name })
    }

    @Test fun `move backward shifts item to earlier index`() {
        val list = listOf(p(1.0, 0.0, "A"), p(2.0, 0.0, "B"), p(3.0, 0.0, "C"))
        assertEquals(listOf("C", "A", "B"), SavedPlaces.move(list, 2, 0).map { it.name })
    }

    @Test fun `move with same index is a no-op`() {
        val list = listOf(p(1.0, 0.0, "A"), p(2.0, 0.0, "B"))
        assertEquals(list, SavedPlaces.move(list, 1, 1))
    }

    @Test fun `move with out-of-bounds index is a no-op`() {
        val list = listOf(p(1.0, 0.0, "A"), p(2.0, 0.0, "B"))
        assertEquals(list, SavedPlaces.move(list, -1, 1))
        assertEquals(list, SavedPlaces.move(list, 0, 2))
        assertEquals(list, SavedPlaces.move(list, 5, 0))
    }

    @Test fun `moveById shifts target place safely`() {
        val a = p(1.0, 0.0, "A")
        val b = p(2.0, 0.0, "B")
        val c = p(3.0, 0.0, "C")
        val list = listOf(a, b, c)
        assertEquals(listOf("B", "A", "C"), SavedPlaces.moveById(list, b.id, -1).map { it.name })
        assertEquals(listOf("A", "C", "B"), SavedPlaces.moveById(list, b.id, 1).map { it.name })
        assertEquals(list, SavedPlaces.moveById(list, a.id, -1))
        assertEquals(list, SavedPlaces.moveById(list, "missing", 1))
    }
}
