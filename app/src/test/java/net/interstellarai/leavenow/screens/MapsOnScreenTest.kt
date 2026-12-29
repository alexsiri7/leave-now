package net.interstellarai.leavenow.screens

import net.interstellarai.leavenow.FakeTflSettings
import net.interstellarai.leavenow.FakeTown
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.map.LINES
import net.interstellarai.leavenow.map.darkMap
import net.interstellarai.leavenow.map.mapStyle
import net.interstellarai.leavenow.map.toCss
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.ui.lineColours
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

/** Scenarios of `openspec/specs/maps/spec.md`, by what the app gives MapLibre to draw. */
class MapsOnScreenTest : OnScreen() {
    private val journeyMap = "Map of the journey to Canary Wharf"

    private fun Point.toCoordinates() = Coordinates(latitude(), longitude())
    private fun Feature.path() = (geometry() as LineString).coordinates().map { it.toCoordinates() }

    @Test
    fun `a day's use - no request is for map data, and all go to TfL`() = notingOtherClients { others ->
        allowLocation(nearTestStop)
        open()
        goToStop("Canary Wharf")
        val map = map(journeyMap)
        map.moveByHand()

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

    /** Of a journey that walks to Angel, takes the Northern line to Bank and then the DLR. */
    private fun legs(): List<Feature> {
        allowLocation(nearTestStop)
        open()
        goToStop("Canary Wharf")
        // The walk all the way, which leaves sooner, is selected first.
        tap("Northern")
        val map = map(journeyMap)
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

    @Test
    @Config(qualifiers = "w360dp-h1600dp-night-xhdpi")
    fun `dark theme - the map of a journey uses the dark style`() {
        allowLocation(nearTestStop)
        open()
        goToStop("Canary Wharf")

        assertEquals(mapStyle(darkMap), map(journeyMap).styleJson)
    }
}
