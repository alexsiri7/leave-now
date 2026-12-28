package net.interstellarai.leavenow.screens

import android.content.Context
import androidx.compose.ui.test.hasText
import io.ktor.http.Url
import net.interstellarai.leavenow.stops.CopyWithoutEncrypting
import net.interstellarai.leavenow.stops.DatabaseEncryption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException

/** Scenarios of `openspec/specs/on-device-data/spec.md` about what is sent, and about saved places. */
class DataOnScreenTest : OnScreen() {
    @Before
    fun haveBusAndPosition() {
        letBusesArrive("73" to 600)
        allowLocation(nearTestStop)
    }

    @Test
    fun `opening the app - the position is sent neither for it, nor for the saved stops and their map`() {
        open()
        // This plans a journey there. Otherwise a position that this test cannot recognise would pass for one that is
        // not sent.
        setPlaceAndGo("Home", Address.EXAMPLE_ROAD)
        assertTrue(app.requests.any { it.has(nearTestStop) })
        open()
        openSavedStops()
        // An exact walk time would leave the app no reason to ask for the walk.
        saveStop("Test Stop", walkSeconds = null)

        val earlier = app.requests.size
        open()
        openSavedStops()
        val map = map("Map of your saved stops")
        find("Victoria")
        waitFor("the position on the map") { map.features("position").isNotEmpty() }
        map.moveByHand()
        passes(seconds = 5)
        find("Victoria")

        val sent = app.requests.drop(earlier)
        assertTrue(sent.isNotEmpty())
        assertEquals(emptyList<Url>(), sent.filter { it.has(nearTestStop) })
    }

    @Test
    fun `typing without searching - no request contains what was typed`() {
        fun requestsWithText() = app.requests.filter { "Exam" in it.decoded }
        open()
        type("12 Exam")
        // Longer than an app that searches while the user types would wait.
        passes(seconds = 5)
        // Clears the field.
        goBack()
        waitFor("the text to go") { nodes(hasText("12 Exam")).isEmpty() }
        assertEquals(emptyList<Url>(), requestsWithText())

        // Otherwise a text that this test cannot recognise would pass for one that is not sent.
        search("12 Exam")
        waitFor("a request with the text") { requestsWithText().isNotEmpty() }
    }

    @Test
    fun `looking at saved places - no request contains the address or the position of either`() {
        fun Url.isAbout(address: Address) = has(address.at) || address.isNamedIn(this)
        fun requestsAboutPlaces() =
            app.requests.filter { it.isAbout(Address.SAMPLE_STREET) || it.isAbout(Address.EXAMPLE_ROAD) }
        open()
        setPlaceAndGo("Work", Address.SAMPLE_STREET)
        open()
        setPlaceAndGo("Home", Address.EXAMPLE_ROAD)
        // Otherwise what this test cannot recognise would pass for what is not sent.
        assertTrue(requestsAboutPlaces().any { it.has(Address.EXAMPLE_ROAD.at) })

        val earlier = requestsAboutPlaces()
        open()
        findPart(Address.SAMPLE_STREET.shown)
        findPart(Address.EXAMPLE_ROAD.shown)
        passes(seconds = 5)
        assertEquals(earlier, requestsAboutPlaces())
    }

    @Test
    fun `database is still plain - a place is refused with the reason, and the saved stops still work`() {
        app.openOrCreateDatabase("leave-now.db", Context.MODE_PRIVATE, null).use { version1 ->
            version1.execSQL(
                "CREATE TABLE `saved_stop` (`naptanId` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                    "`latitude` REAL NOT NULL, `longitude` REAL NOT NULL, `mode` TEXT NOT NULL, " +
                    "`exactWalkSeconds` INTEGER, `entryOverheadSeconds` INTEGER NOT NULL, PRIMARY KEY(`naptanId`))",
            )
            version1.execSQL("INSERT INTO saved_stop VALUES ('490000129D', 'By the park', 51.5, -0.1, 'BUS', 240, 0)")
            version1.version = 1
        }
        app.encryption = object : DatabaseEncryption by CopyWithoutEncrypting {
            override fun copyEncrypted(plain: File, encrypted: File, key: ByteArray) = throw IOException("Disk full")
        }
        open()
        tryToAddPlace("Gym", Address.MOCK_LANE)
        findPart("This phone cannot store places safely")

        open()
        find("Work")
        assertFalse("Gym" in words())
        openStop("By the park")
        find("Victoria")
        find("Walk time 240 s, plus 60 s buffer.")
    }
}
