package net.interstellarai.leavenow.stops

import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.alarm.FRESH_FOR
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.Line
import net.interstellarai.leavenow.tfl.StreetWalk
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.linesOf
import net.interstellarai.leavenow.walk.Pace
import net.interstellarai.leavenow.walk.WalkDistance
import net.interstellarai.leavenow.walk.isCatchable
import net.interstellarai.leavenow.walk.savedStopWalkSeconds
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The user has not moved further than this from where a street walk starts, for it to still be theirs. */
private const val SAME_START_WITHIN_METRES = 50

data class BoardState(
    val stop: SavedStop,
    /** The last answer from TfL, kept while later requests fail. Null until the first. */
    val loaded: Loaded? = null,
    /** Why the latest request failed; null once one succeeds. */
    val failure: TflFailure? = null,
    /** Null until read. A stop with an exact walk time needs it only for the map. */
    val location: LocationResult? = null,
    val settings: Settings? = null,
    /** TfL's last answer, which can be from where the user no longer is. */
    val streetWalk: StreetWalk? = null,
    /** Every line that serves the stop, also one without departures. Null until read. */
    val served: List<Line>? = null,
    /** Whether the latest attempt to read [served] failed. */
    val servedFailed: Boolean = false,
) {
    data class Loaded(val departures: List<Departure>, val at: Instant)

    sealed interface Walk {
        data class Known(val seconds: Int) : Walk
        data object WorkingOut : Walk
        data object LocationRefused : Walk
        data object LocationUnavailable : Walk
    }

    data class Row(
        val departure: Departure,
        /** Rounded down, so below 0 as soon as the time has passed. Null when TfL gives no estimate. */
        val secondsLeft: Long?,
        /** Null while the walk time is unknown. */
        val catchable: Boolean?,
        /** Rounded down, so 0 in the last minute. Set only when it is [catchable]. */
        val minutesToLeave: Long? = null,
    )

    /** The walk to the stop as it goes on a map, with both ends. */
    data class DrawnWalk(val points: List<Coordinates>, val followsStreets: Boolean)

    /** When to leave for the next departure that can be caught, or why that is not known. */
    sealed interface ToLeave {
        /** [minutes] is rounded down, so 0 in the last minute. */
        data class In(val minutes: Long, val departure: Departure) : ToLeave
        data class Unread(val failure: TflFailure) : ToLeave
        data object LocationRefused : ToLeave
        data object LocationUnavailable : ToLeave
        data object Loading : ToLeave
        data class Old(val age: Duration) : ToLeave
        data object NoDepartures : ToLeave
        data object NoneCatchable : ToLeave
    }

    /** This board with TfL's whole answer for the stop, read [at]. */
    fun answered(departures: List<Departure>, at: Instant): BoardState {
        // A train without an estimate can still be coming after its scheduled time.
        val upcoming = departures.filter { it.time >= at || it.status == Departure.Status.NoEstimate }
        return copy(loaded = Loaded(upcoming, at), failure = null)
    }

    /** This board for [other], keeping the departures if they are that stop's too, as after an edit. */
    fun showing(other: SavedStop): BoardState =
        if (stop.naptanId == other.naptanId && stop.mode == other.mode) copy(stop = other) else BoardState(other)

    /** Those of the departures, in their order, then the others that serve the stop. */
    val lines: List<Line>
        get() = (loaded?.departures.orEmpty().flatMap { it.linesOf(stop.mode) } + served.orEmpty()).distinct()

    val walk: Walk
        get() {
            val seconds = settings?.let {
                savedStopWalkSeconds(
                    stop.exactWalkSeconds,
                    distance,
                    Pace(it.activeMetresPerSecond),
                    stop.entryOverheadSeconds,
                )
            }
            return when {
                seconds != null -> Walk.Known(seconds)
                location == LocationResult.Refused -> Walk.LocationRefused
                location == LocationResult.Unavailable -> Walk.LocationUnavailable
                else -> Walk.WorkingOut
            }
        }

    val position: Coordinates? get() = (location as? LocationResult.Found)?.coordinates

    private val walkFromHere: StreetWalk?
        get() = streetWalk?.takeIf { walk ->
            position?.let { it.straightLineMetresTo(walk.from) <= SAME_START_WITHIN_METRES } == true
        }

    private val distance: WalkDistance?
        get() = walkFromHere?.let { WalkDistance.Street(it.metres) }
            ?: position?.let { WalkDistance.StraightLine(it.straightLineMetresTo(stop.place)) }

    /** Null while the position is unknown. */
    val drawnWalk: DrawnWalk?
        get() = position?.let { from ->
            val path = walkFromHere?.path.orEmpty()
            DrawnWalk(listOf(from) + path + stop.place, followsStreets = path.isNotEmpty())
        }

    /** How far ahead a departure must be to be caught. */
    val walkWithBufferSeconds: Int?
        get() = (walk as? Walk.Known)?.let { known -> settings?.let { known.seconds + it.bufferSeconds } }

    /** Null when no time to leave is known for [departure], or it has already gone. */
    fun alarmFor(departure: Departure, now: Instant): AlarmSession? {
        if (departure.status != Departure.Status.Expected || departure.time < now) return null
        return AlarmSession(
            startedAt = now,
            stop.naptanId,
            stop.mode,
            AlarmSession.Sighting(departure, readAt = loaded?.at ?: return null),
            walkSeconds = (walk as? Walk.Known)?.seconds ?: return null,
            bufferSeconds = settings?.bufferSeconds ?: return null,
        )
    }

    fun toLeave(now: Instant): ToLeave {
        if (loaded == null && failure != null) return ToLeave.Unread(failure)
        when (walk) {
            is Walk.Known -> Unit
            Walk.LocationRefused -> return ToLeave.LocationRefused
            Walk.LocationUnavailable -> return ToLeave.LocationUnavailable
            Walk.WorkingOut -> return ToLeave.Loading
        }
        if (loaded == null || settings == null) return ToLeave.Loading
        val age = now - loaded.at
        if (failure != null || age > FRESH_FOR) return ToLeave.Old(age)
        if (loaded.departures.isEmpty()) return ToLeave.NoDepartures
        return rows(now).firstNotNullOfOrNull { row -> row.minutesToLeave?.let { ToLeave.In(it, row.departure) } }
            ?: ToLeave.NoneCatchable
    }

    fun rows(now: Instant): List<Row> {
        val walkSeconds = (walk as? Walk.Known)?.seconds
        return loaded?.departures.orEmpty().map { departure ->
            if (departure.status != Departure.Status.Expected) return@map Row(departure, null, catchable = false)
            val secondsLeft = secondsLeft(departure, now)
            if (walkSeconds == null || settings == null) return@map Row(departure, secondsLeft, catchable = null)
            val timeLeft = departure.time - now
            val catchable = isCatchable(timeLeft, walkSeconds, settings.bufferSeconds)
            val leaveIn = timeLeft - walkSeconds.seconds - settings.bufferSeconds.seconds
            Row(departure, secondsLeft, catchable, leaveIn.inWholeMinutes.takeIf { catchable })
        }
    }
}

/** For [BoardState.Row.secondsLeft]. */
internal fun secondsLeft(departure: Departure, now: Instant): Long =
    Math.floorDiv((departure.time - now).inWholeMilliseconds, 1000L)
