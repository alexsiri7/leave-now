package net.interstellarai.leavenow.ui

import androidx.compose.runtime.Composable
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toNSDate
import kotlinx.datetime.toNSTimeZone
import net.interstellarai.leavenow.tfl.londonZone
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import kotlin.time.Instant

@Composable
actual fun clockTime(time: Instant, zone: TimeZone?): String = NSDateFormatter().run {
    dateStyle = NSDateFormatterNoStyle
    timeStyle = NSDateFormatterShortStyle
    zone?.let { timeZone = it.toNSTimeZone() }
    stringFromDate(time.toNSDate())
}

@Composable
actual fun weekdayAndDate(time: Instant): String = NSDateFormatter().run {
    timeZone = londonZone.toNSTimeZone()
    setLocalizedDateFormatFromTemplate("EEEMMMd")
    stringFromDate(time.toNSDate())
}
