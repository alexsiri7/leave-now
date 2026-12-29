package net.interstellarai.leavenow.screens

import androidx.compose.ui.unit.Density
import net.interstellarai.leavenow.FakeTflSettings
import net.interstellarai.leavenow.FakeTown
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.map.LINES
import net.interstellarai.leavenow.map.MARKERS
import net.interstellarai.leavenow.map.POSITION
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
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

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
    fun `a day's use - no request is for map data, and all go to TfL`() = notingOtherClients { others ->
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
        assertEquals(emptyList<URI>(), others)
        assertEquals(setOf("https://api.tfl.gov.uk"), app.requests.map { "${it.protocol.name}://${it.host}" }.toSet())
    }

    /**
     * Gives [use] what clients other than the app's own for TfL ask for. Only those that ask Java for a proxy, as
     * OkHttp and HttpURLConnection do. MapLibre's native code does not run here.
     */
    private fun notingOtherClients(use: (others: List<URI>) -> Unit) {
        val asked = CopyOnWriteArrayList<URI>()
        val before = ProxySelector.getDefault()
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> {
                asked += uri
                return listOf(Proxy.NO_PROXY)
            }

            override fun connectFailed(uri: URI, address: SocketAddress, failure: IOException) = Unit
        })
        try {
            // Otherwise a selector that notes nothing would pass for an app that asks nothing.
            ProxySelector.getDefault().select(URI("https://noted.invalid/"))
            assertEquals(listOf("noted.invalid"), asked.map { it.host })
            asked.clear()
            use(asked)
        } finally {
            ProxySelector.setDefault(before)
        }
    }

    @Test
    fun `opening a stop from the map - its departures open`() {
        openSavedStopsWithOne()
        val map = map(savedStops)
        waitFor("the stop on the map") { map.points(MARKERS) == listOf(testStop) }

        map.tap(testStop)
        find("Edit stop")
        find("Victoria")
    }

    @Test
    fun `location refused - the saved stops are on the map, without the user's position`() {
        tell(FakeTflSettings.POSITION, FakeTflSettings.position(nearTestStop.latitude, nearTestStop.longitude))
        openSavedStopsWithOne()
        val map = map(savedStops)
        waitFor("the stop on the map") { map.points(MARKERS) == listOf(testStop) }
        // Longer than the app takes to read a position.
        find("Victoria")
        assertEquals(emptyList<Coordinates>(), map.points(POSITION))

        // Otherwise a position that never shows would pass for one that is left out.
        allowLocation(nearTestStop)
        open()
        openSavedStops()
        val allowed = map(savedStops)
        waitFor("the position on the map") { allowed.points(POSITION) == listOf(nearTestStop) }
    }

    /** With the walk to the test stop from [position] on it. */
    private fun mapOfWalk(position: Coordinates): RecordedMap {
        allowLocation(position)
        openSavedStopsWithOne()
        tap("Test Stop")
        val map = map("Map of the walk to Test Stop")
        waitFor("the walk on the map") {
            map.points(POSITION) == listOf(position) && map.points(MARKERS) == listOf(testStop) &&
                map.features(LINES).isNotEmpty()
        }
        return map
    }

    private fun RecordedMap.walk() = features(LINES).single()

    @Test
    fun `TfL gives no path - a straight line joins the position and the stop, and looks different from a path`() {
        tell(FakeTflSettings.NO_PATH, "walking")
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
        // The walk all the way, which leaves sooner, is selected first.
        tap("Northern")
        val map = map("Map of the journey to Canary Wharf")
        waitFor("three legs on the map") { map.features(LINES).size == 3 }
        return map.features(LINES)
    }

    private val angel = FakeTown.angel.at
    private val bank = FakeTown.bank.at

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
        tell(FakeTflSettings.NO_PATH, "northern")
        val legs = legs()

        assertEquals(listOf("Dots", "Dashes", "Solid"), legs.map { it.getStringProperty("look") })
        assertEquals(listOf(angel, bank), legs[1].path())
        assertTrue(FakeTown.dlrBend in legs[2].path())
    }
}
