package net.interstellarai.leavenow.alarm

import kotlinx.serialization.Serializable
import net.interstellarai.leavenow.tfl.TransportMode
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** A way that the user chose, as it was planned then. Do not log it: the destination may be where the user lives. */
@Serializable
data class FollowedJourney(
    override val startedAt: Instant,
    val destination: String,
    val leaveAt: Instant,
    val arrivesAt: Instant,
    /** How long before [leaveAt] the alarm sounds, if at least that much is left when it starts. */
    val timeToGetOutSeconds: Int,
    val walkSeconds: Int,
    /** Empty for a walk all the way. */
    val rides: List<Ride>,
    val alarmAt: Instant = leaveAt,
    val sound: Sound = Sound.Waiting,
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
        if (now - leaveAt > 1.minutes) return null
        val beforeLeaving = leaveAt - timeToGetOutSeconds.seconds
        return copy(startedAt = now, alarmAt = if (beforeLeaving >= now) beforeLeaving else leaveAt).tick(now)
    }

    override fun tick(now: Instant): FollowedJourney =
        if (sound == Sound.Waiting && now >= alarmAt) copy(sound = Sound.Sounding) else this

    override fun isOver(now: Instant): Boolean = now >= leaveAt + OVER_AFTER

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

/** As long as an alarm for a departure goes on saying to leave now. */
private val OVER_AFTER: Duration = 5.minutes
