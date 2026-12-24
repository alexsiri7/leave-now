package net.interstellarai.leavenow.stops

import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.location.LocationResult
import net.interstellarai.leavenow.settings.Settings
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.walk.Pace
import net.interstellarai.leavenow.walk.WalkDistance
import net.interstellarai.leavenow.walk.isCatchable
import net.interstellarai.leavenow.walk.savedStopWalkSeconds
import kotlin.time.Instant

data class BoardState(
    val stop: SavedStop,
    /** The last answer from TfL, kept while later requests fail. Null until the first. */
    val loaded: Loaded? = null,
    /** Why the latest request failed; null once one succeeds. */
    val failure: TflFailure? = null,
    /** Null until read, and for a stop with an exact walk time, which needs none. */
    val location: LocationResult? = null,
    val settings: Settings? = null,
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
    )

    /** This board for [other], keeping the departures if they are that stop's too, as after an edit. */
    fun showing(other: SavedStop): BoardState =
        if (stop.naptanId == other.naptanId && stop.mode == other.mode) copy(stop = other) else BoardState(other)

    val walk: Walk
        get() {
            val seconds = settings?.let {
                savedStopWalkSeconds(
                    stop.exactWalkSeconds,
                    (location as? LocationResult.Found)?.let(::distanceFrom),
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

    private fun distanceFrom(location: LocationResult.Found) = WalkDistance.StraightLine(
        location.coordinates.straightLineMetresTo(Coordinates(stop.latitude, stop.longitude)),
    )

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

    fun rows(now: Instant): List<Row> {
        val walkSeconds = (walk as? Walk.Known)?.seconds
        return loaded?.departures.orEmpty().map { departure ->
            if (departure.status != Departure.Status.Expected) return@map Row(departure, null, catchable = false)
            val catchable = if (walkSeconds == null || settings == null) {
                null
            } else {
                isCatchable(departure.time - now, walkSeconds, settings.bufferSeconds)
            }
            Row(departure, secondsLeft(departure, now), catchable)
        }
    }
}

/** For [BoardState.Row.secondsLeft]. */
internal fun secondsLeft(departure: Departure, now: Instant): Long =
    Math.floorDiv((departure.time - now).inWholeMilliseconds, 1000L)
