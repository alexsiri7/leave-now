package net.interstellarai.leavenow.tfl

import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal val REFRESH_EVERY = 30.seconds
private val FIRST_RETRY_AFTER = 5.seconds

/**
 * Calls [load] again and again until cancelled, or until a failure that no retry can fix. Waits [every] after a
 * success. After any other failure each retry waits longer, until one succeeds. [load] records its own outcome, and
 * returns its failure.
 */
internal suspend fun keepRefreshing(every: Duration = REFRESH_EVERY, load: suspend () -> TflFailure?) {
    var retryAfter = Duration.ZERO
    while (true) {
        val failure = load()
        if (failure == null) {
            retryAfter = Duration.ZERO
            delay(every)
        } else {
            if (!failure.isRetried) return
            retryAfter = nextRetry(retryAfter, failure)
            delay(retryAfter)
        }
    }
}

internal val TflFailure.isRetried
    get() = when (this) {
        // Only the user can fix the key.
        TflFailure.InvalidKey -> false
        is TflFailure.RateLimited, TflFailure.ServerError, TflFailure.Unreachable, TflFailure.Unexpected -> true
    }

/** Always longer than [previous], which is zero for the first retry. */
internal fun nextRetry(previous: Duration, failure: TflFailure): Duration {
    val askedByTfl = (failure as? TflFailure.RateLimited)?.retryAfterSeconds?.seconds ?: Duration.ZERO
    return maxOf(previous * 2, FIRST_RETRY_AFTER, askedByTfl)
}
