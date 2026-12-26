package net.interstellarai.leavenow.map

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.ui.LineColours
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** The area that a map opens on. It shows at least this much, whatever its shape. */
data class MapCamera(val southWest: Coordinates, val northEast: Coordinates)

/**
 * [label] is drawn above the marker, where there is room for it. [name] is what the place is called, drawn beside the
 * marker where it covers no line.
 */
internal data class MapMarker(
    val at: Coordinates,
    val colour: Color,
    val label: MarkerLabel?,
    val name: String? = null,
)

/** A line's badge, and beside it what else there is to say. */
internal data class MarkerLabel(val badge: String, val badgeColours: LineColours, val note: String?) {
    /** The same for equal labels only. */
    val imageId get() = toString()
}

/** [edge] is drawn on both sides, for a [colour] that can be close to that of the map. */
data class MapLine(val path: List<Coordinates>, val colour: Color, val look: Look, val edge: Color? = null) {
    enum class Look {
        /** A ride along its path. */
        Solid,

        /** A walk along the streets. */
        Dots,

        /** A straight line in place of a path that is not known. */
        Dashes,
    }
}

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

/** Further away than this, the user's position would leave the places around it too small to tell apart. */
private const val NEAR_METRES = 2_000

/** Around all of [places], and [position] when it is near one of them. */
fun cameraAround(places: List<Coordinates>, position: Coordinates?): MapCamera {
    val isNear = position != null && places.any { it.straightLineMetresTo(position) <= NEAR_METRES }
    return cameraAround(if (isNear) places + position else places)
}

internal fun Color.toCss() = "#%06X".format(toArgb() and 0xFFFFFF)

internal fun markersGeoJson(markers: List<MapMarker>): FeatureCollection = FeatureCollection.fromFeatures(
    markers.mapIndexed { index, marker ->
        Feature.fromGeometry(marker.at.toPoint()).apply {
            addStringProperty(COLOUR, marker.colour.toCss())
            addNumberProperty(INDEX, index)
            marker.label?.let { addStringProperty(LABEL, it.imageId) }
        }
    },
)

internal fun positionGeoJson(position: Coordinates?): FeatureCollection =
    FeatureCollection.fromFeatures(listOfNotNull(position?.let { Feature.fromGeometry(it.toPoint()) }))

internal fun linesGeoJson(lines: List<MapLine>): FeatureCollection = FeatureCollection.fromFeatures(
    lines.map { line ->
        Feature.fromGeometry(line.toLineString()).apply {
            addStringProperty(COLOUR, line.colour.toCss())
            addStringProperty(LOOK, line.look.name)
            line.edge?.let { addStringProperty(EDGE, it.toCss()) }
        }
    },
)

/** The names of [markers], and everything that they must keep clear of. Empty when no marker has a name. */
internal fun namesGeoJson(
    markers: List<MapMarker>,
    lines: List<MapLine>,
    position: Coordinates?,
): FeatureCollection {
    if (markers.none { it.name != null }) return FeatureCollection.fromFeatures(emptyList())
    val middle = (markers.minOf { it.at.longitude } + markers.maxOf { it.at.longitude }) / 2
    val places = markers.map { marker ->
        Feature.fromGeometry(marker.at.toPoint()).apply {
            if (marker.name != null) {
                addStringProperty(NAME, marker.name)
                addStringProperty(COLOUR, marker.colour.toCss())
                addStringProperty(SIDE, if (marker.at.longitude <= middle) WEST else EAST)
            }
        }
    }
    val ways = lines.map { Feature.fromGeometry(it.toLineString()) }
    return FeatureCollection.fromFeatures(
        places + ways + listOfNotNull(position?.let { Feature.fromGeometry(it.toPoint()) }),
    )
}

private fun MapLine.toLineString() = LineString.fromLngLats(path.map { it.toPoint() })

private fun Coordinates.toPoint() = Point.fromLngLat(longitude, latitude)
