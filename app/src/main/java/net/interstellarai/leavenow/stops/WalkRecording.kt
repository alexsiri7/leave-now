package net.interstellarai.leavenow.stops

import kotlinx.serialization.Serializable
import kotlin.time.Duration

/**
 * A reading of the clock that runs from when the phone started, also while it sleeps. Unlike the time of day, nobody
 * can change it, but it says nothing about a reading from before a restart.
 */
@Serializable
data class BootClockTime(val bootCount: Int, val sinceBoot: Duration) {
    /** Null when the phone has restarted since [earlier]. */
    fun since(earlier: BootClockTime): Duration? =
        if (bootCount == earlier.bootCount) sinceBoot - earlier.sinceBoot else null
}

/** A walk to a saved stop, still running until [recordedSeconds] is set. */
@Serializable
data class WalkRecording(
    val naptanId: String,
    val startedAt: BootClockTime,
    /** Null when it was unknown. */
    val walkSecondsAtStart: Int?,
    val recordedSeconds: Int? = null,
) {
    val canBeAccepted: Boolean get() = recordedSeconds != null && recordedSeconds in ACCEPTED_WALK_SECONDS

    /** Null when the phone has restarted, so the walk cannot be timed any more. */
    fun elapsed(now: BootClockTime): Duration? = now.since(startedAt)

    /** Null as for [elapsed]. Rounded up, so the user is never told they have longer than they do. */
    fun stopped(at: BootClockTime): WalkRecording? = elapsed(at)?.let {
        copy(recordedSeconds = -Math.floorDiv(-it.inWholeMilliseconds, 1000L).toInt())
    }
}
