package net.interstellarai.leavenow.alarm

import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TransportMode
import kotlin.time.Duration.Companion.seconds

/**
 * How far a prediction may move between two refreshes for a train that TfL does not identify. Of the Tube
 * predictions polled a minute apart on 2026-12-23, about 1 in 100 moved further. DLR trains from Canary Wharf
 * to one destination were at least 4 minutes apart.
 */
private val MOVES_WITHIN = 120.seconds

/** Finds in a new answer the departure that was [followed] in an earlier one. See `docs/tfl-api.md`. */
internal fun List<Departure>.findFollowed(followed: Departure, mode: TransportMode): Departure? =
    filter { it.couldBe(followed, mode) }.minWithOrNull(
        compareByDescending<Departure> { it.hasVehicleOf(followed) }
            .thenByDescending { it.sharesPlatformWith(followed) }
            .thenBy { (it.time - followed.time).absoluteValue },
    )

private fun Departure.couldBe(followed: Departure, mode: TransportMode): Boolean = when {
    !sharesLineWith(followed) -> false
    mode == TransportMode.BUS && followed.vehicleId != null -> hasVehicleOf(followed)
    // The platform can change, but the timetable does not.
    followed.scheduledTime != null ->
        scheduledTime == followed.scheduledTime && agree(destination, followed.destination) != false
    agree(vehicleId, followed.vehicleId) == false -> false
    platforms.isNotEmpty() && followed.platforms.isNotEmpty() && !sharesPlatformWith(followed) -> false
    (agree(destination, followed.destination) ?: agree(direction, followed.direction)) == false -> false
    else -> hasVehicleOf(followed) || (time - followed.time).absoluteValue <= MOVES_WITHIN
}

/** Whether the user could take it in place of [dropped]. */
internal fun Departure.isAlternativeTo(dropped: Departure, mode: TransportMode): Boolean = when {
    !sharesLineWith(dropped) -> false
    // A bus stop serves one direction.
    mode == TransportMode.BUS -> true
    // Before direction: at Canary Wharf, DLR trains to Bank and to Stratford are both `inbound`.
    else -> agree(destination, dropped.destination)
        ?: agree(direction, dropped.direction)
        ?: sharesPlatformWith(dropped)
}

/** TfL can leave out in one answer what it gave in another. The lines stay those the user chose. */
internal fun Departure.keepingWhatIsKnownOf(earlier: Departure) = copy(
    lines = earlier.lines,
    lineIds = earlier.lineIds,
    destination = destination ?: earlier.destination,
    platforms = platforms.ifEmpty { earlier.platforms },
    vehicleId = vehicleId ?: earlier.vehicleId,
    direction = direction ?: earlier.direction,
)

private fun Departure.sharesLineWith(other: Departure) = lines.any { it in other.lines }

private fun Departure.sharesPlatformWith(other: Departure) = platforms.any { it in other.platforms }

private fun Departure.hasVehicleOf(other: Departure) = agree(vehicleId, other.vehicleId) == true

/** Null when either is unknown. */
private fun agree(one: String?, other: String?): Boolean? = if (one == null || other == null) null else one == other
