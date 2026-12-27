package net.interstellarai.leavenow.tfl

import java.time.LocalDateTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toKotlinInstant

/** When the user wants to travel. [at] is London time, to the minute. */
data class ChosenTime(val kind: Kind, val at: LocalDateTime) {
    enum class Kind { LeaveAt, ArriveBy }

    val instant: Instant get() = at.toLondonInstant()

    /** Not before its minute is over. */
    fun hasPassed(now: Instant) = now >= instant + 1.minutes
}

internal fun LocalDateTime.toLondonInstant(): Instant = atZone(london).toInstant().toKotlinInstant()
