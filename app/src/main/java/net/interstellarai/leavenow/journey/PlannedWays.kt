package net.interstellarai.leavenow.journey

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode

/**
 * TfL is asked for the ways by each of these apart, because it can rank several by one kind of transport before any by
 * another. The first is for the ways that mix bus and rail.
 */
private val askedModes = listOf(
    TransportMode.entries,
    listOf(TransportMode.BUS),
    TransportMode.entries - TransportMode.BUS,
    // On foot alone, which TfL gives only for up to 2 to 3 km.
    emptyList(),
)

/** [failure] is why some ways could not be looked up. Null when all were. */
internal data class PlannedWays(val journeys: List<Journey>, val failure: TflFailure?)

/** For now when [time] is null. */
internal suspend fun TflClient.plannedWays(from: Coordinates, to: Coordinates, time: ChosenTime?): PlannedWays {
    val answers = coroutineScope {
        askedModes.map { modes -> async { lookup { journeys(from, to, time, modes) } } }.awaitAll()
    }
    return PlannedWays(
        answers.flatMap { it.found() }.distinct(),
        answers.firstNotNullOfOrNull { it as? Lookup.Failed }?.failure,
    )
}
