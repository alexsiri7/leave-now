package net.interstellarai.leavenow.walk

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@JvmInline
value class Pace(val metresPerSecond: Double) {
    init {
        require(metresPerSecond > 0) { "Pace must be more than 0 m/s, was $metresPerSecond" }
    }
}

/**
 * For [metres] along the streets. Rounded up, so the user is never told they have longer than they do.
 *
 * @throws ArithmeticException when the time does not fit in an [Int].
 */
fun walkSeconds(metres: Double, pace: Pace, entryOverheadSeconds: Int): Int {
    require(entryOverheadSeconds >= 0) { "Entry overhead must be 0 s or more, was $entryOverheadSeconds" }
    // Decimal, because in binary floating point 69 m at 1.15 m/s comes to just over 60 s and rounds up to 61.
    val walking = BigDecimal.valueOf(metres).divide(BigDecimal.valueOf(pace.metresPerSecond), 0, RoundingMode.CEILING)
    return Math.addExact(walking.intValueExact(), entryOverheadSeconds)
}

/** Whether the user can still walk to a departure that is [timeLeft] away. */
fun isCatchable(timeLeft: Duration, walkSeconds: Int, bufferSeconds: Int): Boolean =
    timeLeft >= walkSeconds.seconds + bufferSeconds.seconds

/** Rounded up, like the walk time itself. */
internal fun wholeMinutes(walkSeconds: Int): Int = (walkSeconds + 59) / 60
