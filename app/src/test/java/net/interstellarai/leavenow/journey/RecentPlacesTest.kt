package net.interstellarai.leavenow.journey

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import net.interstellarai.leavenow.storage.EncryptedFile
import net.interstellarai.leavenow.storage.StorageException
import net.interstellarai.leavenow.storage.testCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class RecentPlacesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val places = List(10) { RecentPlace("Place $it", "Place $it, Camden", 51.5 + it / 100.0, -0.1) }

    @Test
    fun `the latest are kept, each once, and are still there after a restart, encrypted`() = runTest {
        val file = EncryptedFile("recent", ListSerializer(RecentPlace.serializer()), { folder.root }, testCipher())
        val recent = RecentPlaces(file::read, file::write)
        for (place in places) recent.add(place)
        recent.add(places[5])
        recent.remove(places[8])

        val again = RecentPlaces(file::read, file::write)
        assertEquals(listOf(5, 9, 7, 6, 4, 3, 2).map { places[it] }, again.all.first())
        assertFalse("Camden" in File(folder.root, "recent").readBytes().decodeToString())
    }

    @Test
    fun `places that cannot be stored are kept until the app ends`() = runTest {
        val recent = RecentPlaces({ throw StorageException(IOException()) }, { throw StorageException(IOException()) })
        recent.add(places[0])

        assertEquals(listOf(places[0]), recent.all.first())
    }

    @Test
    fun `a read that fails once loses nothing, and what was chosen meanwhile is added`() = runTest {
        var stored = places.take(2)
        var isLocked = true
        fun orLocked() = if (isLocked) throw StorageException(IOException()) else Unit
        val recent = RecentPlaces({ orLocked(); stored }, { orLocked(); stored = it })
        recent.add(places[5])
        assertEquals(listOf(places[5]), recent.all.first())
        assertEquals(places.take(2), stored)

        isLocked = false
        recent.add(places[6])
        assertEquals(listOf(6, 5, 0, 1).map { places[it] }, stored)

        isLocked = true
        assertFalse(recent.remove(places[5]))
        assertEquals(listOf(6, 5, 0, 1).map { places[it] }, recent.all.first())

        isLocked = false
        assertTrue(recent.remove(places[5]))
        assertEquals(listOf(6, 0, 1).map { places[it] }, recent.all.first())
    }
}
