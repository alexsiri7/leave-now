package net.interstellarai.leavenow.stops

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SavedPlacesTest {
    private val cafe = SavedPlace("1", "Café", "56 MOCK LANE, Lambeth (London)", 51.4613, -0.1157)
    private val dao = PlacesInMemory(cafe)
    private val places = SavedPlaces(dao) { true }

    private fun save(place: SavedPlace) = runBlocking { places.save(place) }
    private fun stored() = runBlocking { dao.all() }

    @Test
    fun `a name that another place has, or that is kept for Home or Work, is refused`() {
        for (name in listOf("Café", "CAFÉ", "work", "HOME")) {
            assertEquals(name, SaveResult.NameTaken, save(cafe.copy(id = "2", name = name)))
        }
        assertEquals(listOf(cafe), stored())
    }

    @Test
    fun `a place can keep its own name, also in another case`() {
        val renamed = cafe.copy(name = "CAFÉ")
        val home = cafe.copy(id = FixedPlace.HOME.id, name = FixedPlace.HOME.title)

        for (place in listOf(renamed, home, home.copy(address = "12 EXAMPLE ROAD"))) {
            assertEquals(SaveResult.Saved, save(place))
        }
        assertEquals(listOf(renamed, home.copy(address = "12 EXAMPLE ROAD")), stored())
    }
}
