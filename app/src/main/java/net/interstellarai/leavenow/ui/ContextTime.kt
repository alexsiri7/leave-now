package net.interstellarai.leavenow.ui

import android.content.Context
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.tfl.london
import kotlin.time.Instant

// For notifications, which are written outside Compose. The pages have the same in the shared ClockTime.kt.

/** In London. Null for today. */
internal fun Context.dayUnlessToday(time: Instant, now: Instant): String? = when (londonDay(time, now)) {
    LondonDay.Today -> null
    LondonDay.Tomorrow -> getString(R.string.journey_tomorrow)
    LondonDay.Another -> weekdayAndDate(time, london)
}

/** By the clock in London, with the day unless it is today. */
internal fun Context.leaveAtText(leaveAt: Instant, now: Instant): String {
    val time = clockTime(leaveAt, london)
    return when (val day = dayUnlessToday(leaveAt, now)) {
        null -> getString(R.string.alarm_leave_at, time)
        else -> getString(R.string.journey_leave_on_day, day, time)
    }
}
