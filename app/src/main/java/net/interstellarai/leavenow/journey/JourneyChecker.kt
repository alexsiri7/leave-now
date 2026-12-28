package net.interstellarai.leavenow.journey

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import net.interstellarai.leavenow.alarm.Alarms
import net.interstellarai.leavenow.alarm.CHECKED_FROM
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.Found
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Disruption
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg.Ride
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.toLondonTime
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Asks TfL what [decide] needs to know about a followed journey. */
internal class JourneyChecker(
    private val tfl: TflClient,
    private val settings: Flow<Settings>,
    private val savedStops: suspend () -> List<SavedStop>,
    private val now: () -> Instant = Clock.System::now,
) {
    /**
     * Only once TfL has answered everything, because a part of it cannot tell that a way is gone.
     *
     * @throws TflException when TfL has not.
     * @throws IOException when the settings could not be read.
     */
    suspend fun check(followed: FollowedJourney): Found {
        val goal = checkNotNull(followed.goal) { "Nothing to check" }
        val journeys = ways(goal, followed.timeToFindAgain(goal))
        val inWindowInitially = followed.leaveAt - now() <= CHECKED_FROM
        val followedLines = followed.rides.mapNotNull { it.lineId }
        var askedStatuses = emptySet<String>()
        suspend fun readDisruptions(lines: Set<String>): Map<String, List<Disruption>> {
            val unread = lines - askedStatuses
            if (unread.isEmpty()) return emptyMap()
            askedStatuses += unread
            return tfl.disruptions(unread)
        }
        var answers = Answers(
            settings.first(),
            savedStops(),
            journeys,
            disruptions = if (inWindowInitially) readDisruptions(journeys.lineIds() + followedLines) else emptyMap(),
        )
        while (true) {
            val decision = decide(followed, answers, now())
            // Skip statuses only while hours away, because what stops a line now may be over by then.
            val inWindow = inWindowInitially || decision.found.way?.let { it.leaveAt - now() <= CHECKED_FROM } == true
            val allLines = (answers.journeys + answers.soonest.orEmpty()).lineIds() + followedLines
            val unread = if (inWindow) allLines - askedStatuses else emptySet()
            answers = when {
                unread.isNotEmpty() -> answers.copy(disruptions = answers.disruptions + readDisruptions(unread))
                else -> when (val missing = decision.missing) {
                    null -> return decision.found
                    Decision.Missing.Soonest -> answers.copy(soonest = ways(goal, goal.chosen?.takeIf(::isAhead)))
                    is Decision.Missing.Live -> answers.copy(live = answers.live + (missing.stop to live(missing.stop, answers)))
                }
            }
        }
    }

    /** Asking for now would not do: TfL walks at another pace, so it can leave out the followed departure. */
    private fun FollowedJourney.timeToFindAgain(goal: FollowedJourney.Goal): ChosenTime {
        val arrival = goal.chosen?.takeIf { it.kind == ChosenTime.Kind.ArriveBy }
        val startsAt = checkNotNull(planned) { "Not planned" }.startsAt
        return arrival ?: ChosenTime(ChosenTime.Kind.LeaveAt, startsAt.toLondonTime())
    }

    private fun isAhead(chosen: ChosenTime) = chosen.kind == ChosenTime.Kind.LeaveAt && !chosen.hasPassed(now())

    private suspend fun ways(goal: FollowedJourney.Goal, time: ChosenTime?): List<Journey> {
        val (journeys, failure) = tfl.plannedWays(goal.start, goal.end, time)
        failure?.let { throw TflException(it) }
        return journeys
    }

    private fun List<Journey>.lineIds() =
        flatMap { it.legs }.filterIsInstance<Ride>().mapNotNull { it.line?.id }.toSet()

    /** With where the trains of the planned lines call. A bus stop serves one direction, so its line is enough. */
    private suspend fun live(stop: BoardingStop, answers: Answers): LiveDepartures {
        val departures = tfl.departures(stop.naptanId, stop.mode)
        val at = now()
        val rides = (answers.journeys + answers.soonest.orEmpty()).mapNotNull { it.firstRide }
            .filter { it.boardingStop == stop && it.service?.mode != TransportMode.BUS }
        val planned = rides.mapNotNull { it.service?.lineId }.toSet()
        val lines = departures.filter { departure -> departure.lineIds.any { it in planned } }.flatMap { it.lineIds }
        val routes = lines.distinct().associateWith { tfl.routes(it) }
        val starts = rides.mapNotNull { it.timetableStart(routes[PICCADILLY].orEmpty()) }.distinct()
        val timetables = starts.associateWith { tfl.timetable(PICCADILLY, it, TURNHAM_GREEN) }
        return LiveDepartures(departures, routes, at, timetables)
    }
}

/** Where the user was when they last opened the app, away from the start of the journey that [startedAt] tells. */
internal data class Moved(val startedAt: Instant, val here: Coordinates)

/** Call only while the user is using the app. Does not read the location unless it can change the followed journey. */
internal suspend fun findWhetherMoved(
    alarms: Alarms,
    readLocation: suspend () -> LocationResult,
    moved: MutableStateFlow<Moved?>,
) {
    if (!alarms.isStored) return
    // This process may have yet to read it.
    val startedAt = (alarms.current.first { it != null } as? FollowedJourney)?.takeIf { it.followsUser }?.startedAt ?: return
    val here = (readLocation() as? LocationResult.Found)?.coordinates ?: return
    val journey = (alarms.current.value as? FollowedJourney)?.takeIf { it.startedAt == startedAt }
    moved.value = journey?.takeIf { it.hasMoved(here) }?.let { Moved(startedAt, here) }
}

/**
 * Checks whichever journey is followed when that is due, until cancelled. Ending the journey cancels a check under way,
 * and none goes on after the time to leave.
 */
internal suspend fun keepChecking(
    alarms: Alarms,
    check: suspend (FollowedJourney) -> Found,
    moved: Flow<Moved?>,
    now: () -> Instant = Clock.System::now,
) = alarms.current
    .map { alarm -> (alarm as? FollowedJourney)?.takeIf { it.goal != null }?.startedAt }
    .combine(moved) { startedAt, to -> startedAt to to?.takeIf { it.startedAt == startedAt }?.here }
    .distinctUntilChanged()
    .collectLatest { (startedAt, here) ->
        var asked = false
        while (startedAt != null) {
            val journey = alarms.current.value as? FollowedJourney ?: break
            val began = now()
            if (journey.isTimeToLeave(began)) break
            val isNewStart = here != null && journey.goal?.start != here && !asked
            if (isNewStart || journey.nextCheckAt(began)?.let { it <= began } == true) {
                asked = true
                val change = withTimeoutOrNull(journey.leaveAt - began) { changeAfter(check, journey, here, began, now) }
                change?.let { alarms.changeJourney(startedAt, it) }
            }
            delay(1.seconds)
        }
    }

/** The start stays the one that the plan is from until a check from [here] succeeds. */
private suspend fun changeAfter(
    check: suspend (FollowedJourney) -> Found,
    journey: FollowedJourney,
    here: Coordinates?,
    began: Instant,
    now: () -> Instant,
): (FollowedJourney) -> FollowedJourney {
    val found = try {
        check(journey.from(here))
    } catch (_: TflException) {
        return { it.checkFailed(began) }
    } catch (_: IOException) { // The settings, which hold the TfL key, could not be read.
        return { it.checkFailed(began) }
    }
    return { it.from(here).checked(found, began, now()) }
}

private fun FollowedJourney.from(here: Coordinates?) = if (here == null) this else startingAt(here)
