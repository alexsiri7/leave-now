package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_leave_at_for
import net.interstellarai.leavenow.logWarning
import net.interstellarai.leavenow.storage.StorageException
import net.interstellarai.leavenow.storage.StoredValue
import net.interstellarai.leavenow.ui.Words
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** An alarm that the phone itself keeps and sounds, whether the app runs or not, as an iPhone does. */
interface PhoneAlarm {
    /** The user can withdraw this at any time. One that the phone has accepted may then be gone, or make no sound. */
    val isAllowed: Boolean

    /** When it sounds, or since when it has. Null when there is none. */
    val at: Instant?

    /** The id of the last one that the user stopped on the phone, also while the app was closed. */
    val stopped: String?

    /** In place of the one there was. Returns false, and changes nothing, if the phone refuses. */
    suspend fun set(id: String, at: Instant, title: String): Boolean

    /** Also stops its sound. */
    fun end()
}

/** An alarm that the phone has accepted. Do not log it: the title names the destination. */
@Serializable
data class AcceptedAlarm(
    /** The [FollowedJourney.startedAt] of the journey that it is for. */
    val journey: Instant,
    val title: String,
    /** A new one for each, as in [PhoneAlarm.stopped]. */
    val id: String,
)

/** How long after the user has stopped an alarm the phone may take to tell. */
private val STOP_IS_TOLD_WITHIN = 3.seconds

/** Keeps the [phone]'s alarm in step with that of a followed journey. */
class AlarmOfPhone(
    private val phone: PhoneAlarm,
    private val words: Words,
    /**
     * The last one that the phone has accepted. Stored, because the user can stop it while the app is closed.
     */
    private val stored: StoredValue<AcceptedAlarm>,
    private val now: () -> Instant = Clock.System::now,
    /** Tells the user that the time to leave has passed, of a journey whose alarm they have not stopped. */
    private val showMissed: (journey: FollowedJourney, isAllowed: Boolean) -> Unit,
) {
    private var accepted: AcceptedAlarm? = null
    private var isRead = false

    /** The [AcceptedAlarm.journey] of the last alarm that the user had stopped on the phone when its journey ended. */
    private var stoppedJourney: Instant? = null

    /** Has [alarms] take up what an earlier process followed, as soon as it can be read. */
    suspend fun restore(alarms: Alarms) {
        (alarms.restoreWhenReadable() as? FollowedJourney)?.let(::showIfMissed)
    }

    /** Once the [journey] has ended, because only then is it sure what the user has stopped. */
    private fun showIfMissed(journey: FollowedJourney) {
        // The journey itself does not know of a stop while the app was closed.
        val isStopped = journey.sound == FollowedJourney.Sound.Stopped || journey.startedAt == stoppedJourney
        if (!isStopped) showMissed(journey, phone.isAllowed)
    }

    /** Returns false if the phone refuses. */
    suspend fun follow(alarm: Alarm?): Boolean {
        val journey = alarm as? FollowedJourney
        val soundsAt = journey?.soundsAt
        return when {
            soundsAt != null -> set(soundsAt, journey)
            journey?.isSounding == true -> hasSounded(journey) || set(now() + 1.seconds, journey)
            else -> {
                phone.end()
                if (alarm == null) {
                    accepted()?.let { if (it.id == phone.stopped) stoppedJourney = it.journey }
                    keep(null)
                }
                true
            }
        }
    }

    /** False when it has yet to sound for that, as when a change leaves less than the time to get out. */
    private suspend fun hasSounded(journey: FollowedJourney): Boolean {
        val at = phone.at
        return when {
            !isFor(journey) -> false
            at != null -> phone.isAllowed && at <= now() + 1.seconds
            // Gone, which it also is when the phone has dropped it.
            else -> withTimeoutOrNull(STOP_IS_TOLD_WITHIN) { while (!isStopped(journey)) delay(100.milliseconds) } != null
        }
    }

    /** Whether the user has stopped the alarm of the [journey] on the phone. */
    private suspend fun isStopped(journey: FollowedJourney): Boolean = isFor(journey) && accepted()?.id == phone.stopped

    private suspend fun isFor(journey: FollowedJourney): Boolean = accepted()?.journey == journey.startedAt

    private suspend fun set(at: Instant, journey: FollowedJourney): Boolean {
        val title = with(journey) {
            if (noWay) noWayTitle(words) else words.text(Res.string.alarm_leave_at_for, words.clockTime(leaveAt), destination)
        }
        val isSet = phone.at?.let { (it - at).absoluteValue < 1.seconds } == true
        if (phone.isAllowed && isSet && isFor(journey) && accepted()?.title == title) return true
        val id = Uuid.random().toString()
        if (phone.set(id, at, title)) {
            keep(AcceptedAlarm(journey.startedAt, title, id))
            return true
        }
        // One at an earlier known time is better than none, but not one for another journey.
        if (!isFor(journey)) phone.end()
        if (phone.at == null) keep(null)
        return false
    }

    private suspend fun accepted(): AcceptedAlarm? {
        if (!isRead) {
            try {
                accepted = stored.read()
                isRead = true
            } catch (e: StorageException) {
                // An alarm that the user has stopped may then sound again, which is better than one that never does.
                logWarning("AlarmOfPhone", "The phone's alarm cannot be read", e)
            }
        }
        return accepted
    }

    private suspend fun keep(alarm: AcceptedAlarm?) {
        if (alarm == accepted()) return
        accepted = alarm
        isRead = true
        try {
            if (alarm == null) stored.delete() else stored.write(alarm)
        } catch (e: StorageException) {
            logWarning("AlarmOfPhone", "The phone's alarm is not stored", e)
        }
    }

    /** Lets [alarms] know what the user does with the phone's alarm and when time runs out, until cancelled. */
    suspend fun keepUp(alarms: Alarms) {
        while (true) {
            alarms.tick()
            (alarms.current.value as? FollowedJourney)?.let { keepUp(alarms, it) }
            alarms.endIfOver()?.let(::showIfMissed)
            delay(1.seconds)
        }
    }

    private suspend fun keepUp(alarms: Alarms, journey: FollowedJourney) {
        if (journey.soundsAt == null && !journey.isSounding) return
        val at = phone.at
        when {
            journey.isSounding && isStopped(journey) -> alarms.silence()
            // While it may be late, each tick does so.
            !phone.isAllowed || at == null -> if (!alarms.mayBeLate.value) alarms.setAgain()
            journey.isSounding && isFor(journey) && now() >= at + UNANSWERED_FOR -> alarms.soundTimedOut()
        }
    }
}
