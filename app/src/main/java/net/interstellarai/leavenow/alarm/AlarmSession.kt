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

/** One alarm, from start to finish. Serialisable, so that it can outlive the app's process. */
@Serializable
data class AlarmSession(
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

        @Serializable
        @SerialName("cancelled")
        data object Cancelled : State
    }

    val isActive get() = state is State.Monitoring || state is State.Dropped

    private val drop: State.Dropped?
        get() = when (state) {
            is State.Dropped -> state
            is State.Triggered -> state.drop
            is State.Monitoring, State.Cancelled -> null
        }

    /** Zero or below once it is time to go. */
    fun leaveIn(now: Instant): Duration =
        followed.departure.time - now - (walkSeconds.seconds + bufferSeconds.seconds)

    fun predictionAge(now: Instant): Duration = now - followed.readAt

    fun refreshInterval(now: Instant): Duration {
        val leaveIn = leaveIn(now)
        return when {
            leaveIn > 15.minutes -> 120.seconds
            leaveIn >= 5.minutes -> 60.seconds
            else -> 30.seconds
        }
    }

    /** Call when [leaveIn] may have reached zero. Triggers once, unless [followNext] then moves the alarm. */
    fun tick(now: Instant): AlarmSession =
        if (isActive && leaveIn(now) <= Duration.ZERO) copy(state = State.Triggered(drop)) else this

    /** [departures] is TfL's whole answer for the stop. */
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

    /** Moves the alarm to the departure offered after a drop, even once triggered. Does nothing without an offer. */
    fun followNext(): AlarmSession {
        val next = drop?.next ?: return this
        return copy(followed = next, state = State.Monitoring())
    }

    fun cancel(): AlarmSession = if (isActive) copy(state = State.Cancelled) else this
}

private const val DROPPED_AFTER = 2

/** A departure last seen this close has more likely left than been dropped. */
private val GONE_WITHIN = 60.seconds
