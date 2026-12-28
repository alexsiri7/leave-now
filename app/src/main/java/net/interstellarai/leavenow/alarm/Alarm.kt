package net.interstellarai.leavenow.alarm

import net.interstellarai.leavenow.tfl.Departure
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The one thing that the app does for the user at a time: an alarm for a departure, a followed journey or a trip. */
sealed interface Alarm {
    /** Tells this alarm from any other. */
    val startedAt: Instant

    /** When it is to sound. Null once it has, and for a trip, which has no alarm. */
    val soundsAt: Instant?

    val isSounding: Boolean

    /** As it is when it starts at [now]. Null when that is too late. */
    fun start(now: Instant): Alarm?

    /** Call when [soundsAt] may have been reached. Makes it sound once. */
    fun tick(now: Instant): Alarm

    /** The live departure that its alarm follows. Null for a journey while TfL has yet to list one that fits, and for a trip. */
    val tracked: AlarmSession?

    /** [departures] is TfL's whole answer for the stop of [tracked]. */
    fun refreshed(departures: List<Departure>, now: Instant): Alarm

    /** As [refreshed], when no answer came. */
    fun refreshFailed(now: Instant): Alarm

    /** Whether it is of no more use, even if nobody has ended it. */
    fun isOver(now: Instant): Boolean
}

/** How long it sounds, and how long it says to leave now, while nobody ends it. */
internal val UNANSWERED_FOR = 5.minutes
