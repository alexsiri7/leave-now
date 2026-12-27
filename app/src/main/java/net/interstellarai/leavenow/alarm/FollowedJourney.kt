package net.interstellarai.leavenow.alarm

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import net.interstellarai.leavenow.tfl.TransportMode
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** A way that the user chose, as it was planned then. Do not log it: the destination may be where the user lives. */
@Serializable
data class FollowedJourney(
    override val startedAt: Instant,
    val destination: String,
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
) : Alarm {
    /** [mode] is null when TfL names no line, and [name] is then its description of the ride. */
    @Serializable
    data class Ride(val name: String, val mode: TransportMode?)

    /** The user stops the sound, or it goes unanswered. Either way the journey goes on. */
    @Serializable
    enum class Sound { Waiting, Sounding, Stopped, Unanswered }

    override val soundsAt: Instant? get() = alarmAt.takeIf { sound == Sound.Waiting }

    override val isSounding get() = sound == Sound.Sounding

    override fun start(now: Instant): FollowedJourney? {
        val late = now - leaveAt
        val planned = when {
            late <= Duration.ZERO -> this
            leavesAnyTime -> copy(leaveAt = now, arrivesAt = arrivesAt + late)
            late > 1.minutes -> return null
            else -> this
        }
        return planned.copy(startedAt = now, alarmAt = if (alarmAt >= now) alarmAt else planned.leaveAt).tick(now)
    }

    override fun tick(now: Instant): FollowedJourney =
        if (sound == Sound.Waiting && now >= alarmAt) copy(sound = Sound.Sounding) else this

    override fun isOver(now: Instant): Boolean = now >= leaveAt + UNANSWERED_FOR

    fun isTimeToLeave(now: Instant): Boolean = now >= leaveAt

    /** As the user stops the sound. Null from the time to leave, when that ends the journey. */
    fun silenced(now: Instant): FollowedJourney? = when {
        isTimeToLeave(now) -> null
        isSounding -> copy(sound = Sound.Stopped)
        else -> this
    }

    /** As nobody stops the sound. */
    fun unanswered(): FollowedJourney = if (isSounding) copy(sound = Sound.Unanswered) else this

    /** Whether the phone must not sleep. Until then, Android's own alarm wakes it in time. */
    fun needsAwake(now: Instant): Boolean = sound != Sound.Waiting || alarmAt - now < 1.minutes
}
