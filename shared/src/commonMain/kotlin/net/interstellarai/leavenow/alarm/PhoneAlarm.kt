package net.interstellarai.leavenow.alarm

import kotlinx.coroutines.delay
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_leave_at_for
import net.interstellarai.leavenow.ui.Words
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** An alarm that the phone itself keeps and sounds, whether the app runs or not, as an iPhone does. */
interface PhoneAlarm {
    /** When it sounds, or since when it has. Null when there is none, as once the user has stopped it. */
    val at: Instant?

    /** In place of the one there was. Returns false if the phone refuses. */
    suspend fun set(at: Instant, title: String): Boolean

    /** Also stops its sound. */
    fun end()
}

/** Keeps the [phone]'s alarm in step with that of a followed journey. */
class AlarmOfPhone(
    private val phone: PhoneAlarm,
    private val words: Words,
    private val now: () -> Instant = Clock.System::now,
) {
    /** Null until this process has set one. */
    private var title: String? = null

    /** Returns false if the phone refuses. */
    suspend fun follow(alarm: Alarm?): Boolean {
        val journey = alarm as? FollowedJourney
        val soundsAt = journey?.soundsAt
        return when {
            soundsAt != null -> set(soundsAt, journey)
            journey?.isSounding == true -> isSoundingSince(journey) || set(now() + 1.seconds, journey)
            else -> {
                phone.end()
                true
            }
        }
    }

    /** False when it has yet to sound for that, as when a change leaves less than the time to get out. */
    private fun isSoundingSince(journey: FollowedJourney): Boolean = when (val at = phone.at) {
        // The user has stopped it, unless this is only the start.
        null -> now() - journey.startedAt > 5.seconds
        else -> at <= now() + 1.seconds
    }

    private suspend fun set(at: Instant, journey: FollowedJourney): Boolean {
        val wanted = with(journey) {
            if (noWay) noWayTitle(words) else words.text(Res.string.alarm_leave_at_for, words.clockTime(leaveAt), destination)
        }
        val isSet = phone.at?.let { (it - at).absoluteValue < 1.seconds } == true
        if (isSet && title == wanted) return true
        return phone.set(at, wanted).also { if (it) title = wanted }
    }

    /** Lets [alarms] know what the user does with the phone's alarm and when time runs out, until cancelled. */
    suspend fun keepUp(alarms: Alarms) {
        while (true) {
            alarms.tick()
            if ((alarms.current.value as? FollowedJourney)?.isSounding == true) {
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
