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

sealed interface WalkDistance {
    val metres: Double

    data class Street(override val metres: Double) : WalkDistance

    /** Used only when no street distance is known. */
    data class StraightLine(override val metres: Double) : WalkDistance
}

private val STREET_METRES_PER_STRAIGHT_LINE_METRE = BigDecimal("1.25")

/**
 * Rounded up, so the user is never told they have longer than they do.
 *
 * @throws ArithmeticException when the time does not fit in an [Int].
 */
fun walkSeconds(distance: WalkDistance, pace: Pace, entryOverheadSeconds: Int): Int {
    require(entryOverheadSeconds >= 0) { "Entry overhead must be 0 s or more, was $entryOverheadSeconds" }
    // Decimal, because in binary floating point 69 m at 1.15 m/s comes to just over 60 s and rounds up to 61.
    val metres = BigDecimal.valueOf(distance.metres)
    val streetMetres = when (distance) {
        is WalkDistance.Street -> metres
        is WalkDistance.StraightLine -> metres * STREET_METRES_PER_STRAIGHT_LINE_METRE
    }
    val walking = streetMetres.divide(BigDecimal.valueOf(pace.metresPerSecond), 0, RoundingMode.CEILING)
    return Math.addExact(walking.intValueExact(), entryOverheadSeconds)
}

/** Null when the stop has no exact walk time and the distance is unknown, such as when location is refused. */
fun savedStopWalkSeconds(
    exactWalkSeconds: Int?,
    distance: WalkDistance?,
    pace: Pace,
    entryOverheadSeconds: Int,
): Int? = exactWalkSeconds ?: distance?.let { walkSeconds(it, pace, entryOverheadSeconds) }

/** Whether the user can still walk to a departure that is [timeLeft] away. */
fun isCatchable(timeLeft: Duration, walkSeconds: Int, bufferSeconds: Int): Boolean =
    timeLeft >= walkSeconds.seconds + bufferSeconds.seconds

/** Rounded up, like the walk time itself. */
internal fun wholeMinutes(walkSeconds: Int): Int = (walkSeconds + 59) / 60
