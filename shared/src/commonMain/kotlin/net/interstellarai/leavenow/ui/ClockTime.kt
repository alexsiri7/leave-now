package net.interstellarai.leavenow.ui

import androidx.compose.runtime.Composable
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_leave_at
import net.interstellarai.leavenow.journey_leave_on_day
import net.interstellarai.leavenow.journey_tomorrow
import net.interstellarai.leavenow.tfl.londonZone
import net.interstellarai.leavenow.tfl.toLondonTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** As the phone writes it, in its own time zone when [zone] is null. */
@Composable
expect fun clockTime(time: Instant, zone: TimeZone? = null): String

/** In London, such as `Mon, Jan 4`, in the user's language. */
@Composable
expect fun weekdayAndDate(time: Instant): String

enum class LondonDay { Today, Tomorrow, Another }

fun londonDay(time: Instant, now: Instant): LondonDay {
    val today = now.toLondonTime().date
    return when (time.toLondonTime().date) {
        today -> LondonDay.Today
        today + DatePeriod(days = 1) -> LondonDay.Tomorrow
        else -> LondonDay.Another
    }
}

/** In London. Null for today. */
@Composable
fun dayUnlessToday(time: Instant, now: Instant): String? = when (londonDay(time, now)) {
    LondonDay.Today -> null
    LondonDay.Tomorrow -> stringResource(Res.string.journey_tomorrow)
    LondonDay.Another -> weekdayAndDate(time)
}

/** By the clock in London, with the day unless it is today. */
@Composable
fun leaveAtText(leaveAt: Instant, now: Instant): String {
    val time = clockTime(leaveAt, londonZone)
    return when (val day = dayUnlessToday(leaveAt, now)) {
        null -> stringResource(Res.string.alarm_leave_at, time)
        else -> stringResource(Res.string.journey_leave_on_day, day, time)
    }
}
