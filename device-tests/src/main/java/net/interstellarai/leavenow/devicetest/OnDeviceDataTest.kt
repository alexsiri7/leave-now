package net.interstellarai.leavenow.devicetest

import android.net.Uri
import androidx.test.uiautomator.By
import net.interstellarai.leavenow.devicetest.Phone.Companion.waitFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import java.util.regex.Pattern
import kotlin.math.abs

/**
 * One test for each scenario of "The position is sent only for a walk or a journey", "An address is sent only for a
 * search or a journey" and "Saved places are stored encrypted" in `openspec/specs/on-device-data/spec.md`, by its name,
 * but for "Following ends", which is in [JourneyFollowingTest].
 */
class OnDeviceDataTest {
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ExpectedToFailRule()).around(Phone.timeLimit())

    private val phone = Phone()
    private val trip = Trip(phone)
    private val planner = JourneyPlanner(phone)

    /** Not where a stop is, because the app may send that. */
    private val position = Position(51.4975, -0.1040)

    private val versionOneStops = listOf(
        VersionOneStop("490000129D", "Test Stop", Position(51.5, -0.1), exactWalkSeconds = 240, 0),
        VersionOneStop("490000130X", "By the park", Position(51.503, -0.095), exactWalkSeconds = null, 45),
    )

    @Before
    fun startAfresh() {
        phone.startAfresh()
        phone.letBusesArrive("73" to 600)
        phone.allowLocation()
        phone.setPosition(position)
    }

    @After
    fun stop() = phone.startAfresh()

    @Test
    fun openingTheApp() {
        trip.open()
        // This plans a journey there. Otherwise a position that this test cannot recognise would pass for one that is
        // not sent.
        trip.setPlace("Home", Address.EXAMPLE_ROAD)
        waitFor("the position to be noted in a request") { phone.requests().any { it.contains(position) } }
        trip.showSavedStops()
        // An exact walk time would leave the app no reason to ask for the walk.
        phone.saveStop("Test Stop", walkSeconds = null)
        var earlier = 0
        trip.reopenSavedStops { earlier = phone.requests().size }
        val map = streetsOnMap()
        phone.swipeAcross(map)
        streetsOnMap()

        val sent = phone.requests().drop(earlier).filter { it.contains(position) }
        assertEquals("Requests with the position", emptyList<Uri>(), sent)
    }

    private fun streetsOnMap() =
        phone.expectOnMap("streets", Pattern.compile("Test Stop")) { map -> map.area.takeIf { map.isStreetMap() } }

    /** However many decimals it has. */
    private fun Uri.contains(position: Position): Boolean {
        val numbers = Regex("""-?\d+\.\d+""").findAll(Uri.decode(toString())).map { it.value.toDouble() }.toList()
        return listOf(position.latitude, position.longitude).all { part -> numbers.any { abs(it - part) < 0.001 } }
    }

    @Test
    @ExpectedToFail("#118")
    fun readingTheExplanation() {
        phone.openApp()
        phone.openLocationSettings()

        // The walk, the journey and following one count only from the sentence that names TfL. An earlier one may say
        // when the app reads the position without sending it.
        val tflGetsIt = Pattern.compile(
            """(?is)(?=.*\b(where you are|current location)\b)(.*\.\s)?""" +
                """(?=[^.]*\bTfL\b)(?=.*\bwalk\b[^.]*\bstop\b)(?=.*\bjourney\b)(?=.*\bfollow).*""",
        )
        phone.expectWords(tflGetsIt)
    }

    @Test
    fun typingWithoutSearching() {
        phone.openApp()
        planner.open()
        phone.find(By.clazz("android.widget.EditText")).text = "12 Exam"
        Thread.sleep(5_000) // Longer than an app that searches while the user types would wait.
        // Clears the field.
        phone.goBack()
        waitFor("the text to go") { !phone.shows("12 Exam") }
        planner.open()
        assertEquals("Requests with the text", emptyList<Uri>(), requestsWith("Exam"))

        // Otherwise a text that this test cannot recognise would pass for one that is not sent.
        planner.search("12 Exam")
        waitFor("the text to be noted in a request") { requestsWith("Exam").isNotEmpty() }
    }

    private fun requestsWith(text: String) = phone.requests().filter { text in Uri.decode(it.toString()) }

    @Test
    fun lookingAtSavedPlaces() {
        phone.openApp()
        planner.open()
        planner.setPlaceAndGo("Work", Address.SAMPLE_STREET)
        planner.startAgain()
        planner.setPlaceAndGo("Home", Address.EXAMPLE_ROAD)
        // Otherwise what this test cannot recognise would pass for what is not sent.
        waitFor("Home to be noted in a request") { phone.requests().any { it.contains(Address.EXAMPLE_ROAD) } }
        var earlier = 0
        phone.restartApp { earlier = phone.requests().size }

        planner.open()
        phone.expect("Home and Work") { phone.wordsInList().takeIf { "Home" in it && "Work" in it } }

        val sent = phone.requests().drop(earlier)
            .filter { it.contains(Address.EXAMPLE_ROAD) || it.contains(Address.SAMPLE_STREET) }
        assertEquals("Requests with a saved place", emptyList<Uri>(), sent)
    }

    private fun Uri.contains(address: Address) =
        contains(address.position) || address.typed.substringBeforeLast(' ') in Uri.decode(toString()).replace('+', ' ')

    @Test
    fun updatingFromAVersionWithoutSavedPlaces() {
        openWithVersionOneStops()
        planner.open()
        planner.setPlaceAndGo("Home", Address.EXAMPLE_ROAD)

        assertVersionOneStopsAreUnchanged()
    }

    @Test
    fun databaseIsStillPlain() {
        phone.preventDatabaseEncryption()
        openWithVersionOneStops()
        check(phone.databaseIsPlain) { "The app encrypted the database" }
        planner.open()
        planner.tryToAddPlace("Gym", Address.MOCK_LANE)
        phone.expectWords(PlannerWords.notStoredSafely)

        phone.restartApp()
        planner.open()
        val offered = phone.expect("Home and Work") {
            phone.wordsInList().takeIf { "Home" in it && "Work" in it }
        }
        assertFalse("Gym is offered", "Gym" in offered)
        assertVersionOneStopsAreUnchanged()
    }

    private fun openWithVersionOneStops() {
        phone.installDatabase(versionOneDatabase(versionOneStops))
        phone.openApp()
        phone.showSavedStops()
        versionOneStops.forEach { phone.find(By.text(it.name)) }
        phone.goBack()
    }

    private fun assertVersionOneStopsAreUnchanged() {
        for (stop in versionOneStops) {
            phone.restartApp()
            phone.openStop(stop.name)
            assertEquals(stop.fields, phone.savedFields())
        }
    }

    @Test
    fun placesCannotBeUnlocked() {
        phone.openApp()
        planner.open()
        planner.setPlaceAndGo("Home", Address.EXAMPLE_ROAD)
        phone.restartApp(whileStopped = phone::hideDatabaseKey)
        planner.open()
        phone.expectWords(PlannerWords.placesNotRead)
        assertFalse("Home and Work are offered", phone.shows("Home") || phone.shows("Work"))

        phone.restartApp(whileStopped = phone::restoreDatabaseKey)
        planner.open()
        planner.goToSavedPlace("Home")
        val end = planner.requests().last().to
        assertTrue("$end", end.isNear(Address.EXAMPLE_ROAD.position))
    }
}
