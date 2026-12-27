package net.interstellarai.leavenow.alarm

import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** What the one alarm is for. */
sealed interface Alarm {
    /** Tells this alarm from any other. */
    val startedAt: Instant

    /** When it is to sound. Null once it has. */
    val soundsAt: Instant?

    val isSounding: Boolean

    /** As it is when it starts at [now]. Null when that is too late. */
    fun start(now: Instant): Alarm?

    /** Call when [soundsAt] may have been reached. Makes it sound once. */
    fun tick(now: Instant): Alarm

    /** Whether it is of no more use, even if nobody has ended it. */
    fun isOver(now: Instant): Boolean
}

/** How long it sounds, and how long it says to leave now, while nobody ends it. */
internal val UNANSWERED_FOR = 5.minutes
