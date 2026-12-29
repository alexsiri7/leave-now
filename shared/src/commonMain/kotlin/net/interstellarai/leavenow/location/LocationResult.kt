package net.interstellarai.leavenow.location

import kotlin.time.Instant

sealed interface LocationResult {
    data class Found(val coordinates: Coordinates) : LocationResult

    /** The user has not allowed precise location. */
    data object Refused : LocationResult

    /** No fix in time, location is switched off, or Play services is missing. */
    data object Unavailable : LocationResult
}

/** Where the phone was [at] a time. */
data class Fix(val position: Coordinates, val at: Instant)

/** One that is further out would not tell a step of a trip from the next. */
const val ACCEPTED_METRES = 100f
