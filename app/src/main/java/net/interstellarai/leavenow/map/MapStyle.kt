package net.interstellarai.leavenow.map

import androidx.compose.ui.graphics.Color

internal const val MARKERS = "markers"
internal const val LINES = "lines"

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
    label = Color(0xFF566078),
    labelEdge = Color(0xFFF4F6FA),
)

internal val darkMap = MapColours(
    ground = Color(0xFF171E3B),
    park = Color(0xFF1C3A3D),
    water = Color(0xFF1D3F66),
    road = Color(0xFF2C3559),
    roadEdge = Color(0xFF10162F),
    label = Color(0xFFC4CCE2),
    labelEdge = Color(0xFF10162F),
)

/** A MapLibre style that takes everything from the app's assets. The layers are those `scripts/make-map.sh` keeps. */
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
    fun added(id: String, filter: String, dashes: String) = """
        {"id": "$id", "type": "line", "source": "$LINES", "filter": $filter,
         "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {"line-color": ["get", "colour"], "line-width": 5$dashes}}"""
    return """
        {"version": 8,
         "glyphs": "asset://map/glyphs/{fontstack}/{range}.pbf",
         "sources": {
           "london": {"type": "vector", "url": "pmtiles://asset://map/london.pmtiles"},
           "$LINES": {"type": "geojson", "data": ${linesGeoJson(emptyList())}},
           "$MARKERS": {"type": "geojson", "data": ${markersGeoJson(emptyList())}}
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
           ${added("solid-line", """["!", ["get", "dashed"]]""", "")},
           ${added("dashed-line", """["get", "dashed"]""", """, "line-dasharray": [0.1, 2]""")},
           {"id": "marker", "type": "circle", "source": "$MARKERS",
            "paint": {"circle-color": ["get", "colour"], "circle-radius": 6, "circle-stroke-width": 3,
                      "circle-stroke-color": "#FFFFFF"}}
         ]}"""
}
