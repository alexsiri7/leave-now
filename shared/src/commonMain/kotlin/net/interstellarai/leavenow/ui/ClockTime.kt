package net.interstellarai.leavenow.ui

import androidx.compose.runtime.Composable
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import net.interstellarai.leavenow.tfl.toLondonTime
import kotlin.time.Instant

/** As the phone writes it, in its own time zone when [zone] is null. */
@Composable
expect fun clockTime(time: Instant, zone: TimeZone? = null): String

enum class LondonDay { Today, Tomorrow, Another }

fun londonDay(time: Instant, now: Instant): LondonDay {
    val today = now.toLondonTime().date
    return when (time.toLondonTime().date) {
        today -> LondonDay.Today
        today + DatePeriod(days = 1) -> LondonDay.Tomorrow
        else -> LondonDay.Another
    }
}
