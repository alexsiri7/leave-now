package net.interstellarai.leavenow.location

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_RADIUS_METRES = 6_371_000.0

@Serializable
data class Coordinates(val latitude: Double, val longitude: Double) {
    /** Haversine distance. */
    fun straightLineMetresTo(other: Coordinates): Double {
        val fromLatitude = toRadians(latitude)
        val toLatitude = toRadians(other.latitude)
        val halfLatitudeChange = (toLatitude - fromLatitude) / 2
        val halfLongitudeChange = toRadians(other.longitude - longitude) / 2
        val haversine = sin(halfLatitudeChange).pow(2) +
            cos(fromLatitude) * cos(toLatitude) * sin(halfLongitudeChange).pow(2)
        return 2 * EARTH_RADIUS_METRES * asin(sqrt(haversine))
    }

    /** Negative when [other] is further south. */
    fun metresNorthTo(other: Coordinates) = toRadians(other.latitude - latitude) * EARTH_RADIUS_METRES

    /** Negative when [other] is further west. For a distance as short as across London. */
    fun metresEastTo(other: Coordinates) =
        toRadians(other.longitude - longitude) * cos(toRadians(latitude)) * EARTH_RADIUS_METRES
}

/** Where along a path of [lengthMetres] a position is closest to it, and how far off the path it is there. */
data class PlaceOnPath(val metresOff: Double, val metresAlong: Double, val lengthMetres: Double)

/** Null when there is no path. For distances as short as across London. */
fun List<Coordinates>.placeOf(position: Coordinates): PlaceOnPath? {
    var closest = PlaceOnPath(firstOrNull()?.straightLineMetresTo(position) ?: return null, 0.0, 0.0)
    var travelled = 0.0
    for ((from, to) in zipWithNext()) {
        val east = from.metresEastTo(to)
        val north = from.metresNorthTo(to)
        val length = hypot(east, north)
        if (length == 0.0) continue
        val positionEast = from.metresEastTo(position)
        val positionNorth = from.metresNorthTo(position)
        val along = ((positionEast * east + positionNorth * north) / length).coerceIn(0.0, length)
        val off = hypot(positionEast - east * along / length, positionNorth - north * along / length)
        if (off < closest.metresOff) closest = PlaceOnPath(off, travelled + along, 0.0)
        travelled += length
    }
    return closest.copy(lengthMetres = travelled)
}

/** The middle of London. */
val TRAFALGAR_SQUARE = Coordinates(51.508, -0.1281)

/** As TfL's journey planner takes a place. */
fun Coordinates.toQuery() = "${latitude.toSixDecimals()},${longitude.toSixDecimals()}"

private fun Double.toSixDecimals(): String {
    val millionths = (abs(this) * 1_000_000 + 0.5).toLong()
    val sign = if (this < 0) "-" else ""
    return "$sign${millionths / 1_000_000}.${(millionths % 1_000_000).toString().padStart(6, '0')}"
}

private fun toRadians(degrees: Double) = degrees / 180 * PI
