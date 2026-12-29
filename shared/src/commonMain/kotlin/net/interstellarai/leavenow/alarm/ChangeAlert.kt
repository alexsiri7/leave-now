package net.interstellarai.leavenow.alarm

import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_dropped
import net.interstellarai.leavenow.alarm_leave_at
import net.interstellarai.leavenow.alarm_leave_now
import net.interstellarai.leavenow.cause_late
import net.interstellarai.leavenow.cause_missed
import net.interstellarai.leavenow.cause_moved
import net.interstellarai.leavenow.cause_not_planned
import net.interstellarai.leavenow.cause_stopped
import net.interstellarai.leavenow.change_arrive_late
import net.interstellarai.leavenow.change_leave_at_instead
import net.interstellarai.leavenow.change_leave_earlier
import net.interstellarai.leavenow.change_still_in_time
import net.interstellarai.leavenow.change_take_other
import net.interstellarai.leavenow.change_walk
import net.interstellarai.leavenow.journey_still_checking
import net.interstellarai.leavenow.ui.Words
import net.interstellarai.leavenow.walk
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** What the user is told when the followed journey has changed. */
data class ChangeAlert(val title: String, val text: String)

/** Null while there is no change to tell. */
fun FollowedJourney.changeAlert(words: Words, now: Instant): ChangeAlert? {
    val change = changeToConfirm ?: return null
    val title = when (change.kind) {
        Change.Kind.TakeOther -> takeInstead(words)
        Change.Kind.LeaveEarlier -> words.text(Res.string.change_leave_earlier)
        Change.Kind.ArriveLate -> words.text(Res.string.change_arrive_late)
        Change.Kind.NoWay -> noWayTitle(words)
    }
    // What to do comes first, because a notification that is not opened shows one line.
    val toDo = when {
        noWay -> listOf(words.text(Res.string.journey_still_checking))
        else -> listOf(newTimeToLeave(words, change, now), way(words), arrivalInTime(words))
    }
    return ChangeAlert(title, (toDo + change.cause.text(words)).joinToString(" · "))
}

fun FollowedJourney.takeInstead(words: Words): String =
    if (rides.isEmpty()) words.text(Res.string.change_walk) else words.text(Res.string.change_take_other, wayNames)

private fun FollowedJourney.newTimeToLeave(words: Words, change: Change, now: Instant): String {
    val (time, before) = listOf(leaveAt, change.leaveAtBefore).map(words::clockTime)
    return when {
        leaveAt - now < 1.minutes -> words.text(Res.string.alarm_leave_now)
        time == before -> words.text(Res.string.alarm_leave_at, time)
        else -> words.text(Res.string.change_leave_at_instead, time, before)
    }
}

fun FollowedJourney.arrivalInTime(words: Words): String {
    val arriveBy = arriveBy
    if (arriveBy == null || isLate) return plannedArrival(words)
    return words.text(Res.string.change_still_in_time, words.clockTime(arrivesAt), words.clockTime(arriveBy))
}

fun Cause.text(words: Words): String {
    val what = what.ifEmpty { words.text(Res.string.walk) }
    return when (kind) {
        Cause.Kind.Stopped -> words.text(Res.string.cause_stopped, what, status.orEmpty())
        Cause.Kind.Dropped -> words.text(Res.string.alarm_dropped, what)
        Cause.Kind.NotPlanned -> words.text(Res.string.cause_not_planned, what)
        Cause.Kind.Late -> words.text(Res.string.cause_late, what)
        Cause.Kind.Missed -> words.text(Res.string.cause_missed, what)
        Cause.Kind.Moved -> words.text(Res.string.cause_moved, what)
    }
}
