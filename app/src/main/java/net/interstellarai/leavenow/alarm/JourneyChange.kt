package net.interstellarai.leavenow.alarm

import kotlinx.serialization.Serializable
import kotlin.time.Instant

/** What the user has to be alerted to. What to do now is what the journey itself says. */
@Serializable
data class Change(
    val kind: Kind,
    val cause: Cause,
    /** The time to leave that the user knew. */
    val leaveAtBefore: Instant,
    /** Whether the alert has been shown. */
    val isTold: Boolean = false,
    /** The one before, which the user had not confirmed when this came and which still holds. */
    val after: Change? = null,
) {
    /** What the user has yet to confirm, the latest first. */
    internal val unconfirmed: List<Change> get() = generateSequence(this) { it.after }.toList()

    /**
     * Why the plan is what it is, the oldest first. What came before the last move is about lines that are no longer
     * taken, so of that only the times to leave still matter.
     */
    internal val causes: List<Cause>
        get() {
            val lastMove = unconfirmed.indexOfFirst { it.kind == Kind.TakeOther }
            val current = if (lastMove < 0) unconfirmed else unconfirmed.take(lastMove + 1)
            return current.asReversed().map { it.cause }
        }

    /** Whether the user has yet to confirm other lines, whatever has changed since. */
    internal val isToOtherLines get() = unconfirmed.any { it.kind == Kind.TakeOther }

    @Serializable
    enum class Kind { TakeOther, LeaveEarlier, ArriveLate, NoWay }

    /** What is left of the [unconfirmed] ones once those that a later change has undone are gone. */
    internal fun holdingFor(journey: FollowedJourney): Change? {
        val before = after?.holdingFor(journey)
        return if (holdsFor(journey)) copy(after = before) else before
    }

    private fun holdsFor(journey: FollowedJourney): Boolean = when (kind) {
        Kind.TakeOther -> true
        Kind.LeaveEarlier -> journey.leaveAt < leaveAtBefore
        Kind.ArriveLate -> journey.isLate
        Kind.NoWay -> journey.noWay
    }
}

/** Why the followed way changes. */
@Serializable
data class Cause(
    val kind: Kind,
    /** The line or the way that it is about. Empty for a walk all the way. */
    val what: String,
    /** In TfL's words, for a line that is [Kind.Stopped]. */
    val status: String? = null,
) {
    @Serializable
    enum class Kind {
        Stopped,
        Dropped,
        NotPlanned,
        Late,

        /** The user can no longer leave in time for it. */
        Missed,

        /** Only its times have changed. */
        Moved,
    }
}

/** What a check found. */
data class Found(
    /** The way to follow from now on, which can be the same. Null when there is none. */
    val way: Way?,
    /** Why it differs from the followed one, if it does. */
    val cause: Cause,
    val ghosts: List<FollowedJourney.Ghost>,
) {
    data class Way(
        val rides: List<FollowedJourney.Ride>,
        val walkSeconds: Int,
        /** As planned. That of [tracked] takes its place. */
        val leaveAt: Instant,
        val planned: FollowedJourney.Planned,
        val tracked: AlarmSession?,
        val steps: List<FollowedJourney.Step> = emptyList(),
    )
}
