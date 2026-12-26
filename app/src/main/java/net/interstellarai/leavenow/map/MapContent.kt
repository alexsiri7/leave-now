package net.interstellarai.leavenow.map

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import net.interstellarai.leavenow.location.Coordinates
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** The area that a map opens on. It shows at least this much, whatever its shape. */
data class MapCamera(val southWest: Coordinates, val northEast: Coordinates)

data class MapMarker(val at: Coordinates, val colour: Color)

data class MapLine(val path: List<Coordinates>, val colour: Color, val dashed: Boolean = false)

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

internal fun markersGeoJson(markers: List<MapMarker>): FeatureCollection = FeatureCollection.fromFeatures(
    markers.map { marker ->
        Feature.fromGeometry(marker.at.toPoint()).apply { addStringProperty(COLOUR, marker.colour.toCss()) }
    },
)

internal fun linesGeoJson(lines: List<MapLine>): FeatureCollection = FeatureCollection.fromFeatures(
    lines.map { line ->
        Feature.fromGeometry(LineString.fromLngLats(line.path.map { it.toPoint() })).apply {
            addStringProperty(COLOUR, line.colour.toCss())
            addBooleanProperty(DASHED, line.dashed)
        }
    },
)

private fun Coordinates.toPoint() = Point.fromLngLat(longitude, latitude)
