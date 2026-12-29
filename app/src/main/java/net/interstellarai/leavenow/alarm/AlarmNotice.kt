package net.interstellarai.leavenow.alarm

import android.content.Context
import android.content.res.Resources
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.ui.clockTime
import net.interstellarai.leavenow.ui.leaveAtText
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** What the notifications of an alarm or a trip say. */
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
            if (noWay) null else way(context.resources),
            if (noWay) null else context.plannedArrival(this),
            if (noWay && !isTimeToLeave(now)) context.getString(R.string.journey_still_checking) else null,
            soundsAt?.let { context.alarmAt(it) },
        ).joinToString(" · "),
        listOfNotNull(
            checkAge(context.resources, now),
            if (mayBeLate) context.getString(R.string.alarm_not_allowed) else null,
        ).joinToString(" · ").ifEmpty { null },
        isTimeToLeave(now),
        soundStopsAlone = true,
    )
    is ActiveTrip -> AlarmNotice(
        stepTitle(context.resources),
        context.getString(R.string.trip_to_arriving, destination, context.clockTime(expectedArrival, london)),
        warnings = null,
        isTimeToLeave = false,
        soundStopsAlone = false,
    )
}

/** What to do now. */
internal fun ActiveTrip.stepTitle(resources: Resources): String {
    val ride = step.ride
    val to = step.to ?: destination
    return if (ride == null) {
        val minutes = (step.endsAt - step.startsAt).inWholeMinutesRounded
        resources.getString(R.string.trip_walk_to, to, minutes)
    } else {
        resources.getString(R.string.trip_ride_off_at, ride.name, to)
    }
}

internal val Duration.inWholeMinutesRounded: Long get() = (this + 30.seconds).inWholeMinutes

fun Countdown.notice(resources: Resources) = AlarmNotice(
    title(resources),
    arrival(resources),
    warnings(resources),
    isTimeToLeave = minutesToLeave == null,
    soundStopsAlone = false,
)

/** When to leave, by the clock until it counts down. With no way left, that instead. */
internal fun FollowedJourney.title(context: Context, now: Instant): String = when {
    noWay -> noWayTitle(context.resources)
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

internal fun FollowedJourney.noWayTitle(resources: Resources): String =
    resources.getString(R.string.journey_no_way, destination)

/** Null while the last answers came. */
internal fun FollowedJourney.checkAge(resources: Resources, now: Instant): String? = staleSince(now)?.let {
    val minutes = (now - it).inWholeMinutes
    if (minutes < 1) {
        resources.getString(R.string.journey_checked_just_now)
    } else {
        resources.getString(R.string.journey_checked_ago, minutes)
    }
}

internal fun FollowedJourney.way(resources: Resources): String {
    val rides = wayNames.ifEmpty { resources.getString(R.string.walk) }
    return resources.getString(R.string.alarm_departure, rides, destination)
}

/** Also how late that is for the time that the user chose. */
internal fun Context.plannedArrival(journey: FollowedJourney): String {
    val time = clockTime(journey.arrivesAt, london)
    return if (journey.isLate) {
        getString(R.string.journey_planned_arrival_late, time, journey.minutesLate)
    } else {
        getString(R.string.journey_planned_arrival, time)
    }
}

internal fun Context.alarmAt(time: Instant): String = getString(R.string.alarm_at, clockTime(time, london))
