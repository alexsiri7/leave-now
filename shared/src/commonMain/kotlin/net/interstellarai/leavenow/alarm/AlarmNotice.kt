package net.interstellarai.leavenow.alarm

import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_at
import net.interstellarai.leavenow.alarm_departure
import net.interstellarai.leavenow.alarm_leave_in
import net.interstellarai.leavenow.alarm_leave_now
import net.interstellarai.leavenow.alarm_leave_soon
import net.interstellarai.leavenow.alarm_not_allowed
import net.interstellarai.leavenow.journey_checked_ago
import net.interstellarai.leavenow.journey_checked_just_now
import net.interstellarai.leavenow.journey_no_way
import net.interstellarai.leavenow.journey_planned_arrival
import net.interstellarai.leavenow.journey_planned_arrival_late
import net.interstellarai.leavenow.journey_still_checking
import net.interstellarai.leavenow.trip_ride_off_at
import net.interstellarai.leavenow.trip_to_arriving
import net.interstellarai.leavenow.trip_walk_to
import net.interstellarai.leavenow.ui.Words
import net.interstellarai.leavenow.ui.leaveAtText
import net.interstellarai.leavenow.walk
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
)

fun Alarm.notice(words: Words, now: Instant, mayBeLate: Boolean): AlarmNotice = when (this) {
    is FollowedJourney -> AlarmNotice(
        title(words, now),
        listOfNotNull(
            if (noWay) null else way(words),
            if (noWay) null else plannedArrival(words),
            if (noWay && !isTimeToLeave(now)) words.text(Res.string.journey_still_checking) else null,
            soundsAt?.let { words.alarmAt(it) },
        ).joinToString(" · "),
        listOfNotNull(
            checkAge(words, now),
            if (mayBeLate) words.text(Res.string.alarm_not_allowed) else null,
        ).joinToString(" · ").ifEmpty { null },
        isTimeToLeave(now),
    )
    is ActiveTrip -> AlarmNotice(
        stepTitle(words),
        words.text(Res.string.trip_to_arriving, destination, words.clockTime(expectedArrival)),
        warnings = null,
        isTimeToLeave = false,
    )
}

/** What to do now. */
fun ActiveTrip.stepTitle(words: Words): String {
    val ride = step.ride
    val to = step.to ?: destination
    return if (ride == null) {
        val minutes = (step.endsAt - step.startsAt).inWholeMinutesRounded
        words.text(Res.string.trip_walk_to, to, minutes)
    } else {
        words.text(Res.string.trip_ride_off_at, ride.name, to)
    }
}

val Duration.inWholeMinutesRounded: Long get() = (this + 30.seconds).inWholeMinutes

/** When to leave, by the clock until it counts down. With no way left, that instead. */
fun FollowedJourney.title(words: Words, now: Instant): String = when {
    noWay -> noWayTitle(words)
    isTimeToLeave(now) -> words.text(Res.string.alarm_leave_now)
    isHoursAway(now) -> words.leaveAtText(leaveAt, now)
    else -> when (val minutes = minutesToLeave(now)) {
        0L -> words.text(Res.string.alarm_leave_soon)
        else -> words.text(Res.string.alarm_leave_in, minutes)
    }
}

/** How long before the time to leave a journey starts to count down. */
val COUNTS_DOWN_FROM = 1.hours

fun FollowedJourney.isHoursAway(now: Instant): Boolean = leaveAt - now > COUNTS_DOWN_FROM

/** Rounded up, so that it says 3 when the alarm sounds 3 minutes before the time to leave. Zero is less than one. */
fun FollowedJourney.minutesToLeave(now: Instant): Long {
    val left = leaveAt - now
    return if (left < 1.minutes) 0 else (left.inWholeSeconds + 59) / 60
}

fun FollowedJourney.noWayTitle(words: Words): String =
    words.text(Res.string.journey_no_way, destination)

/** Null while the last answers came. */
fun FollowedJourney.checkAge(words: Words, now: Instant): String? = staleSince(now)?.let {
    val minutes = (now - it).inWholeMinutes
    if (minutes < 1) {
        words.text(Res.string.journey_checked_just_now)
    } else {
        words.text(Res.string.journey_checked_ago, minutes)
    }
}

fun FollowedJourney.way(words: Words): String {
    val rides = wayNames.ifEmpty { words.text(Res.string.walk) }
    return words.text(Res.string.alarm_departure, rides, destination)
}

/** Also how late that is for the time that the user chose. */
fun FollowedJourney.plannedArrival(words: Words): String {
    val time = words.clockTime(arrivesAt)
    return if (isLate) {
        words.text(Res.string.journey_planned_arrival_late, time, minutesLate)
    } else {
        words.text(Res.string.journey_planned_arrival, time)
    }
}

fun Words.alarmAt(time: Instant): String = text(Res.string.alarm_at, clockTime(time))
