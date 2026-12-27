package net.interstellarai.leavenow.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.tfl.london
import java.time.ZoneId
import java.util.Formatter
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/** In the phone's time zone when [zone] is null. */
@Composable
internal fun clockTime(time: Instant, zone: ZoneId? = null): String = LocalContext.current.clockTime(time, zone)

/** As the composable one. */
internal fun Context.clockTime(time: Instant, zone: ZoneId?): String = formatted(time, zone, DateUtils.FORMAT_SHOW_TIME)

/** In London. Null for today. */
internal fun Context.dayUnlessToday(time: Instant, now: Instant): String? {
    val today = now.toJavaInstant().atZone(london).toLocalDate()
    return when (time.toJavaInstant().atZone(london).toLocalDate()) {
        today -> null
        today.plusDays(1) -> getString(R.string.journey_tomorrow)
        else -> weekdayAndDate(time, london)
    }
}

/** By the clock in London, with the day unless it is today. */
internal fun Context.leaveAtText(leaveAt: Instant, now: Instant): String {
    val time = clockTime(leaveAt, london)
    return when (val day = dayUnlessToday(leaveAt, now)) {
        null -> getString(R.string.alarm_leave_at, time)
        else -> getString(R.string.journey_leave_on_day, day, time)
    }
}

/** Such as `Mon, Jan 4`, in the user's language. */
private fun Context.weekdayAndDate(time: Instant, zone: ZoneId): String = formatted(
    time,
    zone,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL,
)

private fun Context.formatted(time: Instant, zone: ZoneId?, flags: Int): String {
    val millis = time.toEpochMilliseconds()
    return DateUtils.formatDateRange(this, Formatter(), millis, millis, flags, zone?.id).toString()
}
