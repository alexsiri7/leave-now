package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.alarm.Cause
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.FollowedJourney.Ghost
import net.interstellarai.leavenow.alarm.Found
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.stops.SavedStop
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Disruption
import net.interstellarai.leavenow.tfl.Journey
import net.interstellarai.leavenow.tfl.JourneyLeg.Ride
import net.interstellarai.leavenow.walk.isCatchable
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** What a check of a followed journey has learned so far, and what it is judged with. */
internal data class Answers(
    val settings: Settings,
    val savedStops: List<SavedStop>,
    /** For the time that finds the followed way again. */
    val journeys: List<Journey>,
    /** For as soon as the user can leave. Null until that is asked. */
    val soonest: List<Journey>? = null,
    /** By line ID. */
    val disruptions: Map<String, List<Disruption>>,
    val live: Map<BoardingStop, LiveDepartures> = emptyMap(),
)

/** What to do about a followed journey, as far as the [Answers] tell. */
internal data class Decision(val found: Found, /** What could change it. Null once it is final. */ val missing: Missing?) {
    sealed interface Missing {
        /** [Answers.soonest]. */
        data object Soonest : Missing

        data class Live(val stop: BoardingStop) : Missing
    }
}

/**
 * How far a live departure can be from the planned one and still be it, for those that no timetable tells apart. Buses
 * ran up to 2 minutes early on 2026-12-28, and missing an early one costs most. When there is none this close, the
 * planned one may just not be listed yet, so its time stands.
 */
private val EARLY_BY_UP_TO = 5.minutes
private val LATE_BY_UP_TO = 10.minutes

/** Stays with the followed way while it works. Otherwise takes the one that planning again would select. */
internal fun decide(followed: FollowedJourney, answers: Answers, now: Instant): Decision =
    JourneyCheck(followed, answers, now).decide()

private class JourneyCheck(
    private val followed: FollowedJourney,
    private val answers: Answers,
    private val now: Instant,
) {
    private val chosen = followed.goal?.chosen
    private val stopped = answers.disruptions.filterValues { all -> all.any { it.stopsLine } }
    private val ghosts = (followed.ghosts + listOfNotNull(followed.droppedRide)).distinct()

    private inner class Planned(val option: JourneyOption) {
        val ride = (option as? JourneyOption.Transit)?.ride
        val stop = ride?.boardingStop
        val isFollowedWay = option.takenLines == followed.takenLines
        val runs = option.takenLines.none { it in stopped }
        val isGhost = ride != null && Ghost(option.takenLines.first(), ride.timetabledAt) in ghosts
    }

    /** [option] has the times of [live], if there is one. */
    private inner class Candidate(val planned: Planned, val option: JourneyOption, val live: AlarmSession?) {
        val isFollowed = live != null && live.startedAt == followed.tracked?.startedAt

        /** Not whether it leaves before the time that the user chose, which a departure can do by running early. */
        val works = option.canLeave(chosen, now) &&
            (chosen?.kind != ChosenTime.Kind.ArriveBy || option.isInTime(chosen))
        val canBeMade = option.canBeMade(chosen, now)
    }

    private val planned = answers.journeys.map { judged(it, chosen) } +
        // A walk is then not timed back from a chosen arrival.
        (answers.soonest.orEmpty() - answers.journeys.toSet()).map { judged(it, chosen = null) }

    private fun judged(journey: Journey, chosen: ChosenTime?): Planned {
        val option = journey.judgedWith(answers.settings, answers.savedStops, live = null, chosen)
        return Planned(option.asOfNow(chosen, now))
    }

    /** The one that the live departure followed until now belongs to. */
    private val tracked: Planned? = run {
        val session = followed.tracked?.takeIf { it.isActive && it.drop == null } ?: return@run null
        val before = followed.planned?.ride ?: return@run null
        planned.filter { it.isFollowedWay && it.stop?.naptanId == session.naptanId }
            .minByOrNull { (it.ride!!.timetabledAt - before.timetabledAt).absoluteValue }
    }

    private val candidates = planned.filter { it.runs }.mapNotNull(::withLive)

    fun decide(): Decision {
        val working = candidates.filter { it.planned.isFollowedWay && it.works }
        // A live departure is worth more than a later one that is only planned.
        val followedWay = working.find { it.isFollowed } ?: working.best()
        val best = followedWay ?: candidates.filter { it.canBeMade }.best()
        return Decision(Found(best?.toWay(), cause(works = followedWay != null), ghosts), missing(best, followedWay))
    }

    private fun List<Candidate>.best() = minWithOrNull(compareBy(bestFirst(chosen, now)) { it.option })

    private fun missing(best: Candidate?, followedWay: Candidate?): Decision.Missing? {
        // Only live departures tell whether another comes in place of the one that dropped.
        val unread = planned.find { it.isGhost && it.runs && it.isFollowedWay && it.stop !in answers.live }?.stop
            ?: best?.takeIf { it.live == null }?.planned?.stop?.takeIf { it !in answers.live }
        val needsSoonest = when (chosen?.kind) {
            ChosenTime.Kind.ArriveBy -> candidates.none { it.canBeMade && it.works }
            ChosenTime.Kind.LeaveAt, null -> followedWay == null
        }
        return when {
            answers.soonest == null && needsSoonest -> Decision.Missing.Soonest
            unread != null -> Decision.Missing.Live(unread)
            else -> null
        }
    }

    private fun cause(works: Boolean): Cause {
        val halted = followed.rides.find { it.lineId in stopped }
        val sameWay = candidates.filter { it.planned.isFollowedWay }
        val kind = when {
            halted != null -> {
                val status = stopped.getValue(halted.lineId!!).first { it.stopsLine }.status
                return Cause(Cause.Kind.Stopped, halted.name, status)
            }
            followed.droppedRide != null -> Cause.Kind.Dropped
            works -> Cause.Kind.Moved
            planned.none { it.isFollowedWay } -> Cause.Kind.NotPlanned
            // TfL has cancelled it.
            sameWay.isEmpty() -> Cause.Kind.Dropped
            sameWay.any { it.canBeMade } -> Cause.Kind.Late
            else -> Cause.Kind.Missed
        }
        val what = if (kind == Cause.Kind.Dropped) followed.rides.first().name else followed.wayNames
        return Cause(kind, what)
    }

    /** Null when live departures show that it does not leave. */
    private fun withLive(planned: Planned): Candidate? {
        val asPlanned = Candidate(planned, planned.option, live = null)
        if (planned === tracked) return planned.with(followed.tracked!!)
        val ride = planned.ride ?: return asPlanned
        val stop = planned.stop ?: return asPlanned
        val live = answers.live[stop] ?: return asPlanned
        val served = live.departures.filter { departure ->
            ride.service?.lineId in departure.lineIds && ride.isServedBy(departure, live.routes, live.timetables)
        }
        val timetabled = served.find { it.scheduledTime != null && it.scheduledTime == ride.scheduledDeparture }
        val departure = when (timetabled?.status) {
            Departure.Status.Cancelled -> return null
            Departure.Status.NoEstimate -> return asPlanned
            Departure.Status.Expected -> timetabled
            null -> closest(planned, ride, served)
        }
        return when {
            departure != null -> planned.with(planned.session(stop, departure, live.at))
            planned.isGhost -> null
            else -> asPlanned
        }
    }

    /** Of those that no timetable tells apart. In place of a [Planned.isGhost], the next one however late it is. */
    private fun closest(planned: Planned, ride: Ride, served: List<Departure>): Departure? {
        val buffer = answers.settings.bufferSeconds
        val near = served.filter { it.status == Departure.Status.Expected }
            .filter { isCatchable(it.time - now, planned.option.walkSeconds, buffer) }
            .filter { it.time >= ride.departsAt - EARLY_BY_UP_TO }
        if (planned.isGhost) return near.minByOrNull { it.time }
        return near.filter { it.scheduledTime == null || ride.scheduledDeparture == null }
            .filter { it.time <= ride.departsAt + LATE_BY_UP_TO }
            .minByOrNull { (it.time - ride.departsAt).absoluteValue }
    }

    private fun Planned.session(stop: BoardingStop, departure: Departure, readAt: Instant) = AlarmSession(
        startedAt = now,
        stop.naptanId,
        stop.mode,
        AlarmSession.Sighting(departure, readAt),
        option.walkSeconds,
        answers.settings.bufferSeconds,
    )

    private fun Planned.with(session: AlarmSession): Candidate {
        val transit = option as JourneyOption.Transit
        val leaves = session.followed.departure.time
        val moved = transit.copy(
            ride = transit.ride.copy(departsAt = leaves),
            arrivesAt = option.planned().arrivesWithRide(leaves),
        )
        val current = session.copy(walkSeconds = option.walkSeconds, bufferSeconds = answers.settings.bufferSeconds)
        return Candidate(this, moved, current)
    }

    private fun Candidate.toWay() = Found.Way(
        option.followedRides(),
        option.walkSeconds,
        option.leaveAt,
        planned.option.planned(),
        live,
    )
}
