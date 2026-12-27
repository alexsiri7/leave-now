package net.interstellarai.leavenow.devicetest

import android.graphics.Point
import android.graphics.PointF
import androidx.test.uiautomator.By
import net.interstellarai.leavenow.devicetest.Phone.Companion.waitFor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import java.util.regex.Pattern

/** One test for each scenario of `openspec/specs/maps/spec.md`, by its name. */
class MapsTest {
    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ExpectedToFailRule()).around(Phone.timeLimit())

    private val phone = Phone()
    private val trip = Trip(phone)

    /** The first words in the panel over the map of the saved stops and of the stop. */
    private val stopName = Pattern.compile("Test Stop")
    private val nearTestStop = Position(51.4975, -0.1040)

    @Before
    fun startAfresh() {
        phone.startAfresh()
        phone.letBusesArrive("73" to 600)
    }

    @After
    fun stop() = phone.startAfresh()

    private fun openAppWithSavedStop() {
        phone.openApp()
        phone.saveStop("Test Stop", walkSeconds = 240)
    }

    private fun openSavedStopsWithOne() {
        trip.openSavedStops()
        phone.saveStop("Test Stop", walkSeconds = 240)
    }

    @Test
    @ExpectedToFail("#113")
    fun noNetwork() {
        // Before the app first opens, so that it cannot have stored a map from elsewhere.
        phone.useAirplaneMode()
        openSavedStopsWithOne()
        phone.loseNetwork()
        trip.reopenSavedStops()

        phone.expectOnMap("streets around the stop", stopName) { map ->
            map.takeIf { it.isStreetMap() && it.blob(Ink.RED) != null }
        }
    }

    @Test
    fun aDaysUse() {
        phone.allowLocation()
        phone.setPosition(nearTestStop)
        openAppWithSavedStop()
        // Otherwise requests that are never noted would pass for none.
        waitFor("a request outside the app's client for TfL to be noted") { OUTSIDE_TFL in requestedHosts() }
        val map = phone.expectOnMap("streets", stopName) { map -> map.area.takeIf { map.isStreetMap() } }
        phone.swipeAcross(map)
        phone.openStop("Test Stop")
        phone.goBack()
        phone.planJourney()

        val requests = phone.requests()
        assertTrue("$requests", requests.any { it.path.orEmpty().startsWith("/Journey/") })
        assertEquals(setOf("api.tfl.gov.uk", OUTSIDE_TFL), requestedHosts())
    }

    private fun requestedHosts() = phone.requests().map { it.host }.toSet()

    @Test
    fun findingTheCredit() {
        openAppWithSavedStop()
        phone.expect(By.pkg(APP).desc(Redesign.map))
        phone.expect(By.pkg(APP).desc(Redesign.MAP_INFORMATION)).click()
        phone.expect(By.pkg(APP).textContains("OpenStreetMap"))
    }

    @Test
    fun openingAStopFromTheMap() {
        openAppWithSavedStop()
        val stop = phone.expectOnMap("the stop", stopName) { it.blob(Ink.RED) }
        phone.tapAt(Point(stop.centerX(), stop.centerY()))

        phone.expectWords(Pattern.compile("Edit stop"))
        phone.expectWords(Pattern.compile("Victoria"))
    }

    @Test
    @ExpectedToFail("#113")
    fun locationRefused() {
        phone.setPosition(nearTestStop)
        openSavedStopsWithOne()
        trip.reopenSavedStops()
        val map = phone.expectOnMap("the stop", stopName) { map -> map.takeIf { it.blob(Ink.RED) != null } }
        assertNull("The position is on the map", map.spot(Ink.BLUE))

        // Otherwise a position that this test cannot recognise would pass for one that is not there.
        phone.allowLocation()
        trip.reopenSavedStops()
        phone.expectOnMap("the position", stopName) { it.spot(Ink.BLUE) }
    }

    @Test
    fun tflGivesNoPath() {
        phone.allowLocation()
        phone.setPosition(nearTestStop)
        openAppWithSavedStop()
        // TfL's path is straight here, so only its look can tell it from the line that stands in for it.
        phone.openStop("Test Stop")
        val path = walkOnMap()

        phone.leaveOutPathOf("walking")
        phone.restartApp()
        phone.openStop("Test Stop")
        assertDifferent("the walk without a path", walkOnMap(), "a street path", path)
    }

    @Test
    fun aLongWalk() {
        val southKensington = Position(51.4950, -0.1700)
        phone.allowLocation()
        phone.setPosition(southKensington)
        openAppWithSavedStop()
        phone.openStop("Test Stop")

        walkOnMap()
    }

    @Test
    fun tooFarAwayForTheWholeWalk() {
        val edinburgh = Position(55.9533, -3.1883)
        phone.allowLocation()
        phone.setPosition(edinburgh)
        openAppWithSavedStop()
        phone.openStop("Test Stop")
        // Until the position is known, the map shows the stop anyway.
        phone.expectWords(Pattern.compile("Map of the walk to Test Stop"))

        phone.expectOnMap("the stop", stopName) { it.spot(Ink.RED) }
    }

    private fun walkOnMap() = phone.expectOnMap("a line from the position to the stop", stopName) { map ->
        val here = map.spot(Ink.BLUE)
        val stop = map.spot(Ink.RED)
        if (here == null || stop == null) null else map.lineStyle(PointF(here), PointF(stop))
    }

    @Test
    fun twoLines() {
        val drawn = planAndSelectJourney()

        assertDifferent("the walk", drawn.walk, "the Northern line", drawn.northern)
        assertDifferent("the walk", drawn.walk, "the DLR", drawn.dlrToBend)
        assertDifferent("the Northern line", drawn.northern, "the DLR", drawn.dlrToBend)
    }

    @Test
    fun aLegWithoutAPath() {
        val withPath = planAndSelectJourney()

        phone.leaveOutPathOf("northern")
        phone.restartApp()
        // The DLR's path bends, so finding both parts of it again shows that this leg still follows its path.
        val without = selectedJourneyOnMap()
        assertDifferent("the leg without a path", without.northern, "its path", withPath.northern)
    }

    private fun planAndSelectJourney(): DrawnJourney {
        phone.allowLocation()
        phone.setPosition(DrawnJourney.start)
        openAppWithSavedStop()
        return selectedJourneyOnMap()
    }

    private fun selectedJourneyOnMap(): DrawnJourney {
        phone.planJourney()
        phone.selectJourney()
        return phone.expectOnMap("every leg of the journey", Pattern.compile("Leave .*"), DrawnJourney::on)
    }

    private fun assertDifferent(one: String, style: LineStyle, other: String, otherStyle: LineStyle) =
        assertTrue("$one looks like $other: $style, $otherStyle", style.looksDifferentFrom(otherStyle))

    private companion object {
        /** The test's app asks this host for something each time it starts, with an HTTP client of its own. */
        const val OUTSIDE_TFL = "outside-tfl.invalid"
    }
}

/** How each leg of the journey that the test's TfL plans is drawn. */
private class DrawnJourney(
    val walk: LineStyle,
    val northern: LineStyle,
    val dlrToBend: LineStyle,
    val dlrFromBend: LineStyle,
) {
    companion object {
        /** Far enough west of Angel for a small screen to show several dots or dashes of the walk. */
        val start = Position(51.5300, -0.1550)
        private val angel = Position(51.5322, -0.1058)
        private val bank = Position(51.5133, -0.0886)
        private val dlrBend = Position(51.5200, -0.0550)
        private val canaryWharf = Position(51.5051, -0.0209)

        /** Null unless every leg is drawn between its ends. */
        fun on(map: Picture): DrawnJourney? {
            val here = map.spot(Ink.BLUE) ?: return null
            val dlr = map.blob(Ink.TEAL) ?: return null
            // What marks the two stations covers both ends of the line alike, so its middle is still exact.
            val dlrMiddle = (bank.longitude + canaryWharf.longitude) / 2
            val pixelsPerDegree = (dlr.exactCenterX() - here.x) / (dlrMiddle - start.longitude)
            val projection = Projection(start, here, pixelsPerDegree)
            fun leg(from: Position, to: Position) = map.lineStyle(projection.toScreen(from), projection.toScreen(to))
            return DrawnJourney(
                walk = leg(start, angel) ?: return null,
                northern = leg(angel, bank) ?: return null,
                dlrToBend = leg(bank, dlrBend) ?: return null,
                dlrFromBend = leg(dlrBend, canaryWharf) ?: return null,
            )
        }
    }
}
