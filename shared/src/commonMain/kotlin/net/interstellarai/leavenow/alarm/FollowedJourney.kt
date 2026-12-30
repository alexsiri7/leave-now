package net.interstellarai.leavenow.alarm

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.stops.MINUTES_TO_GET_OUT
import net.interstellarai.leavenow.tfl.ChosenTime
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.LegPath
import net.interstellarai.leavenow.tfl.TransportMode
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * A way that the user chose, as TfL last planned it, and what it is for. Do not log it: the start and the destination
 * may be where the user lives.
 */
@Serializable
data class FollowedJourney(
    override val startedAt: Instant,
    val destination: String,
    /** The latest known. */
    val leaveAt: Instant,
    val arrivesAt: Instant,
    /** The time to get out before [leaveAt], or [leaveAt] itself if less than that was left when it started. */
    val alarmAt: Instant,
    val walkSeconds: Int,
    /** Empty for a walk all the way. */
    val rides: List<Ride>,
    val sound: Sound = Sound.Waiting,
    /** For [start] alone: whether it can be left for later than [leaveAt] too, and then arrives as much later. */
    @Transient
    val leavesAnyTime: Boolean = false,
    /** Null for one that an earlier version of the app stored, which cannot be checked. */
    val goal: Goal? = null,
    val planned: Planned? = null,
    /** When the last check that TfL answered began. */
    val checkedAt: Instant? = null,
    /** When the last check began. Null before the first. */
    val triedAt: Instant? = null,
    override val tracked: AlarmSession? = null,
    val ghosts: List<Ghost> = emptyList(),
    /** Whether the last check found no way at all. The times are then those of the last way there was. */
    val noWay: Boolean = false,
    /** Null until it starts. */
    val told: Told? = null,
    /**
     * The last one that the user had to be alerted to, while it holds and until they confirm it. Once it no longer
     * holds, the one that it came [Change.after] takes its place. See [changeToConfirm] for what to show.
     */
    val change: Change? = null,
    /** As TfL plans them. Empty for one that an earlier version of the app stored. See [stepsNow]. */
    val steps: List<Step> = emptyList(),
    /** Until a check from there has answered. Not stored, because the user's next opening of the app finds it again. */
    @Transient
    val moved: Moved? = null,
) : Alarm {
    /** Where the user was as they opened the app, too far from the [Goal.start]. */
    data class Moved(val to: Coordinates, val at: Instant)

    /** [mode] is null when TfL names no line, and [name] is then its description of the ride. */
    @Serializable
    data class Ride(val name: String, val mode: TransportMode?, val lineId: String? = null) {
        /** What tells it from a ride of another way. */
        val taken get() = lineId ?: name
    }

    /** A ride, or a walk when [ride] is null. */
    @Serializable
    data class Step(
        val ride: Ride?,
        val startsAt: Instant,
        val endsAt: Instant,
        /** Null for a walk. */
        val from: String?,
        /** Null for the destination. */
        val to: String?,
        /**
         * Of each of TfL's legs in it whose place is known: the first walk can be several. Empty for one that an earlier
         * version of the app stored.
         */
        val paths: List<LegPath> = emptyList(),
        /** Of the stop [from], the one that live departures accept first. Empty for a walk, and as [paths] can be. */
        val fromIds: List<String> = emptyList(),
        /** As [fromIds], of the stop [to]. */
        val toIds: List<String> = emptyList(),
    )

    /** What to ask TfL for. */
    @Serializable
    data class Goal(
        /** Null for the current location, as it was when the journey was planned. */
        val startName: String?,
        val start: Coordinates,
        val end: Coordinates,
        /** Null for now. */
        val chosen: ChosenTime?,
        val timeToGetOutSeconds: Int,
        /** Whether the user chose this journey, and not just the best one of its way. */
        val isPicked: Boolean = false,
        /** The arrival that still counts as in time for a check, when the user follows one after [chosen]. */
        val acceptedArrival: ChosenTime? = null,
    ) {
        val judgedBy: ChosenTime? get() = acceptedArrival ?: chosen

        /** Whether a check stays with the very journey, and so asks for the time that it leaves. */
        val keepsJourney get() = isPicked || acceptedArrival != null
    }

    /** The way as TfL plans it, before live departures move it. */
    @Serializable
    data class Planned(
        /** At TfL's own pace. */
        val startsAt: Instant,
        val arrivesAt: Instant,
        /** The first. Null for a walk all the way. */
        val ride: PlannedRide?,
    ) {
        /** When the first ride leaves [at] another time. A delay may cost more at a change, and is never made up. */
        fun arrivesWithRide(at: Instant): Instant {
            val late = at - (ride ?: return arrivesAt).departsAt
            return arrivesAt + late.inWholeMinutes.coerceAtLeast(0).minutes
        }
    }

    /** [timetabledAt] tells it from others of its line, because [departsAt] can hold some of its delay. */
    @Serializable
    data class PlannedRide(val timetabledAt: Instant, val departsAt: Instant)

    /**
     * A followed departure that is gone from the live ones. [session] is the [AlarmSession.startedAt] that it was
     * followed with, and [time] is as timetabled, or else as last expected.
     */
    @Serializable
    data class Drop(val session: Instant, val naptanId: String, val line: String, val time: Instant)

    /**
     * A [drop] that a check has answered. TfL can go on planning with it, or start to, so [ride] is then not to be taken.
     * That is a [PlannedRide.timetabledAt], and null until TfL plans one that can be it.
     *
     * For a bus, Tube or DLR departure it is a guess, made once: the ride that was followed, or else the closest one
     * that TfL plans. No ID links a planned departure to a live one. So if TfL plans a neighbour first, that one is
     * refused until it shows live, and the dropped one can be taken again once TfL plans it.
     */
    @Serializable
    data class Ghost(val drop: Drop, val ride: Instant?)

    /** What the user knows, from choosing the way or from the last alert. */
    @Serializable
    data class Told(val leaveAt: Instant, val isLate: Boolean)

    /** The user stops the sound, or it goes unanswered. Either way the journey goes on. */
    @Serializable
    enum class Sound { Waiting, Sounding, Stopped, Unanswered }

    override val soundsAt: Instant? get() = alarmAt.takeIf { sound == Sound.Waiting }

    override val isSounding get() = sound == Sound.Sounding

    /** What makes two journeys the same way. */
    val takenLines: List<String> get() = rides.map { it.taken }

    val lastCheckFailed get() = triedAt != null && triedAt != checkedAt

    /** Null when the user chose no time to arrive by. */
    val arriveBy: Instant? get() = goal?.chosen?.takeIf { it.kind == ChosenTime.Kind.ArriveBy }?.instant

    /** Whole ones. Zero without a time to arrive by. */
    val minutesLate: Long get() = arriveBy?.let { (arrivesAt - it).inWholeMinutes.coerceAtLeast(0) } ?: 0

    val isLate get() = minutesLate > 0

    override fun start(now: Instant): FollowedJourney? {
        val late = now - leaveAt
        val planned = when {
            late <= Duration.ZERO -> this
            leavesAnyTime -> copy(leaveAt = now, arrivesAt = arrivesAt + late)
            late > 1.minutes -> return null
            else -> this
        }
        return planned.copy(
            startedAt = now,
            alarmAt = if (alarmAt >= now) alarmAt else planned.leaveAt,
            told = Told(planned.leaveAt, planned.isLate),
        ).tick(now)
    }

    override fun tick(now: Instant): FollowedJourney {
        val ticked = copy(tracked = tracked?.tick(now))
        return if (sound == Sound.Waiting && now >= alarmAt) ticked.copy(sound = Sound.Sounding) else ticked
    }

    /** Null when it cannot be changed, as once the alarm has sounded. */
    val minutesToGetOut: Int? get() = goal?.takeIf { sound == Sound.Waiting }?.let { it.timeToGetOutSeconds / 60 }

    /** Whether the alarm can be a minute earlier than it is without sounding at once. */
    fun canSoundEarlier(now: Instant): Boolean =
        minutesToGetOut?.let { leaveAt - (it + 1).minutes > now } == true

    /** For this journey alone. With less than that left, the alarm is at the time to leave. */
    fun changeTimeToGetOut(byMinutes: Int, now: Instant): FollowedJourney {
        val minutes = ((minutesToGetOut ?: return this) + byMinutes).coerceIn(MINUTES_TO_GET_OUT)
        return copy(
            goal = goal?.copy(timeToGetOutSeconds = minutes * 60),
            alarmAt = (leaveAt - minutes.minutes).takeIf { it > now } ?: leaveAt,
        )
    }

    override fun isOver(now: Instant): Boolean = now >= leaveAt + UNANSWERED_FOR

    fun isTimeToLeave(now: Instant): Boolean = now >= leaveAt

    /** As the user stops the sound. */
    fun silenced(): FollowedJourney = if (isSounding) copy(sound = Sound.Stopped) else this

    /** As nobody stops the sound. */
    fun unanswered(): FollowedJourney = if (isSounding) copy(sound = Sound.Unanswered) else this

    /** Whether the phone must not sleep. Until then, Android's own alarms wake it in time. */
    fun needsAwake(now: Instant): Boolean = sound != Sound.Waiting || alarmAt - now < 1.minutes ||
        tracked?.isActive == true || nextCheckAt(now)?.let { it - now < 1.seconds } == true

    /** Whether it is from the current location, and its alarm has yet to sound. */
    val startsWhereUserIs: Boolean get() = goal != null && goal.startName == null && sound == Sound.Waiting

    /** As the user opens the app [here]. */
    fun openedAt(here: Coordinates, now: Instant): FollowedJourney {
        val start = goal?.start?.takeIf { startsWhereUserIs } ?: return this
        return copy(moved = Moved(here, now).takeIf { start.straightLineMetresTo(here) > MOVED_METRES })
    }

    /** As from where the user has [moved] to. The rest is as from the old start until it is [checked]. */
    fun fromNewStart(): FollowedJourney {
        val start = moved?.to ?: return this
        return copy(goal = goal?.copy(start = start), moved = null)
    }

    /** Of the way with TfL. Null when there is nothing to check, as from the time to leave. */
    fun nextCheckAt(now: Instant): Instant? {
        if (goal == null || isTimeToLeave(now)) return null
        val first = when {
            moved != null -> moved.at
            // The time to leave is then that of a way that is gone.
            noWay -> Instant.DISTANT_PAST
            else -> leaveAt - CHECKED_FROM
        }
        val last = triedAt?.takeIf { moved == null || it >= moved.at } ?: return first
        val interval = tracked?.takeIf { needsOtherWay }?.refreshInterval(now)
            // So that no gap reaches further than the shorter one into the last hour.
            ?: (leaveAt - last - LAST_STRETCH).coerceIn(CHECKED_EVERY_AT_LAST, CHECKED_EVERY)
        return maxOf(first, last + interval)
    }

    /** Null while the phone stays awake for [tracked] anyway. */
    fun wakesToCheckAt(now: Instant): Instant? =
        nextCheckAt(now)?.takeIf { it > now && it < leaveAt && tracked?.isActive != true }

    /** Whether live departures show what the last check did not know: the departure dropped, or makes the user late. */
    private val needsOtherWay get() = newlyDropped != null || !noWay && isLate && told?.isLate == false

    /** The [steps] at the latest known times, with the first walk at the user's own pace. */
    fun stepsNow(): List<Step> {
        val late = planned?.let { arrivesAt - it.arrivesAt }?.coerceAtLeast(Duration.ZERO) ?: Duration.ZERO
        val firstRide = steps.firstOrNull { it.ride != null }
        val live = tracked?.takeIf { it.drop == null }?.followed?.departure?.time
        return steps.mapIndexed { index, step ->
            when {
                index == 0 && step.ride == null -> step.copy(startsAt = leaveAt, endsAt = leaveAt + walkSeconds.seconds)
                step === firstRide ->
                    step.copy(ridesNow.firstOrNull() ?: step.ride, startsAt = live ?: step.startsAt, endsAt = step.endsAt + late)
                else -> step.copy(startsAt = step.startsAt + late, endsAt = step.endsAt + late)
            }
        }
    }

    /** The live departure followed until now, once it has dropped. */
    val dropped: Drop?
        get() = tracked?.takeIf { it.drop != null }?.let { session ->
            val departure = session.followed.departure
            Drop(session.startedAt, session.naptanId, takenLines.first(), departure.scheduledTime ?: departure.time)
        }

    /** [dropped], until a check has answered that. */
    val newlyDropped: Drop? get() = dropped?.takeIf { drop -> ghosts.none { it.drop == drop } }

    /** Since when TfL has said nothing newer about the way or its departure. Null while the last answers came. */
    fun staleSince(now: Instant): Instant? = listOfNotNull(
        checkedAt.takeIf { lastCheckFailed },
        tracked?.takeIf { it.isActive && it.isStale(now) }?.followed?.readAt,
    ).minOrNull()

    override fun refreshed(departures: List<Departure>, now: Instant): FollowedJourney =
        tracked?.let { withLive(it.refreshed(departures, now), now) } ?: this

    override fun refreshFailed(now: Instant): FollowedJourney = copy(tracked = tracked?.refreshFailed(now)).tick(now)

    /** The next check, not this, tells of a drop or of being late, because it finds what to take instead. */
    private fun withLive(session: AlarmSession, now: Instant): FollowedJourney {
        val arrival = planned?.arrivesWithRide(session.followed.departure.time) ?: arrivesAt
        // One that comes back can drop again.
        val left = if (session.drop == null) ghosts.filter { it.drop.session != session.startedAt } else ghosts
        val moved = copy(tracked = session, ghosts = left).leavingAt(session.leaveAt, arrival, now)
        val kind = Change.Kind.LeaveEarlier.takeIf { !noWay && moved.leavesMuchEarlier }
        return moved.telling(kind, Cause(Cause.Kind.Moved, wayNames))
    }

    /** The [change], but while there is no way only that: any other is about a way to take, so it waits for one. */
    val changeToConfirm: Change? get() = change?.takeIf { !noWay || it.kind == Change.Kind.NoWay }

    /**
     * As the user confirms the change they have [seen], with those before it. One that came since stays, and so do those
     * before no way left, which that screen does not show.
     */
    fun confirmed(seen: Change): FollowedJourney = when {
        change?.copy(isTold = seen.isTold) != seen -> this
        seen.kind == Change.Kind.NoWay -> copy(change = seen.after)
        else -> copy(change = null)
    }

    fun checkFailed(began: Instant): FollowedJourney = copy(triedAt = began)

    /** As the check that [began] then [found] it. */
    fun checked(found: Found, began: Instant, now: Instant): FollowedJourney {
        val checked = copy(checkedAt = began, triedAt = began, ghosts = found.ghosts)
        val way = found.way
            ?: return checked.copy(noWay = true).telling(Change.Kind.NoWay.takeIf { !noWay }, found.cause)
        // It may have been refreshed during the check.
        val session = way.tracked?.let { new ->
            tracked?.takeIf { it.startedAt == new.startedAt }
                ?.copy(walkSeconds = new.walkSeconds, bufferSeconds = new.bufferSeconds) ?: new
        }
        val moved = checked.copy(
            rides = way.rides,
            steps = way.steps,
            walkSeconds = way.walkSeconds,
            planned = way.planned,
            tracked = session,
            noWay = false,
        ).leavingAt(
            session?.leaveAt ?: way.leaveAt,
            session?.let { way.planned.arrivesWithRide(it.followed.departure.time) } ?: way.planned.arrivesAt,
            now,
        )
        val kind = when {
            moved.takenLines != takenLines -> Change.Kind.TakeOther
            moved.isLate && told?.isLate == false -> Change.Kind.ArriveLate
            moved.leavesMuchEarlier -> Change.Kind.LeaveEarlier
            else -> null
        }
        return moved.telling(kind, found.cause)
    }

    /** The [rides], with the first by the line of the live departure, which can be another that goes there too. */
    val ridesNow: List<Ride>
        get() {
            val departure = tracked?.takeIf { it.drop == null }?.followed?.departure ?: return rides
            val first = rides.firstOrNull() ?: return rides
            if (departure.lineIds.isEmpty() || first.lineId in departure.lineIds) return rides
            return listOf(first.copy(name = departure.lines.joinToString("/"), lineId = departure.lineIds.first())) + rides.drop(1)
        }

    val wayNames: String get() = ridesNow.joinToString { it.name }

    private val leavesMuchEarlier get() = told != null && told.leaveAt - leaveAt >= 3.minutes

    private fun leavingAt(leaveAt: Instant, arrivesAt: Instant, now: Instant): FollowedJourney {
        val before = leaveAt - (goal?.timeToGetOutSeconds ?: 0).seconds
        val alarmAt = when {
            sound != Sound.Waiting -> alarmAt
            before >= now -> before
            // It was to sound before the time to leave, which is now too close for that.
            alarmAt < this.leaveAt -> now
            else -> leaveAt
        }
        return copy(leaveAt = leaveAt, arrivesAt = arrivesAt, alarmAt = alarmAt).tick(now)
    }

    /** With an alert of this [kind], or none for null. Then the user knows of no time that is earlier than before. */
    private fun telling(kind: Change.Kind?, cause: Cause): FollowedJourney {
        val before = told ?: Told(leaveAt, isLate)
        val known = when (kind) {
            null -> Told(maxOf(before.leaveAt, leaveAt), before.isLate && isLate)
            Change.Kind.NoWay -> told
            Change.Kind.LeaveEarlier -> Told(leaveAt, before.isLate && isLate)
            Change.Kind.TakeOther, Change.Kind.ArriveLate -> Told(leaveAt, isLate)
        }
        val unconfirmed = change?.holdingFor(this)
        val latest = when (kind) {
            null -> unconfirmed
            Change.Kind.ArriveLate -> Change(kind, cause, before.leaveAt, after = earlierToo(before.leaveAt, unconfirmed))
            else -> Change(kind, cause, before.leaveAt, after = unconfirmed)
        }
        return copy(told = known, change = latest)
    }

    /** One check can find both. The alert of the late arrival then tells the earlier time, which can outlast it. */
    private fun earlierToo(leaveAtBefore: Instant, unconfirmed: Change?): Change? {
        if (!leavesMuchEarlier) return unconfirmed
        val cause = Cause(Cause.Kind.Moved, wayNames)
        return Change(Change.Kind.LeaveEarlier, cause, leaveAtBefore, isTold = true, after = unconfirmed)
    }
}

private const val MOVED_METRES = 200.0
private val CHECKED_FROM = 2.hours
private val LAST_STRETCH = 1.hours
private val CHECKED_EVERY = 10.minutes
private val CHECKED_EVERY_AT_LAST = 5.minutes
