package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.io.IOException
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Keeps the prediction of whichever live departure is followed up to date, until cancelled. */
suspend fun track(
    alarms: Alarms,
    loadDepartures: suspend (naptanId: String, mode: TransportMode) -> List<Departure>,
    now: () -> Instant = Clock.System::now,
) = alarms.current
    .map { alarm -> alarm?.tracked?.takeIf { it.isActive }?.startedAt }
    .distinctUntilChanged()
    .collectLatest { startedAt ->
        while (startedAt != null) {
            val askedByTfl = refresh(alarms, loadDepartures) ?: break
            val interval = alarms.current.value?.tracked?.refreshInterval(now()) ?: break
            delay(maxOf(interval, askedByTfl))
        }
    }

/** Asks about the followed departure once. Returns how long TfL asks to wait, or null when none is followed. */
suspend fun refresh(
    alarms: Alarms,
    loadDepartures: suspend (naptanId: String, mode: TransportMode) -> List<Departure>,
): Duration? {
    val session = alarms.current.value?.tracked?.takeIf { it.isActive } ?: return null
    return try {
        alarms.refreshed(session.startedAt, loadDepartures(session.naptanId, session.mode))
        Duration.ZERO
    } catch (e: TflException) {
        alarms.refreshFailed(session.startedAt)
        (e.failure as? TflFailure.RateLimited)?.retryAfterSeconds?.seconds ?: Duration.ZERO
    } catch (_: IOException) { // The settings, which hold the TfL key, could not be read.
        alarms.refreshFailed(session.startedAt)
        Duration.ZERO
    }
}
