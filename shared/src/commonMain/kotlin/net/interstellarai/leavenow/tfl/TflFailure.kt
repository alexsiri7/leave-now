package net.interstellarai.leavenow.tfl

sealed interface TflFailure {
    /** [retryAfterSeconds] is null when TfL did not say how long to wait. */
    data class RateLimited(val retryAfterSeconds: Int?) : TflFailure
    data object InvalidKey : TflFailure
    data object ServerError : TflFailure
    data object Unreachable : TflFailure
    data object Unexpected : TflFailure
}

/** Carries no cause: Ktor's exception messages contain the request URL, and with it the app key. */
class TflException(val failure: TflFailure) : Exception("TfL request failed: $failure")
