package net.interstellarai.leavenow.stops

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.interstellarai.leavenow.storage.testCipher
import net.interstellarai.leavenow.tfl.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LeaveNowDatabaseTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val cipher = testCipher()

    private fun <T> withDatabase(use: suspend (LeaveNowDatabase) -> T): T {
        val database = LeaveNowDatabase.open(context, cipher) { CopyWithoutEncrypting }
        return runBlocking { use(database) }.also { database.close() }
    }

    /** Spelled out, not built from today's code: phones already hold databases in exactly this form. */
    @Test
    fun `stops saved by version 1 are unchanged, also once a place is saved`() {
        context.openOrCreateDatabase("leave-now.db", Context.MODE_PRIVATE, null).use { version1 ->
            version1.execSQL(
                "CREATE TABLE `saved_stop` (`naptanId` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                    "`latitude` REAL NOT NULL, `longitude` REAL NOT NULL, `mode` TEXT NOT NULL, " +
                    "`exactWalkSeconds` INTEGER, `entryOverheadSeconds` INTEGER NOT NULL, PRIMARY KEY(`naptanId`))",
            )
            version1.execSQL(
                "INSERT INTO saved_stop VALUES " +
                    "('a', 'A', 51.5, -0.1, 'BUS', 200, 0), " +
                    "('b', 'B', 51.5, -0.1, 'TUBE', NULL, 90), " +
                    "('c', 'C', 51.5, -0.1, 'OVERGROUND', NULL, 0), " +
                    "('d', 'D', 51.5, -0.1, 'ELIZABETH_LINE', NULL, 0), " +
                    "('e', 'E', 51.5, -0.1, 'DLR', NULL, 0)",
            )
            version1.version = 1
        }

        val expected = listOf(
            SavedStop("a", "A", 51.5, -0.1, TransportMode.BUS, 200, 0),
            SavedStop("b", "B", 51.5, -0.1, TransportMode.TUBE, null, 90),
            SavedStop("c", "C", 51.5, -0.1, TransportMode.OVERGROUND, null, 0),
            SavedStop("d", "D", 51.5, -0.1, TransportMode.ELIZABETH_LINE, null, 0),
            SavedStop("e", "E", 51.5, -0.1, TransportMode.DLR, null, 0),
        )
        val place = SavedPlace("home", "Home", "12 EXAMPLE ROAD, Camden (London)", 51.5402, -0.1431)

        withDatabase {
            assertEquals(expected, it.savedStops().observeAll().first())
            assertEquals(SaveResult.Saved, SavedPlaces(it.savedPlaces(), it::isEncrypted).save(place))
        }
        withDatabase {
            assertEquals(expected, it.savedStops().observeAll().first())
            assertEquals(listOf(place), it.savedPlaces().observeAll().first())
        }
    }

    /** Spelled out for the same reason. */
    @Test
    fun `stops and places saved by version 2 are unchanged, also once a time to get out is changed`() {
        context.openOrCreateDatabase("leave-now.db", Context.MODE_PRIVATE, null).use { version2 ->
            version2.execSQL(
                "CREATE TABLE `saved_stop` (`naptanId` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                    "`latitude` REAL NOT NULL, `longitude` REAL NOT NULL, `mode` TEXT NOT NULL, " +
                    "`exactWalkSeconds` INTEGER, `entryOverheadSeconds` INTEGER NOT NULL, PRIMARY KEY(`naptanId`))",
            )
            version2.execSQL(
                "CREATE TABLE `saved_place` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `address` TEXT NOT NULL, " +
                    "`latitude` REAL NOT NULL, `longitude` REAL NOT NULL, PRIMARY KEY(`id`))",
            )
            version2.execSQL("INSERT INTO saved_stop VALUES ('a', 'A', 51.5, -0.1, 'BUS', 200, 0)")
            version2.execSQL("INSERT INTO saved_place VALUES ('work', 'Work', '34 SAMPLE STREET', 51.514, -0.139)")
            version2.version = 2
        }
        val stops = listOf(SavedStop("a", "A", 51.5, -0.1, TransportMode.BUS, 200, 0))
        val places = listOf(SavedPlace("work", "Work", "34 SAMPLE STREET", 51.514, -0.139))

        withDatabase {
            assertEquals(stops, it.savedStops().observeAll().first())
            assertEquals(places, it.savedPlaces().observeAll().first())
            SavedPlaces(it.savedPlaces(), it::isEncrypted).changeTimeToGetOut("work", -5)
        }
        withDatabase {
            assertEquals(stops, it.savedStops().observeAll().first())
            assertEquals(places, it.savedPlaces().observeAll().first())
            assertEquals(mapOf("work" to 5), SavedPlaces(it.savedPlaces(), it::isEncrypted).timesToGetOut.first())
        }
    }

    @Test
    fun `a removed place forgets its time to get out, and one with a new address keeps it`() = withDatabase {
        val places = SavedPlaces(it.savedPlaces(), it::isEncrypted)
        val home = SavedPlace("home", "Home", "12 EXAMPLE ROAD", 51.5362, -0.1033)
        places.save(home)
        places.changeTimeToGetOut("home", 4)
        places.changeTimeToGetOut(EVERYWHERE_ELSE, 1)

        places.save(home.copy(address = "34 SAMPLE STREET"))
        assertEquals(mapOf("home" to 7, EVERYWHERE_ELSE to 11), places.timesToGetOut.first())
        places.remove("home")
        assertEquals(mapOf(EVERYWHERE_ELSE to 11), places.timesToGetOut.first())
    }
}
