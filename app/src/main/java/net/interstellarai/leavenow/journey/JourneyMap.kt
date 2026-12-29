package net.interstellarai.leavenow.journey

import androidx.compose.ui.graphics.Color
import net.interstellarai.leavenow.alarm.ActiveTrip
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.map.MapLine
import net.interstellarai.leavenow.map.MapMarker
import net.interstellarai.leavenow.ui.lineColours

internal fun JourneyOption.mapLines(walkColour: Color): List<MapLine> = steps().mapLines(walkColour)

/** As [JourneyOption.mapLines], with the first ride by the line of the live departure. */
internal fun FollowedJourney.mapLines(walkColour: Color): List<MapLine> = stepsNow().mapLines(walkColour)

internal fun ActiveTrip.mapLines(walkColour: Color): List<MapLine> = steps.mapLines(walkColour)

/** One for each leg whose place is known. [walkColour] is also for a ride by no line that the app knows. */
private fun List<FollowedJourney.Step>.mapLines(walkColour: Color): List<MapLine> = flatMap { step ->
    val lineColour = step.ride?.let { ride -> ride.mode?.let { lineColours(it, ride.name).background } }
    step.paths.map { path ->
        val look = when {
            !path.isTfls -> MapLine.Look.Dashes
            step.ride == null -> MapLine.Look.Dots
            else -> MapLine.Look.Solid
        }
        // The walk's colour can be white itself, and dashes on an edge like them would look solid.
        MapLine(path.points, lineColour ?: walkColour, look, edge = if (lineColour == null) null else Color.White)
    }
}

internal fun Screen.Results.marks(option: JourneyOption, colour: Color): List<MapMarker> = option.steps().marks(
    colour,
    startsAtPosition = trip.from == Place.CurrentLocation,
    endsAtPosition = trip.to == Place.CurrentLocation,
)

internal fun FollowedJourney.marks(colour: Color): List<MapMarker> =
    steps.marks(colour, startsAtPosition = goal?.startName == null, endsAtPosition = false)

internal fun ActiveTrip.marks(colour: Color): List<MapMarker> =
    steps.marks(colour, startsAtPosition = startsAtUser, endsAtPosition = false)

/**
 * Where the user changes, starts and ends, except at their position, which the map shows already. A station's name is
 * on one marker only, because its platforms can be apart.
 */
private fun List<FollowedJourney.Step>.marks(
    colour: Color,
    startsAtPosition: Boolean,
    endsAtPosition: Boolean,
): List<MapMarker> {
    val start = firstOrNull()?.paths?.firstOrNull()?.points?.first()
    val end = lastOrNull()?.paths?.lastOrNull()?.points?.last()
    val ofRides = filter { it.ride != null }
        .flatMap { ride -> ride.paths.flatMap { listOf(it.points.first() to ride.from, it.points.last() to ride.to) } }
        .toMap()
    val atPosition = listOfNotNull(start.takeIf { startsAtPosition }, end.takeIf { endsAtPosition })
    val places = (listOfNotNull(start) + ofRides.keys + listOfNotNull(end)).distinct() - atPosition.toSet()
    val named = mutableSetOf<String>()
    return places.map { MapMarker(it, colour, label = null, name = ofRides[it]?.takeIf(named::add)) }
}
