package net.interstellarai.leavenow.location

import kotlinx.serialization.Serializable
import java.util.Locale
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
        val fromLatitude = Math.toRadians(latitude)
        val toLatitude = Math.toRadians(other.latitude)
        val halfLatitudeChange = (toLatitude - fromLatitude) / 2
        val halfLongitudeChange = Math.toRadians(other.longitude - longitude) / 2
        val haversine = sin(halfLatitudeChange).pow(2) +
            cos(fromLatitude) * cos(toLatitude) * sin(halfLongitudeChange).pow(2)
        return 2 * EARTH_RADIUS_METRES * asin(sqrt(haversine))
    }

    /** Negative when [other] is further south. */
    fun metresNorthTo(other: Coordinates) = Math.toRadians(other.latitude - latitude) * EARTH_RADIUS_METRES

    /** Negative when [other] is further west. For a distance as short as across London. */
    fun metresEastTo(other: Coordinates) =
        Math.toRadians(other.longitude - longitude) * cos(Math.toRadians(latitude)) * EARTH_RADIUS_METRES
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
internal val TRAFALGAR_SQUARE = Coordinates(51.508, -0.1281)

/** As TfL's journey planner takes a place. */
internal fun Coordinates.toQuery() = String.format(Locale.ROOT, "%.6f,%.6f", latitude, longitude)
