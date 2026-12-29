package net.interstellarai.leavenow.stops

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.storage.FileInMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class PlacesInFileTest {
    private val file = FileInMemory()
    private val home = SavedPlace(FixedPlace.HOME.id, "Home", "12 EXAMPLE ROAD", 51.5, -0.1)
    private val cafe = SavedPlace("1", "café", "56 MOCK LANE", 51.4613, -0.1157)
    private val gym = SavedPlace("2", "Gym", "1 TEST STREET", 51.52, -0.12)

    /** As after the app was closed. */
    private fun reopened() = PlacesInFile(file)

    @Test
    fun `places and times to get out are there when the app opens again, by name`() = runBlocking {
        val places = PlacesInFile(file)
        for (place in listOf(home, gym, cafe)) places.put(place)
        places.changeTimeToGetOut(home.id, 2)
        places.changeTimeToGetOut(home.id, 1)

        assertEquals(listOf(cafe, gym, home), reopened().observeAll().first())
        assertEquals(listOf(TimeToGetOut(home.id, DEFAULT_MINUTES_TO_GET_OUT + 3)), reopened().observeTimesToGetOut().first())
    }

    @Test
    fun `a place that is put again is replaced, and one that is removed takes its time along`() = runBlocking {
        val places = PlacesInFile(file)
        for (place in listOf(home, gym)) places.put(place)
        for (place in listOf(home, gym)) places.changeTimeToGetOut(place.id, 1)
        places.put(gym.copy(name = "Pool"))
        places.remove(home.id)

        assertEquals(listOf(gym.copy(name = "Pool")), reopened().all())
        assertEquals(listOf(gym.id), reopened().observeTimesToGetOut().first().map { it.placeId })
    }

    @Test
    fun `places that cannot be read are not replaced, and are back once they can be`() = runBlocking {
        PlacesInFile(file).put(home)
        val stored = file.content
        file.isBroken = true
        val places = reopened()

        assertThrows(DatabaseLockedException::class.java) { runBlocking { places.observeAll().first() } }
        assertThrows(DatabaseLockedException::class.java) { runBlocking { places.put(gym) } }
        assertEquals(stored, file.content)

        file.isBroken = false
        assertEquals(listOf(home), places.observeAll().first())
    }

    @Test
    fun `a file that makes no sense is not replaced, nor quoted`() {
        val nonsense = """{"places":[{"name":"12 EXAMPLE ROAD"}]}"""
        file.content = nonsense

        val failure = assertThrows(DatabaseLockedException::class.java) { runBlocking { PlacesInFile(file).put(gym) } }
        assertEquals(nonsense, file.content)
        // It is logged.
        assertFalse("EXAMPLE" in failure.stackTraceToString())
    }
}
