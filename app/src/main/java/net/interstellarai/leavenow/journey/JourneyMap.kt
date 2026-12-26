package net.interstellarai.leavenow.journey

import androidx.compose.ui.graphics.Color
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.map.MapLine
import net.interstellarai.leavenow.tfl.JourneyLeg
import net.interstellarai.leavenow.ui.lineColours

private val JourneyOption.wholeWay: List<JourneyLeg> get() = walks + legs

/** One for each leg whose place is known. [walkColour] is also for a ride by no line that the app knows. */
internal fun JourneyOption.mapLines(walkColour: Color): List<MapLine> = wholeWay.mapNotNull { leg ->
    val path = leg.path ?: return@mapNotNull null
    val line = (leg as? JourneyLeg.Ride)?.line
    val look = when {
        !path.isTfls -> MapLine.Look.Dashes
        leg is JourneyLeg.Walk -> MapLine.Look.Dots
        else -> MapLine.Look.Solid
    }
    MapLine(
        path.points,
        line?.let { lineColours(it.mode, it.name).background } ?: walkColour,
        look,
        // The walk's colour can be white itself, and dashes on an edge like them would look solid.
        edge = if (line == null) null else Color.White,
    )
}

/** Where the user changes, starts and ends, except at their position, which the map shows already. */
internal fun Screen.Results.marks(option: JourneyOption): List<Coordinates> {
    val start = option.wholeWay.firstOrNull()?.path?.points?.first()
    val end = option.wholeWay.lastOrNull()?.path?.points?.last()
    val ofRides = option.legs.filterIsInstance<JourneyLeg.Ride>()
        .flatMap { ride -> ride.path?.points?.let { listOf(it.first(), it.last()) }.orEmpty() }
    val atPosition = listOfNotNull(
        start.takeIf { parent.from == Place.CurrentLocation },
        end.takeIf { parent.to == Place.CurrentLocation },
    )
    return (listOfNotNull(start) + ofRides + listOfNotNull(end)).distinct() - atPosition.toSet()
}
