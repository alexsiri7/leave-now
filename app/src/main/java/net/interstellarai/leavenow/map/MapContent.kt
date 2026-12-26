package net.interstellarai.leavenow.map

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import net.interstellarai.leavenow.location.Coordinates

/** The area that a map opens on. It shows at least this much, whatever its shape. */
data class MapCamera(val southWest: Coordinates, val northEast: Coordinates)

data class MapMarker(val at: Coordinates, val colour: Color)

data class MapLine(val path: List<Coordinates>, val colour: Color, val dashed: Boolean = false)

/** What the map data covers, as cut by `scripts/make-map.sh`. */
internal val mappedArea = MapCamera(Coordinates(51.22, -1.00), Coordinates(51.74, 0.36))

private val centralLondon = Coordinates(51.5074, -0.1278)

/** About 250 metres each way, which leaves the names of the streets around a single place readable. */
private const val MARGIN_LATITUDE = 0.0023
private const val MARGIN_LONGITUDE = 0.0036

/** Around all of [places], or central London when there are none. */
fun cameraAround(places: List<Coordinates>): MapCamera {
    val shown = places.ifEmpty { listOf(centralLondon) }
    return MapCamera(
        Coordinates(
            shown.minOf { it.latitude } - MARGIN_LATITUDE,
            shown.minOf { it.longitude } - MARGIN_LONGITUDE,
        ),
        Coordinates(
            shown.maxOf { it.latitude } + MARGIN_LATITUDE,
            shown.maxOf { it.longitude } + MARGIN_LONGITUDE,
        ),
    )
}

internal fun Color.toCss() = "#%06X".format(toArgb() and 0xFFFFFF)

internal fun markersGeoJson(markers: List<MapMarker>) = geoJson(markers) { marker ->
    putJsonObject("properties") { put("colour", marker.colour.toCss()) }
    putJsonObject("geometry") {
        put("type", "Point")
        putJsonArray("coordinates") { addPosition(marker.at) }
    }
}

internal fun linesGeoJson(lines: List<MapLine>) = geoJson(lines) { line ->
    putJsonObject("properties") {
        put("colour", line.colour.toCss())
        put("dashed", line.dashed)
    }
    putJsonObject("geometry") {
        put("type", "LineString")
        putJsonArray("coordinates") { line.path.forEach { addJsonArray { addPosition(it) } } }
    }
}

private fun <T> geoJson(items: List<T>, feature: JsonObjectBuilder.(T) -> Unit): JsonObject = buildJsonObject {
    put("type", "FeatureCollection")
    putJsonArray("features") {
        items.forEach { addJsonObject { put("type", "Feature"); feature(it) } }
    }
}

/** GeoJSON puts the longitude first. */
private fun JsonArrayBuilder.addPosition(at: Coordinates) {
    add(at.longitude)
    add(at.latitude)
}
