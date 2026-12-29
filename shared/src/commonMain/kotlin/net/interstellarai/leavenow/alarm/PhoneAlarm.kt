package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_leave_at_for
import net.interstellarai.leavenow.logWarning
import net.interstellarai.leavenow.storage.StorageException
import net.interstellarai.leavenow.storage.StoredValue
import net.interstellarai.leavenow.ui.Words
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** An alarm that the phone itself keeps and sounds, whether the app runs or not, as an iPhone does. */
interface PhoneAlarm {
    /** The user can withdraw this at any time. One that the phone has accepted may then be gone, or make no sound. */
    val isAllowed: Boolean

    /** When it sounds, or since when it has. Null when there is none, as once the user has stopped it. */
    val at: Instant?

    /** In place of the one there was. Returns false, and changes nothing, if the phone refuses. */
    suspend fun set(at: Instant, title: String): Boolean

    /** Also stops its sound. */
    fun end()
}

/** An alarm that the phone has accepted. Do not log it: the title names the destination. */
@Serializable
data class AcceptedAlarm(
    /** The [FollowedJourney.startedAt] of the journey that it is for. */
    val journey: Instant,
    val title: String,
)

/** Keeps the [phone]'s alarm in step with that of a followed journey. */
class AlarmOfPhone(
    private val phone: PhoneAlarm,
    private val words: Words,
    /**
     * The last one that the phone has accepted. Only for the journey of that one does no alarm mean that the user has
     * stopped it. Stored, because they can do so while the app is closed.
     */
    private val stored: StoredValue<AcceptedAlarm>,
    private val now: () -> Instant = Clock.System::now,
) {
    private var accepted: AcceptedAlarm? = null
    private var isRead = false

    /** Returns false if the phone refuses. */
    suspend fun follow(alarm: Alarm?): Boolean {
        val journey = alarm as? FollowedJourney
        val soundsAt = journey?.soundsAt
        return when {
            soundsAt != null -> set(soundsAt, journey)
            journey?.isSounding == true -> hasSounded(journey) || set(now() + 1.seconds, journey)
            else -> {
                phone.end()
                if (alarm == null) keep(null)
                true
            }
        }
    }

    /** False when it has yet to sound for that, as when a change leaves less than the time to get out. */
    private suspend fun hasSounded(journey: FollowedJourney): Boolean =
        phone.isAllowed && isFor(journey) && phone.at.let { it == null || it <= now() + 1.seconds }

    private suspend fun isFor(journey: FollowedJourney): Boolean = accepted()?.journey == journey.startedAt

    private suspend fun set(at: Instant, journey: FollowedJourney): Boolean {
        val title = with(journey) {
            if (noWay) noWayTitle(words) else words.text(Res.string.alarm_leave_at_for, words.clockTime(leaveAt), destination)
        }
        val wanted = AcceptedAlarm(journey.startedAt, title)
        val isSet = phone.at?.let { (it - at).absoluteValue < 1.seconds } == true
        if (phone.isAllowed && isSet && accepted() == wanted) return true
        if (phone.set(at, title)) {
            keep(wanted)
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
            if (!phone.isAllowed && !alarms.mayBeLate.value) alarms.setAgain()
            val journey = alarms.current.value as? FollowedJourney
            if (journey?.isSounding == true && isFor(journey)) {
                val since = phone.at
                when {
                    since == null -> alarms.silence()
                    now() >= since + UNANSWERED_FOR -> alarms.soundTimedOut()
                }
            }
            alarms.endIfOver()
            delay(1.seconds)
        }
    }
}
