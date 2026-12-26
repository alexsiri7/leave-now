package net.interstellarai.leavenow.map

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.Json
import net.interstellarai.leavenow.location.Coordinates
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
    fun `a marker and a line become GeoJSON with the longitude first`() {
        assertEquals(
            Json.parseToJsonElement(
                """{"type": "FeatureCollection", "features": [{"type": "Feature",
                    "properties": {"colour": "#C81E1A"},
                    "geometry": {"type": "Point", "coordinates": [-0.1058, 51.5322]}}]}""",
            ),
            Json.parseToJsonElement(markersGeoJson(listOf(MapMarker(angel, Color(0xFFC81E1A)))).toJson()),
        )
        assertEquals(
            Json.parseToJsonElement(
                """{"type": "FeatureCollection", "features": [{"type": "Feature",
                    "properties": {"colour": "#000000", "dashed": true},
                    "geometry": {"type": "LineString", "coordinates": [[-0.1058, 51.5322], [-0.0209, 51.5051]]}}]}""",
            ),
            Json.parseToJsonElement(
                linesGeoJson(listOf(MapLine(listOf(angel, canaryWharf), Color.Black, dashed = true))).toJson(),
            ),
        )
    }

    @Test
    fun `both styles are valid JSON`() {
        for (colours in listOf(lightMap, darkMap)) Json.parseToJsonElement(mapStyle(colours))
    }
}
