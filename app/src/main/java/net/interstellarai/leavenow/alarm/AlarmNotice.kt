package net.interstellarai.leavenow.alarm

import android.content.Context
import android.content.res.Resources
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.ui.clockTime
import net.interstellarai.leavenow.ui.leaveAtText
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** What the notifications of an alarm say. */
data class AlarmNotice(
    val title: String,
    val text: String,
    /** Null when there are none. */
    val warnings: String?,
    val isTimeToLeave: Boolean,
    /** Whether stopping the sound leaves the rest of the alarm on. */
    val soundStopsAlone: Boolean,
)

fun Alarm.notice(context: Context, now: Instant, mayBeLate: Boolean): AlarmNotice = when (this) {
    is AlarmSession -> countdown(now, mayBeLate).notice(context.resources)
    is FollowedJourney -> AlarmNotice(
        title(context, now),
        listOfNotNull(
            way(context.resources),
            context.plannedArrival(this),
            soundsAt?.let { context.alarmAt(it) },
        ).joinToString(" · "),
        if (mayBeLate) context.getString(R.string.alarm_not_allowed) else null,
        isTimeToLeave(now),
        soundStopsAlone = true,
    )
}

fun Countdown.notice(resources: Resources) = AlarmNotice(
    title(resources),
    arrival(resources),
    warnings(resources),
    isTimeToLeave = minutesToLeave == null,
    soundStopsAlone = false,
)

/** When to leave, by the clock until it counts down. */
internal fun FollowedJourney.title(context: Context, now: Instant): String = when {
    isTimeToLeave(now) -> context.getString(R.string.alarm_leave_now)
    isHoursAway(now) -> context.leaveAtText(leaveAt, now)
    else -> when (val minutes = minutesToLeave(now)) {
        0L -> context.getString(R.string.alarm_leave_soon)
        else -> context.getString(R.string.alarm_leave_in, minutes)
    }
}

/** How long before the time to leave a journey starts to count down. */
internal val COUNTS_DOWN_FROM = 1.hours

internal fun FollowedJourney.isHoursAway(now: Instant): Boolean = leaveAt - now > COUNTS_DOWN_FROM

/** Rounded up, so that it says 3 when the alarm sounds 3 minutes before the time to leave. Zero is less than one. */
internal fun FollowedJourney.minutesToLeave(now: Instant): Long {
    val left = leaveAt - now
    return if (left < 1.minutes) 0 else (left.inWholeSeconds + 59) / 60
}

private fun FollowedJourney.way(resources: Resources): String {
    val rides = rides.joinToString { it.name }.ifEmpty { resources.getString(R.string.walk) }
    return resources.getString(R.string.alarm_departure, rides, destination)
}

internal fun Context.plannedArrival(journey: FollowedJourney): String =
    getString(R.string.journey_planned_arrival, clockTime(journey.arrivesAt, london))

internal fun Context.alarmAt(time: Instant): String = getString(R.string.alarm_at, clockTime(time, london))
