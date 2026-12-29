package net.interstellarai.leavenow.map

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import net.interstellarai.leavenow.location.Coordinates
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

fun Color.toCss() = "#%06X".format(toArgb() and 0xFFFFFF)

fun markersGeoJson(markers: List<MapMarker>): FeatureCollection = FeatureCollection.fromFeatures(
    markers.map { marker ->
        Feature.fromGeometry(marker.at.toPoint()).apply {
            addStringProperty(COLOUR, marker.colour.toCss())
            marker.label?.let { addStringProperty(LABEL, it.imageId) }
        }
    },
)

fun positionGeoJson(position: Coordinates?): FeatureCollection =
    FeatureCollection.fromFeatures(listOfNotNull(position?.let { Feature.fromGeometry(it.toPoint()) }))

fun linesGeoJson(lines: List<MapLine>): FeatureCollection = FeatureCollection.fromFeatures(
    lines.map { line ->
        Feature.fromGeometry(line.toLineString()).apply {
            addStringProperty(COLOUR, line.colour.toCss())
            addStringProperty(LOOK, line.look.name)
            line.edge?.let { addStringProperty(EDGE, it.toCss()) }
        }
    },
)

/** The names of [markers], and everything that they must keep clear of. Empty when no marker has a name. */
fun namesGeoJson(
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
