package net.interstellarai.leavenow.map

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.ui.LineColours
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapContentTest {
    private val angel = Coordinates(51.5322, -0.1058)
    private val canaryWharf = Coordinates(51.5051, -0.0209)

    @Test
    fun `the camera shows every place`() {
        val camera = cameraAround(listOf(angel, canaryWharf))

        for (place in listOf(angel, canaryWharf)) {
            assertTrue(place.latitude > camera.southWest.latitude && place.latitude < camera.northEast.latitude)
            assertTrue(place.longitude > camera.southWest.longitude && place.longitude < camera.northEast.longitude)
        }
    }

    @Test
    fun `the camera shows the user's position only when it is near a stop`() {
        val around = listOf(angel, canaryWharf)
        val nearCanaryWharf = Coordinates(51.4900, -0.0209)
        val brighton = Coordinates(50.8225, -0.1372)

        assertEquals(nearCanaryWharf.latitude - 0.0023, cameraAround(around, nearCanaryWharf).southWest.latitude, 1e-9)
        assertEquals(cameraAround(around), cameraAround(around, brighton))
        assertEquals(cameraAround(around), cameraAround(around, null))
    }

    @Test
    fun `a marker and a line become GeoJSON with the longitude first`() {
        val red = Color(0xFFC81E1A)
        val label = MarkerLabel("73", LineColours(red, Color.White), note = "Leave in 2")
        assertEquals(
            Json.parseToJsonElement(
                """{"type": "FeatureCollection", "features": [{"type": "Feature",
                    "properties": {"colour": "#C81E1A", "index": 0, "label": "${label.imageId}"},
                    "geometry": {"type": "Point", "coordinates": [-0.1058, 51.5322]}}]}""",
            ),
            Json.parseToJsonElement(markersGeoJson(listOf(MapMarker(angel, red, label))).toJson()),
        )
        assertEquals(
            Json.parseToJsonElement(
                """{"type": "FeatureCollection", "features": [{"type": "Feature",
                    "properties": {"colour": "#000000", "look": "Dashes"},
                    "geometry": {"type": "LineString", "coordinates": [[-0.1058, 51.5322], [-0.0209, 51.5051]]}}]}""",
            ),
            Json.parseToJsonElement(
                linesGeoJson(listOf(MapLine(listOf(angel, canaryWharf), Color.Black, MapLine.Look.Dashes))).toJson(),
            ),
        )
    }

    @Test
    fun `only a line with an edge says so, because the style draws one for each that does`() {
        val line = MapLine(listOf(angel, canaryWharf), Color.Black, MapLine.Look.Solid)
        val features = linesGeoJson(listOf(line, line.copy(edge = Color.White))).features()!!

        assertEquals(listOf(null, "#FFFFFF"), features.map { it.getStringProperty("edge") })
    }

    @Test
    fun `names come with every line and marker they must not cover, and only when there are any`() {
        val bank = Coordinates(51.5133, -0.0886)
        val lines = listOf(MapLine(listOf(angel, bank, canaryWharf), Color.Black, MapLine.Look.Solid))
        val unnamed = MapMarker(bank, Color.Black, label = null)
        val markers = listOf(unnamed.copy(at = angel, name = "Angel"), unnamed, unnamed.copy(canaryWharf, name = "Wharf"))

        val features = namesGeoJson(markers, lines, position = bank).features()!!
        assertEquals(
            listOf("Angel" to "west", null to null, "Wharf" to "east", null to null, null to null),
            features.map { it.getStringProperty("name") to it.getStringProperty("side") },
        )
        assertEquals(
            listOf("Point", "Point", "Point", "LineString", "Point"),
            features.map { it.geometry()!!.type() },
        )
        assertEquals(0, namesGeoJson(listOf(unnamed), lines, position = bank).features()!!.size)
    }

    @Test
    fun `lines of different looks are dashed differently in both styles`() {
        for (colours in listOf(lightMap, darkMap)) {
            val layers = Json.parseToJsonElement(mapStyle(colours)).jsonObject["layers"]!!.jsonArray.map { it.jsonObject }
            val dashes = MapLine.Look.entries.map { look ->
                val filter = Json.parseToJsonElement("""["==", ["get", "look"], "$look"]""")
                layers.single { it["filter"] == filter }["paint"]!!.jsonObject["line-dasharray"]
            }
            assertEquals("$dashes", 3, dashes.distinct().size)
        }
    }

    @Test
    fun `both styles are valid JSON`() {
        for (colours in listOf(lightMap, darkMap)) Json.parseToJsonElement(mapStyle(colours))
    }
}
