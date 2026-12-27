package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TflException
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Keeps the prediction of whichever alarm for a departure is active up to date, until cancelled. */
suspend fun track(
    alarms: Alarms,
    loadDepartures: suspend (naptanId: String, mode: TransportMode) -> List<Departure>,
    now: () -> Instant = Clock.System::now,
) = alarms.current
    .map { alarm -> (alarm as? AlarmSession)?.takeIf { it.isActive }?.startedAt }
    .distinctUntilChanged()
    .collectLatest { startedAt ->
        while (startedAt != null) {
            val session = alarms.current.value as? AlarmSession ?: break
            val askedByTfl = try {
                alarms.refreshed(startedAt, loadDepartures(session.naptanId, session.mode))
                Duration.ZERO
            } catch (e: TflException) {
                alarms.refreshFailed(startedAt)
                (e.failure as? TflFailure.RateLimited)?.retryAfterSeconds?.seconds ?: Duration.ZERO
            } catch (_: IOException) { // The settings, which hold the TfL key, could not be read.
                alarms.refreshFailed(startedAt)
                Duration.ZERO
            }
            val interval = (alarms.current.value as? AlarmSession)?.refreshInterval(now()) ?: break
            delay(maxOf(interval, askedByTfl))
        }
    }
