package net.interstellarai.leavenow.walk

import kotlin.jvm.JvmInline
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.round
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@JvmInline
value class Pace(val metresPerSecond: Double) {
    init {
        require(metresPerSecond > 0) { "Pace must be more than 0 m/s, was $metresPerSecond" }
    }
}

/** Far more than floating point is off by, and far less than a user can tell. */
private const val ROUNDING_ERROR_SECONDS = 1e-6

/**
 * For [metres] along the streets. Rounded up, so the user is never told they have longer than they do.
 *
 * @throws ArithmeticException when the time does not fit in an [Int].
 */
fun walkSeconds(metres: Double, pace: Pace, entryOverheadSeconds: Int): Int {
    require(entryOverheadSeconds >= 0) { "Entry overhead must be 0 s or more, was $entryOverheadSeconds" }
    val exact = metres / pace.metresPerSecond
    // In binary floating point 69 m at 1.15 m/s comes to just over 60 s, which would round up to 61.
    val walking = if (abs(exact - round(exact)) < ROUNDING_ERROR_SECONDS) round(exact) else ceil(exact)
    val seconds = walking + entryOverheadSeconds
    if (seconds > Int.MAX_VALUE) throw ArithmeticException("A walk of $seconds s is too long")
    return seconds.toInt()
}

/** Whether the user can still walk to a departure that is [timeLeft] away. */
fun isCatchable(timeLeft: Duration, walkSeconds: Int, bufferSeconds: Int): Boolean =
    timeLeft >= walkSeconds.seconds + bufferSeconds.seconds

/** Rounded up, like the walk time itself. */
fun wholeMinutes(walkSeconds: Int): Int = (walkSeconds + 59) / 60
