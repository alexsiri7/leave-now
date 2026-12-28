package net.interstellarai.leavenow.journey

import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.alarm.Cause
import net.interstellarai.leavenow.alarm.FollowedJourney
import net.interstellarai.leavenow.alarm.FollowedJourney.Drop
import net.interstellarai.leavenow.alarm.FollowedJourney.Ghost
import net.interstellarai.leavenow.alarm.Found
import net.interstellarai.leavenow.alarm.findFollowed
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
private val FITS_EARLY_BY = 5.minutes
private val FITS_LATE_BY = 10.minutes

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

    private inner class Planned(val option: JourneyOption) {
        val ride = (option as? JourneyOption.Transit)?.ride
        val stop = ride?.boardingStop
        val isFollowedWay = option.takenLines == followed.takenLines
        val isFollowedRide = isFollowedWay && ride != null && ride.timetabledAt == followed.planned?.ride?.timetabledAt
        val runs = option.takenLines.none { it in stopped }
        val isGhost get() = ghosts.any { it.ride == ride?.timetabledAt && isLineOf(it.drop) }

        fun isLineOf(drop: Drop) = ride != null && option.takenLines.first() == drop.line
    }

    /** [option] has the times of [live], if there is one. */
    private inner class Candidate(val planned: Planned, val option: JourneyOption, val live: AlarmSession?) {
        val isFollowed = live != null && live.startedAt == followed.tracked?.startedAt

        /** Not whether it leaves before the time that the user chose, which a departure can do by running early. */
        val works = option.canLeave(chosen, now) &&
            (chosen?.kind != ChosenTime.Kind.ArriveBy || option.isInTime(chosen))
        val canBeMade = option.canBeMade(chosen, now)

        /** Not another departure, that comes in place of the followed one that dropped. */
        val isOwn get() = planned.isFollowedRide && (!planned.isGhost || live == null || live.isBackAfterDrop)
    }

    /** Whether it is the departure that the user followed until it dropped. */
    private val AlarmSession.isBackAfterDrop: Boolean
        get() {
            val dropped = this@JourneyCheck.followed.tracked?.takeIf { it.drop != null } ?: return false
            return listOf(followed.departure).findFollowed(dropped.followed.departure, dropped.mode) != null
        }

    private val planned = answers.journeys.map { judged(it, chosen) } +
        // A walk is then not timed back from a chosen arrival.
        (answers.soonest.orEmpty() - answers.journeys.toSet()).map { judged(it, chosen = null) }

    private val ghosts: List<Ghost> = (followed.ghosts + listOfNotNull(newGhost())).let { all ->
        all.fold(all) { known, ghost ->
            if (ghost.ride != null) known else known - ghost + ghost.copy(ride = rideOf(ghost.drop, known))
        }
    }

    private fun newGhost(): Ghost? {
        val drop = followed.newlyDropped ?: return null
        // The followed ride can be a later one, if TfL no longer planned this one while it was still live.
        followed.tracked?.followed?.departure?.scheduledTime?.let { return Ghost(drop, it) }
        val followedRide = followed.planned?.ride?.timetabledAt
            // Then the departure came in its place, and TfL may plan another ride for it.
            ?.takeIf { ride -> followed.ghosts.none { it.ride == ride && it.drop.line == drop.line } }
        return Ghost(drop, followedRide)
    }

    /** Null while TfL plans none for it, as when the closest is known to be of another departure. */
    private fun rideOf(drop: Drop, known: List<Ghost>): Instant? {
        val followedRide = followed.planned?.ride?.timetabledAt.takeIf { followed.takenLines.firstOrNull() == drop.line }
        val others = known.filter { it.drop.line == drop.line }.mapNotNull { it.ride } + listOfNotNull(followedRide)
        return planned.filter { it.isLineOf(drop) && it.stop?.naptanId == drop.naptanId }.mapNotNull { it.ride }
            .filter { it.isCloseTo(drop.time) }
            .minByOrNull { (it.departsAt - drop.time).absoluteValue }
            ?.timetabledAt?.takeIf { it !in others }
    }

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
            // Another ride only stands in for its own while the user can catch it, which a longer walk can prevent.
            ?.takeIf { it.isFollowedRide || it.with(session).option.canLeave(chosen, now) }
    }

    private val candidates = planned.filter { it.runs }.mapNotNull(::withLive)

    fun decide(): Decision {
        val working = candidates.filter { it.planned.isFollowedWay && it.works }
        // A live departure is worth more than a later one that is only planned.
        val followedWay = working.find { it.isFollowed } ?: bestOfFollowedWay(working)
        val best = followedWay ?: candidates.filter { it.canBeMade }.best(chosen)
        return Decision(Found(best?.toWay(), cause(works = followedWay != null), ghosts), missing(best, followedWay))
    }

    /**
     * The followed ride can have to be left for before the chosen time, as after a longer walk from a new start or when
     * it runs early. That time then no longer rules out this ride, nor a later one that arrives before it.
     */
    private fun bestOfFollowedWay(working: List<Candidate>): Candidate? {
        val own = working.find { it.isOwn && !it.canBeMade } ?: return working.best(chosen)
        return working.filter { it.canBeMade || it.planned.ride!!.timetabledAt >= own.planned.ride!!.timetabledAt }
            .best(chosen = null)
    }

    private fun List<Candidate>.best(chosen: ChosenTime?) = minWithOrNull(compareBy(bestFirst(chosen, now)) { it.option })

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
            followed.dropped != null -> Cause.Kind.Dropped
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

    private fun Ride.isCloseTo(time: Instant) = time in departsAt - FITS_EARLY_BY..departsAt + FITS_LATE_BY

    /** Of those that no timetable tells apart. In place of a [Planned.isGhost], the next one however late it is. */
    private fun closest(planned: Planned, ride: Ride, served: List<Departure>): Departure? {
        val buffer = answers.settings.bufferSeconds
        val near = served.filter { it.status == Departure.Status.Expected }
            .filter { isCatchable(it.time - now, planned.option.walkSeconds, buffer) }
        if (planned.isGhost) return near.filter { it.time >= ride.departsAt - FITS_EARLY_BY }.minByOrNull { it.time }
        return near.filter { it.scheduledTime == null || ride.scheduledDeparture == null }
            .filter { ride.isCloseTo(it.time) }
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
        planned.option.steps(),
    )
}
