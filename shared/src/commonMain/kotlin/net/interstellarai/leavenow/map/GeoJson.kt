package net.interstellarai.leavenow.map

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.interstellarai.leavenow.location.Coordinates

fun Color.toCss() = "#" + (toArgb() and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()

fun markersGeoJson(markers: List<MapMarker>): JsonObject = collection(
    markers.map { marker ->
        feature(marker.at, COLOUR to marker.colour.toCss(), LABEL to marker.label?.imageId)
    },
)

fun positionGeoJson(position: Coordinates?): JsonObject = collection(listOfNotNull(position?.let { feature(it) }))

fun linesGeoJson(lines: List<MapLine>): JsonObject = collection(
    lines.map { feature(it, COLOUR to it.colour.toCss(), LOOK to it.look.name, EDGE to it.edge?.toCss()) },
)

/** The names of [markers], and everything that they must keep clear of. Empty when no marker has a name. */
fun namesGeoJson(markers: List<MapMarker>, lines: List<MapLine>, position: Coordinates?): JsonObject {
    if (markers.none { it.name != null }) return collection(emptyList())
    val middle = (markers.minOf { it.at.longitude } + markers.maxOf { it.at.longitude }) / 2
    val places = markers.map { marker ->
        if (marker.name == null) {
            feature(marker.at)
        } else {
            feature(
                marker.at,
                NAME to marker.name,
                COLOUR to marker.colour.toCss(),
                SIDE to if (marker.at.longitude <= middle) WEST else EAST,
            )
        }
    }
    return collection(places + lines.map { feature(it) } + listOfNotNull(position?.let { feature(it) }))
}

private fun collection(features: List<JsonObject>) = buildJsonObject {
    put("type", "FeatureCollection")
    put("features", JsonArray(features))
}

private fun feature(place: Coordinates, vararg properties: Pair<String, String?>) =
    feature("Point", place.toJson(), properties)

private fun feature(line: MapLine, vararg properties: Pair<String, String?>) =
    feature("LineString", JsonArray(line.path.map { it.toJson() }), properties)

/** Without the properties that are null. */
private fun feature(type: String, coordinates: JsonArray, properties: Array<out Pair<String, String?>>) =
    buildJsonObject {
        put("type", "Feature")
        put("properties", buildJsonObject { for ((name, value) in properties) if (value != null) put(name, value) })
        put(
            "geometry",
            buildJsonObject {
                put("type", type)
                put("coordinates", coordinates)
            },
        )
    }

private fun Coordinates.toJson() = JsonArray(listOf(JsonPrimitive(longitude), JsonPrimitive(latitude)))
