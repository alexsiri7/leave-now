package net.interstellarai.leavenow.alarm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.walk.isCatchable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The live departure that the alarm of a journey follows, from start to finish. Serialisable, so that it can outlive the app's process. */
@Serializable
data class AlarmSession(
    val startedAt: Instant,
    val naptanId: String,
    val mode: TransportMode,
    /** As TfL last predicted it. */
    val followed: Sighting,
    val walkSeconds: Int,
    val bufferSeconds: Int,
    val state: State = State.Monitoring(),
    /** True from a failed refresh until one succeeds. */
    val lastRefreshFailed: Boolean = false,
) {
    @Serializable
    data class Sighting(val departure: Departure, val readAt: Instant)

    @Serializable
    sealed interface State {
        /** [missed] counts the successful refreshes in a row without the followed departure. */
        @Serializable
        @SerialName("monitoring")
        data class Monitoring(val missed: Int = 0) : State

        /**
         * The followed departure is no longer predicted. The alarm still triggers at its last known time,
         * so a wrong report never silences it, and monitoring resumes if the departure comes back.
         */
        @Serializable
        @SerialName("dropped")
        data class Dropped(val next: Sighting?) : State

        /** [drop] is set when the followed departure had dropped, so this may not be one to leave for. */
        @Serializable
        @SerialName("triggered")
        data class Triggered(val drop: Dropped? = null) : State
    }

    val isActive get() = state !is State.Triggered

    /** Also once triggered. */
    val drop: State.Dropped?
        get() = when (state) {
            is State.Dropped -> state
            is State.Triggered -> state.drop
            is State.Monitoring -> null
        }

    val leaveAt: Instant get() = followed.departure.time - (walkSeconds.seconds + bufferSeconds.seconds)

    /** Zero or below once it is time to go. */
    fun leaveIn(now: Instant): Duration = leaveAt - now

    fun predictionAge(now: Instant): Duration = now - followed.readAt

    /** Whether the user should be told how old the prediction is. */
    fun isStale(now: Instant): Boolean = lastRefreshFailed || predictionAge(now) > FRESH_FOR

    fun refreshInterval(now: Instant): Duration {
        val leaveIn = leaveIn(now)
        return when {
            leaveIn > 15.minutes -> 120.seconds
            leaveIn >= 5.minutes -> 60.seconds
            else -> 30.seconds
        }
    }

    /** Call when [leaveIn] may have reached zero. Triggers once. */
    fun tick(now: Instant): AlarmSession =
        if (isActive && leaveIn(now) <= Duration.ZERO) copy(state = State.Triggered(drop)) else this

    fun refreshed(departures: List<Departure>, now: Instant): AlarmSession {
        if (!isActive) return this
        val seen = departures.findFollowed(followed.departure, mode)
        val refreshed = when (seen?.status) {
            Departure.Status.Expected -> copy(
                followed = Sighting(seen.keepingWhatIsKnownOf(followed.departure), now),
                state = State.Monitoring(),
            )
            // Still coming, but with nothing newer to count down to.
            Departure.Status.NoEstimate -> copy(state = State.Monitoring())
            Departure.Status.Cancelled, null -> copy(state = missedOnceMore(departures, now))
        }
        return refreshed.copy(lastRefreshFailed = false).tick(now)
    }

    private fun missedOnceMore(departures: List<Departure>, now: Instant): State {
        if (state is State.Monitoring) {
            val missed = state.missed + 1
            val hasLikelyLeft = followed.departure.time - followed.readAt <= GONE_WITHIN
            if (missed < DROPPED_AFTER || hasLikelyLeft) return State.Monitoring(missed)
        }
        val next = departures
            .filter { it.status == Departure.Status.Expected }
            .filter { isCatchable(it.time - now, walkSeconds, bufferSeconds) }
            .filter { it.isAlternativeTo(followed.departure, mode) }
            .minByOrNull { it.time }
        return State.Dropped(next?.let { Sighting(it, now) })
    }

    fun refreshFailed(now: Instant): AlarmSession =
        if (isActive) copy(lastRefreshFailed = true).tick(now) else this
}

private const val DROPPED_AFTER = 2

/** A departure last seen this close has more likely left than been dropped. */
private val GONE_WITHIN = 60.seconds

/** The longest [AlarmSession.refreshInterval] plus the 30 seconds that a request may take. */
internal val FRESH_FOR = 150.seconds

/**
 * What an earlier version of the app stored for a departure alone, as the journey that takes its place. It sounds at the
 * time to leave and follows the departure, but nothing says where the user goes from there, so TfL plans nothing for it.
 */
internal fun AlarmSession.toJourney(): FollowedJourney {
    val departure = followed.departure
    val line = departure.lines.joinToString("/")
    return FollowedJourney(
        startedAt,
        destination = departure.destination ?: line,
        leaveAt,
        arrivesAt = departure.time,
        alarmAt = leaveAt,
        walkSeconds,
        rides = listOf(FollowedJourney.Ride(line, mode, departure.lineIds.firstOrNull())),
        tracked = this,
    )
}
