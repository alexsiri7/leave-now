package net.interstellarai.leavenow.screens

import androidx.compose.ui.unit.Density
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.map.RecordedMap
import net.interstellarai.leavenow.map.toCss
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.ui.lineColours
import net.interstellarai.leavenow.ui.mapBehindPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Scenarios of `openspec/specs/maps/spec.md`, by what the app gives MapLibre to draw. */
class MapsOnScreenTest : OnScreen() {
    private val savedStops = "Map of your saved stops"

    @Before
    fun haveBus() = letBusesArrive("73" to 600)

    private fun openSavedStopsWithOne() {
        open()
        openSavedStops()
        saveStop("Test Stop")
    }

    private fun Point.toCoordinates() = Coordinates(latitude(), longitude())
    private fun RecordedMap.points(source: String) = features(source).map { (it.geometry() as Point).toCoordinates() }
    private fun Feature.path() = (geometry() as LineString).coordinates().map { it.toCoordinates() }

    @Test
    fun `a day's use - no request is for map data, and all go to TfL`() {
        allowLocation(nearTestStop)
        openSavedStopsWithOne()
        val map = map(savedStops)
        map.moveByHand()
        tap("Test Stop")
        find("Edit stop")
        goBack()
        goBack()
        goToStop("Canary Wharf")

        val sources = Regex("[a-z]+://[^\"]*").findAll(map.styleJson!!).map { it.value }.toList()
        assertTrue("$sources", sources.any { it.endsWith(".pmtiles") })
        assertEquals(emptyList<String>(), sources.filterNot { it.startsWith("asset://") || it.startsWith("pmtiles://asset://") })
        assertTrue(journeyRequests().isNotEmpty())
        assertEquals(setOf("https://api.tfl.gov.uk"), app.requests.map { "${it.protocol.name}://${it.host}" }.toSet())
    }

    @Test
    fun `opening a stop from the map - its departures open`() {
        openSavedStopsWithOne()
        val map = map(savedStops)
        waitFor("the stop on the map") { map.points("markers") == listOf(testStop) }

        map.tap(testStop)
        find("Edit stop")
        find("Victoria")
    }

    @Test
    fun `location refused - the saved stops are on the map, without the user's position`() {
        tell("position", "${nearTestStop.latitude},${nearTestStop.longitude}")
        openSavedStopsWithOne()
        val map = map(savedStops)
        waitFor("the stop on the map") { map.points("markers") == listOf(testStop) }
        // Longer than the app takes to read a position.
        find("Victoria")
        assertEquals(emptyList<Coordinates>(), map.points("position"))

        // Otherwise a position that never shows would pass for one that is left out.
        allowLocation(nearTestStop)
        open()
        openSavedStops()
        val allowed = map(savedStops)
        waitFor("the position on the map") { allowed.points("position") == listOf(nearTestStop) }
    }

    /** With the walk to the test stop from [position] on it. */
    private fun mapOfWalk(position: Coordinates): RecordedMap {
        allowLocation(position)
        openSavedStopsWithOne()
        tap("Test Stop")
        val map = map("Map of the walk to Test Stop")
        waitFor("the walk on the map") {
            map.points("position") == listOf(position) && map.points("markers") == listOf(testStop) &&
                map.features("lines").isNotEmpty()
        }
        return map
    }

    private fun RecordedMap.walk() = features("lines").single()

    @Test
    fun `TfL gives no path - a straight line joins the position and the stop, and looks different from a path`() {
        tell("no_path", "walking")
        val walk = mapOfWalk(nearTestStop).walk()

        assertEquals("Dashes", walk.getStringProperty("look"))
        assertEquals(listOf(nearTestStop, testStop), walk.path())
    }

    @Test
    fun `a long walk - the map shows the position, the stop and TfL's path between them`() {
        val southKensington = Coordinates(51.4950, -0.1700)
        val map = mapOfWalk(southKensington)

        assertEquals("Dots", map.walk().getStringProperty("look"))
        assertEquals(listOf(southKensington, testStop), map.walk().path().run { listOf(first(), last()) })
        for (place in map.walk().path()) waitFor("$place clear of what lies over the map") { map.clearlyShows(place) }
    }

    @Test
    fun `too far away for the whole walk - the map shows the stop`() {
        val map = mapOfWalk(position = Coordinates(55.9533, -3.1883))

        waitFor("the stop clear of what lies over the map") { map.clearlyShows(testStop) }
    }

    /** Below the buttons at the top, and above the panel. */
    private fun RecordedMap.clearlyShows(place: Coordinates): Boolean {
        val area = bounds("Map of the walk to Test Stop")
        val top = bounds("Back").bottom - area.top
        val bottom = area.height - with(Density(app)) { mapBehindPanel.toPx() }
        return onScreen(place)!!.let { it.x in 0f..area.width && it.y in top..bottom }
    }

    /** Of a journey that walks to Angel, takes the Northern line to Bank and then the DLR. */
    private fun legs(): List<Feature> {
        allowLocation(nearTestStop)
        open()
        goToStop("Canary Wharf")
        val map = map("Map of the journey to Canary Wharf")
        waitFor("three legs on the map") { map.features("lines").size == 3 }
        return map.features("lines")
    }

    private val angel = Coordinates(51.5322, -0.1058)
    private val bank = Coordinates(51.5133, -0.0886)

    @Test
    fun `two lines - the walk and each line's leg are drawn, each looking different`() {
        val legs = legs()

        assertEquals(listOf("Dots", "Solid", "Solid"), legs.map { it.getStringProperty("look") })
        val lines = listOf(TransportMode.TUBE to "Northern", TransportMode.DLR to "DLR")
        val colours = lines.map { (mode, name) -> lineColours(mode, name).background.toCss() }
        assertEquals(colours, legs.drop(1).map { it.getStringProperty("colour") })
        assertEquals(2, colours.distinct().size)
        legs.forEach { assertNotNull(it.path().getOrNull(2)) }
    }

    @Test
    fun `a leg without a path - it is a straight line that looks different, and the others follow their paths`() {
        tell("no_path", "northern")
        val legs = legs()

        assertEquals(listOf("Dots", "Dashes", "Solid"), legs.map { it.getStringProperty("look") })
        assertEquals(listOf(angel, bank), legs[1].path())
        assertTrue(Coordinates(51.52, -0.055) in legs[2].path())
    }
}
