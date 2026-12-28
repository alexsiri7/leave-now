package net.interstellarai.leavenow.alarm

import android.content.Context
import android.content.res.Resources
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.ui.clockTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** What the user is told when the followed journey has changed. */
data class ChangeAlert(val title: String, val text: String)

/** Null while there is no change to tell. */
internal fun FollowedJourney.changeAlert(context: Context, now: Instant): ChangeAlert? {
    val change = changeToConfirm ?: return null
    val resources = context.resources
    val title = when (change.kind) {
        Change.Kind.TakeOther -> takeInstead(resources)
        Change.Kind.LeaveEarlier -> resources.getString(R.string.change_leave_earlier)
        Change.Kind.ArriveLate -> resources.getString(R.string.change_arrive_late)
        Change.Kind.NoWay -> noWayTitle(resources)
    }
    // What to do comes first, because a notification that is not opened shows one line.
    val toDo = when {
        noWay -> listOf(resources.getString(R.string.journey_still_checking))
        else -> listOf(context.newTimeToLeave(this, change, now), way(resources), context.arrivalInTime(this))
    }
    return ChangeAlert(title, (toDo + change.cause.text(resources)).joinToString(" · "))
}

internal fun FollowedJourney.takeInstead(resources: Resources): String =
    if (rides.isEmpty()) resources.getString(R.string.change_walk) else resources.getString(R.string.change_take_other, wayNames)

private fun Context.newTimeToLeave(journey: FollowedJourney, change: Change, now: Instant): String {
    val (time, before) = listOf(journey.leaveAt, change.leaveAtBefore).map { clockTime(it, london) }
    return when {
        journey.leaveAt - now < 1.minutes -> getString(R.string.alarm_leave_now)
        time == before -> getString(R.string.alarm_leave_at, time)
        else -> getString(R.string.change_leave_at_instead, time, before)
    }
}

internal fun Context.arrivalInTime(journey: FollowedJourney): String {
    val arriveBy = journey.arriveBy
    if (arriveBy == null || journey.isLate) return plannedArrival(journey)
    return getString(R.string.change_still_in_time, clockTime(journey.arrivesAt, london), clockTime(arriveBy, london))
}

internal fun Cause.text(resources: Resources): String {
    val what = what.ifEmpty { resources.getString(R.string.walk) }
    return when (kind) {
        Cause.Kind.Stopped -> resources.getString(R.string.cause_stopped, what, status)
        Cause.Kind.Dropped -> resources.getString(R.string.alarm_dropped, what)
        Cause.Kind.NotPlanned -> resources.getString(R.string.cause_not_planned, what)
        Cause.Kind.Late -> resources.getString(R.string.cause_late, what)
        Cause.Kind.Missed -> resources.getString(R.string.cause_missed, what)
        Cause.Kind.Moved -> resources.getString(R.string.cause_moved, what)
    }
}
