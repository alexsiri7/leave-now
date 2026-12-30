package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import net.interstellarai.leavenow.ui.Words
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The phone's notification of a change to the followed journey. */
interface ChangeNotification {
    /** False once the user has dismissed it. */
    suspend fun showsChanged(): Boolean

    /** In place of the one there was. Alerts only if it [isNew]. */
    fun showChanged(alert: ChangeAlert, isNew: Boolean)

    fun hideChanged()
}

/** Alerts once for each change, also across processes, and leaves the alert away if the user dismisses it. */
suspend fun ChangeNotification.follow(
    alarms: Alarms,
    words: () -> Words,
    now: () -> Instant = Clock.System::now,
): Nothing = alarms.current.collectLatest { alarm ->
    val journey = alarm as? FollowedJourney
    val change = journey?.changeToConfirm ?: return@collectLatest hideChanged()
    var shown: ChangeAlert? = null
    while (true) {
        val alert = journey.changeAlert(words(), now()) ?: return@collectLatest
        val isNew = !change.isTold
        if (isNew || alert != shown && showsChanged()) showChanged(alert, isNew)
        if (isNew) {
            // Emits the journey again, which ends this.
            alarms.changeJourney(journey.startedAt) { latest ->
                if (latest.change == change) latest.copy(change = change.copy(isTold = true)) else latest
            }
        }
        shown = alert
        delay(1.seconds)
    }
}
