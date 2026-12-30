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
import net.interstellarai.leavenow.tfl.toLondonTime
import kotlin.time.Duration.Companion.minutes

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

private val LATE_BY_AT_MOST = 15.minutes

/** [failure] is why some ways could not be looked up. Null when all were. */
data class PlannedWays(val journeys: List<Journey>, val failure: TflFailure?)

/** For now when [time] is null. */
suspend fun TflClient.plannedWays(from: Coordinates, to: Coordinates, time: ChosenTime?): PlannedWays =
    plannedWays(from, to, time, askedModes)

/** With those that arrive a little after a chosen arrival, because not every arrival has to be exact. */
suspend fun TflClient.waysAround(from: Coordinates, to: Coordinates, time: ChosenTime?): PlannedWays {
    if (time?.kind != ChosenTime.Kind.ArriveBy) return plannedWays(from, to, time)
    val later = time.copy(at = (time.instant + LATE_BY_AT_MOST).toLondonTime())
    return coroutineScope {
        val inTime = async { plannedWays(from, to, time) }
        // A walk can be left for at any time.
        val late = async { plannedWays(from, to, later, askedModes.filter { it.isNotEmpty() }) }
        val answers = listOf(inTime.await(), late.await())
        PlannedWays(answers.flatMap { it.journeys }.distinct(), answers.firstNotNullOfOrNull { it.failure })
    }
}

private suspend fun TflClient.plannedWays(
    from: Coordinates,
    to: Coordinates,
    time: ChosenTime?,
    asked: List<List<TransportMode>>,
): PlannedWays {
    val answers = coroutineScope {
        asked.map { modes -> async { lookup { journeys(from, to, time, modes) } } }.awaitAll()
    }
    return PlannedWays(
        answers.flatMap { it.found() }.distinct(),
        answers.firstNotNullOfOrNull { it as? Lookup.Failed }?.failure,
    )
}
