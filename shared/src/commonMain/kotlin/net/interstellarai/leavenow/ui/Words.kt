package net.interstellarai.leavenow.ui

import androidx.compose.runtime.Composable
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_leave_at
import net.interstellarai.leavenow.journey_leave_on_day
import net.interstellarai.leavenow.journey_tomorrow
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Instant

/** Writes in the user's language outside Compose too, for what both a page and a notification say. */
interface Words {
    fun text(text: StringResource, vararg values: Any): String

    /** In London, as the phone writes it. */
    fun clockTime(time: Instant): String

    /** In London, such as `Mon, Jan 4`. */
    fun weekdayAndDate(time: Instant): String
}

@Composable
expect fun words(): Words

/** In London. Null for today. */
fun Words.dayUnlessToday(time: Instant, now: Instant): String? = when (londonDay(time, now)) {
    LondonDay.Today -> null
    LondonDay.Tomorrow -> text(Res.string.journey_tomorrow)
    LondonDay.Another -> weekdayAndDate(time)
}

/** By the clock in London, with the day unless it is today. */
fun Words.leaveAtText(leaveAt: Instant, now: Instant): String {
    val time = clockTime(leaveAt)
    return when (val day = dayUnlessToday(leaveAt, now)) {
        null -> text(Res.string.alarm_leave_at, time)
        else -> text(Res.string.journey_leave_on_day, day, time)
    }
}
