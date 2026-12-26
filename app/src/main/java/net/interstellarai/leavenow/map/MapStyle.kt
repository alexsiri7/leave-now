package net.interstellarai.leavenow.map

import androidx.compose.ui.graphics.Color
import net.interstellarai.leavenow.ui.brightInk
import net.interstellarai.leavenow.ui.ink
import net.interstellarai.leavenow.ui.lightGrey
import net.interstellarai.leavenow.ui.mutedInk
import net.interstellarai.leavenow.ui.mutedWhite

internal const val MARKERS = "markers"
internal const val LINES = "lines"
internal const val POSITION = "position"

/** The names of places, and what they must not cover. */
internal const val NAMES = "names"

/** The layers of [MARKERS], which can be tapped. */
internal const val MARKER_LAYER = "marker"
internal const val LABEL_LAYER = "marker-label"

/** Properties of what is in [MARKERS], [LINES] and [NAMES]. */
internal const val COLOUR = "colour"
internal const val LOOK = "look"
internal const val EDGE = "edge"

/** Which of the markers it is. */
internal const val INDEX = "index"

/** The ID of the image that holds the marker's label. */
internal const val LABEL = "label"

internal const val NAME = "name"

/** Which side of the map a name is on, [WEST] or [EAST]. */
internal const val SIDE = "side"
internal const val WEST = "west"
internal const val EAST = "east"

/** The ID of an image that shows nothing, but keeps names away from where it is. */
internal const val OBSTACLE = "obstacle"

/** A larger one takes a marker's own name off the places diagonal to it. */
internal const val OBSTACLE_SIZE = 16

private const val POSITION_BLUE = "#1D5BFF"

private const val WESTERN_ANCHORS =
    """"left", "top-left", "bottom-left", "top", "bottom", "right", "top-right", "bottom-right""""
private const val EASTERN_ANCHORS =
    """"right", "top-right", "bottom-right", "top", "bottom", "left", "top-left", "bottom-left""""

internal class MapColours(
    val ground: Color,
    val park: Color,
    val water: Color,
    val road: Color,
    val roadEdge: Color,
    val label: Color,
    val labelEdge: Color,
)

internal val lightMap = MapColours(
    ground = Color(0xFFE9EDF3),
    park = Color(0xFFCFE6D2),
    water = Color(0xFFB5D6EE),
    road = Color.White,
    roadEdge = Color(0xFFD5DCE7),
    label = mutedInk,
    labelEdge = lightGrey,
)

internal val darkMap = MapColours(
    ground = Color(0xFF171E3B),
    park = Color(0xFF1C3A3D),
    water = Color(0xFF1D3F66),
    road = brightInk,
    roadEdge = ink,
    label = mutedWhite,
    labelEdge = ink,
)

/**
 * A MapLibre style that takes everything from the app's assets, except the image [OBSTACLE]. The layers are those
 * `scripts/make-map.sh` keeps. MapLibre places the symbols of the last layer first, and the others where there is room.
 */
internal fun mapStyle(colours: MapColours): String {
    val major = """["in", ["get", "kind"], ["literal", ["highway", "major_road"]]]"""
    val minor = """["==", ["get", "kind"], "minor_road"]"""
    val path = """["==", ["get", "kind"], "path"]"""
    fun width(z10: Double, z14: Double, z16: Double) =
        """["interpolate", ["exponential", 1.6], ["zoom"], 10, $z10, 14, $z14, 16, $z16, 19, ${z16 * 4}]"""
    fun line(id: String, filter: String, colour: Color, width: String, minZoom: Int) = """
        {"id": "$id", "type": "line", "source": "london", "source-layer": "roads", "minzoom": $minZoom,
         "filter": $filter, "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {"line-color": "${colour.toCss()}", "line-width": $width}}"""
    fun fill(layer: String, colour: Color) = """
        {"id": "$layer", "type": "fill", "source": "london", "source-layer": "$layer",
         "filter": ["==", ["geometry-type"], "Polygon"], "paint": {"fill-color": "${colour.toCss()}"}}"""
    fun names(id: String, layer: String, filter: String, layout: String, zooms: String) = """
        {"id": "$id", "type": "symbol", "source": "london", "source-layer": "$layer", $zooms, "filter": $filter,
         "layout": {"text-field": ["get", "name"], "text-font": ["Figtree-SemiBold"], $layout},
         "paint": {"text-color": "${colours.label.toCss()}", "text-halo-color": "${colours.labelEdge.toCss()}",
                   "text-halo-width": 1.5}}"""
    val alongStreet = """"symbol-placement": "line", "text-size": 12, "symbol-spacing": 300"""
    fun added(look: MapLine.Look, dashes: String = "") = """
        {"id": "line-${look.name}", "type": "line", "source": "$LINES", "filter": ["==", ["get", "$LOOK"], "${look.name}"],
         "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {"line-color": ["get", "$COLOUR"], "line-width": 5$dashes}}"""
    // An anchor is the side of the name that is at its place, so these try to put the name towards the middle first.
    fun placeNames(side: String, anchors: String) = """
        {"id": "name-$side", "type": "symbol", "source": "$NAMES", "filter": ["==", ["get", "$SIDE"], "$side"],
         "layout": {"text-field": ["get", "$NAME"], "text-font": ["Figtree-SemiBold"], "text-size": 14,
                    "text-variable-anchor": [$anchors], "text-radial-offset": 1, "text-justify": "auto",
                    "text-padding": 1},
         "paint": {"text-color": ["get", "$COLOUR"], "text-halo-color": "${colours.labelEdge.toCss()}",
                   "text-halo-width": 2}}"""
    fun obstacles(geometry: String, placement: String) = """
        {"id": "obstacle-$geometry", "type": "symbol", "source": "$NAMES",
         "filter": ["==", ["geometry-type"], "$geometry"],
         "layout": {"icon-image": "$OBSTACLE", "icon-allow-overlap": true, "icon-padding": 0, $placement}}"""
    val alongLine = """"symbol-placement": "line", "symbol-spacing": 8, "icon-rotation-alignment": "viewport""""
    return """
        {"version": 8,
         "glyphs": "asset://map/glyphs/{fontstack}/{range}.pbf",
         "sources": {
           "london": {"type": "vector", "url": "pmtiles://asset://map/london.pmtiles"},
           "$LINES": {"type": "geojson", "data": ${linesGeoJson(emptyList()).toJson()}},
           "$POSITION": {"type": "geojson", "data": ${positionGeoJson(null).toJson()}},
           "$NAMES": {"type": "geojson", "data": ${namesGeoJson(emptyList(), emptyList(), null).toJson()}},
           "$MARKERS": {"type": "geojson", "data": ${markersGeoJson(emptyList()).toJson()}}
         },
         "layers": [
           {"id": "ground", "type": "background", "paint": {"background-color": "${colours.ground.toCss()}"}},
           ${fill("landuse", colours.park)},
           ${fill("water", colours.water)},
           ${line("path", path, colours.road, width(0.5, 0.8, 2.0), 14)},
           ${line("minor-edge", minor, colours.roadEdge, width(0.5, 2.5, 8.0), 12)},
           ${line("major-edge", major, colours.roadEdge, width(1.5, 5.0, 15.0), 7)},
           ${line("minor", minor, colours.road, width(0.3, 1.7, 6.0), 12)},
           ${line("major", major, colours.road, width(1.0, 3.8, 12.0), 7)},
           ${names("minor-name", "roads", minor, alongStreet, """"minzoom": 14""")},
           ${names("major-name", "roads", major, alongStreet, """"minzoom": 13""")},
           ${names("place-name", "places", """["has", "name"]""", """"text-size": 14""", """"maxzoom": 14""")},
           {"id": "line-edge", "type": "line", "source": "$LINES", "filter": ["has", "$EDGE"],
            "layout": {"line-cap": "round", "line-join": "round"},
            "paint": {"line-color": ["get", "$EDGE"], "line-width": 9}},
           ${added(MapLine.Look.Solid)},
           ${added(MapLine.Look.Dots, """, "line-dasharray": [0.1, 2]""")},
           ${added(MapLine.Look.Dashes, """, "line-dasharray": [2, 2]""")},
           {"id": "position-halo", "type": "circle", "source": "$POSITION",
            "paint": {"circle-color": "$POSITION_BLUE", "circle-radius": 22, "circle-opacity": 0.18}},
           {"id": "position", "type": "circle", "source": "$POSITION",
            "paint": {"circle-color": "$POSITION_BLUE", "circle-radius": 7, "circle-stroke-width": 3,
                      "circle-stroke-color": "#FFFFFF"}},
           {"id": "$MARKER_LAYER", "type": "circle", "source": "$MARKERS",
            "paint": {"circle-color": ["get", "$COLOUR"], "circle-radius": 6, "circle-stroke-width": 3,
                      "circle-stroke-color": "#FFFFFF"}},
           ${placeNames(WEST, WESTERN_ANCHORS)},
           ${placeNames(EAST, EASTERN_ANCHORS)},
           ${obstacles("LineString", alongLine)},
           ${obstacles("Point", """"symbol-placement": "point"""")},
           {"id": "$LABEL_LAYER", "type": "symbol", "source": "$MARKERS", "filter": ["has", "$LABEL"],
            "layout": {"icon-image": ["get", "$LABEL"], "icon-anchor": "bottom", "icon-offset": [0, -13]}}
         ]}"""
}
