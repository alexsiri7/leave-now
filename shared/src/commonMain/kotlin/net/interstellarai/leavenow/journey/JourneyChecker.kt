package net.interstellarai.leavenow.journey

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import net.interstellarai.leavenow.alarm.Alarms
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.Found
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg.Ride
import net.interstellarai.leavenow.tfl.TflClient
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.toLondonTime
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Asks TfL what [decide] needs to know about a followed journey. */
class JourneyChecker(
    private val tfl: TflClient,
    private val settings: Flow<Settings>,
    private val now: () -> Instant = Clock.System::now,
) {
    /**
     * From where the user has moved to, if they have. Only once TfL has answered everything, because a part of it cannot
     * tell that a way is gone.
     *
     * @throws TflException when TfL has not.
     * @throws IOException when the settings could not be read.
     */
    suspend fun check(journey: FollowedJourney): Found {
        val followed = journey.fromNewStart()
        val goal = checkNotNull(followed.goal) { "Nothing to check" }
        val time = followed.timeToFindAgain(goal)
        val planned = ways(goal, time)
        val timeFromNewStart = if (journey.moved != null) followed.timeToFindRideAgain(planned) else null
        val journeys = if (timeFromNewStart in listOf(null, time)) planned else ways(goal, timeFromNewStart)
        var answers = Answers(
            settings.first(),
            journeys,
            disruptions = tfl.disruptions(journeys.lineIds() + followed.rides.mapNotNull { it.lineId }),
        )
        while (true) {
            val decision = decide(followed, answers, now())
            answers = when (val missing = decision.missing) {
                null -> return decision.found
                Decision.Missing.Soonest -> {
                    val soonest = ways(goal, goal.chosen?.takeIf(::isAhead))
                    val unread = soonest.lineIds() - answers.disruptions.keys
                    answers.copy(soonest = soonest, disruptions = answers.disruptions + tfl.disruptions(unread))
                }
                is Decision.Missing.Live -> answers.copy(live = answers.live + (missing.stop to live(missing.stop, answers)))
            }
        }
    }

    /** Asking for now would not do: TfL walks at another pace, so it can leave out the followed departure. */
    private fun FollowedJourney.timeToFindAgain(goal: FollowedJourney.Goal): ChosenTime {
        val arrival = goal.chosen?.takeIf { goal.isAskedByArrival }
        val startsAt = checkNotNull(planned) { "Not planned" }.startsAt
        return arrival ?: ChosenTime(ChosenTime.Kind.LeaveAt, startsAt.toLondonTime())
    }

    /**
     * To catch the followed ride after the walk that these [ways] from another start begin with. Null when there is no
     * such time: for an arrival it does not matter, and none of them may be the followed way.
     */
    private fun FollowedJourney.timeToFindRideAgain(ways: List<Journey>): ChosenTime? {
        val departsAt = planned?.ride?.departsAt.takeIf { goal?.isAskedByArrival != true } ?: return null
        val toRide = ways.filter { it.takenLines == takenLines }
            .mapNotNull { way -> way.firstRide?.let { it.departsAt - way.startsAt } }
        return toRide.maxOrNull()?.let { ChosenTime(ChosenTime.Kind.LeaveAt, (departsAt - it).toLondonTime()) }
    }

    /** TfL gives only the last ones before an arrival, which can leave out a journey that is to be kept. */
    private val FollowedJourney.Goal.isAskedByArrival
        get() = chosen?.kind == ChosenTime.Kind.ArriveBy && !keepsJourney

    private fun isAhead(chosen: ChosenTime) = chosen.kind == ChosenTime.Kind.LeaveAt && !chosen.hasPassed(now())

    private suspend fun ways(goal: FollowedJourney.Goal, time: ChosenTime?): List<Journey> {
        val (journeys, failure) = tfl.plannedWays(goal.start, goal.end, time)
        failure?.let { throw TflException(it) }
        return journeys
    }

    private fun List<Journey>.lineIds() =
        flatMap { it.legs }.filterIsInstance<Ride>().mapNotNull { it.line?.id }.toSet()

    private suspend fun live(stop: BoardingStop, answers: Answers): LiveDepartures {
        val departures = tfl.departures(stop.naptanId, stop.mode)
        val rides = (answers.journeys + answers.soonest.orEmpty()).mapNotNull { it.firstRide }.filter { it.boardingStop == stop }
        return tfl.liveDepartures(departures, rides, now())
    }
}

/**
 * The [departures] of a stop at a time, with all that tells which of those of the lines of these [rides] serve them. A bus
 * stop serves one direction, so its line is enough.
 */
suspend fun TflClient.liveDepartures(departures: List<Departure>, rides: List<Ride>, at: Instant): LiveDepartures {
    val trains = rides.filter { it.service?.mode != TransportMode.BUS }
    val planned = trains.mapNotNull { it.service?.lineId }.toSet()
    // All of a departure's lines, because trains on shared track are listed under each.
    val lines = departures.filter { departure -> departure.lineIds.any { it in planned } }.flatMap { it.lineIds }
    val routes = lines.distinct().associateWith { routes(it) }
    val starts = trains.mapNotNull { it.timetableStart(routes[PICCADILLY].orEmpty()) }.distinct()
    val timetables = starts.associateWith { timetable(PICCADILLY, it, TURNHAM_GREEN) }
    return LiveDepartures(departures, routes, at, timetables)
}

/**
 * Checks whichever journey is followed when that is due, until cancelled. A check under way is cancelled when the journey
 * ends or the user turns out to have moved, and none goes on after the time to leave.
 */
suspend fun keepChecking(
    alarms: Alarms,
    check: suspend (FollowedJourney) -> Found,
    now: () -> Instant = Clock.System::now,
) = alarms.current
    .map { alarm -> (alarm as? FollowedJourney)?.takeIf { it.goal != null }?.let { it.startedAt to it.moved } }
    .distinctUntilChanged()
    .collectLatest { checked ->
        while (checked != null) {
            val journey = alarms.current.value as? FollowedJourney ?: break
            val began = now()
            if (journey.isTimeToLeave(began)) break
            if (journey.nextCheckAt(began)?.let { it <= began } == true) {
                val change = withTimeoutOrNull(journey.leaveAt - began) { changeAfter(check, journey, began, now) }
                if (change != null) {
                    // The user can have moved just as the answer came.
                    alarms.changeJourney(journey.startedAt) { if (it.moved == journey.moved) change(it) else it }
                }
            }
            delay(1.seconds)
        }
    }

/** Returns once [keepChecking] has done the check of the followed journey that is due now, or at once if none is. */
suspend fun awaitDueCheck(alarms: Alarms, now: () -> Instant = Clock.System::now) {
    val began = now()
    alarms.current.first { alarm ->
        val next = (alarm as? FollowedJourney)?.nextCheckAt(now())
        next == null || next > began
    }
}

private suspend fun changeAfter(
    check: suspend (FollowedJourney) -> Found,
    journey: FollowedJourney,
    began: Instant,
    now: () -> Instant,
): (FollowedJourney) -> FollowedJourney = try {
    val found = check(journey);
    { it.fromNewStart().checked(found, began, now()) }
} catch (_: TflException) {
    { it.checkFailed(began) }
} catch (_: IOException) { // The settings, which hold the TfL key, could not be read.
    { it.checkFailed(began) }
}

/** Call it as the user opens the app, and cancel it as they leave, because it reads the location. */
suspend fun noteWhereUserIs(
    alarms: Alarms,
    readLocation: suspend () -> LocationResult,
    now: () -> Instant = Clock.System::now,
) {
    val journey = alarms.read() as? FollowedJourney ?: return
    if (!journey.startsWhereUserIs) return
    val here = (readLocation() as? LocationResult.Found)?.coordinates ?: return
    alarms.changeJourney(journey.startedAt) { it.openedAt(here, now()) }
}
