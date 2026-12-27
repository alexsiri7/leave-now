package net.interstellarai.leavenow.location

import java.util.Locale
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_RADIUS_METRES = 6_371_000.0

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

    /** Which way [other] lies, over a distance as short as across London. */
    fun directionTo(other: Coordinates): CompassPoint {
        val east = (other.longitude - longitude) * cos(Math.toRadians(latitude))
        val eighths = (Math.toDegrees(atan2(east, other.latitude - latitude)) / 45).roundToInt()
        return CompassPoint.entries[eighths.mod(CompassPoint.entries.size)]
    }
}

/** Clockwise. */
enum class CompassPoint { North, NorthEast, East, SouthEast, South, SouthWest, West, NorthWest }

/** The middle of London. */
internal val TRAFALGAR_SQUARE = Coordinates(51.508, -0.1281)

/** As TfL's journey planner takes a place. */
internal fun Coordinates.toQuery() = String.format(Locale.ROOT, "%.6f,%.6f", latitude, longitude)
