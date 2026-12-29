package net.interstellarai.leavenow.ui

import androidx.compose.runtime.Composable
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toNSDate
import kotlinx.datetime.toNSTimeZone
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import kotlin.time.Instant

@Composable
actual fun clockTime(time: Instant, zone: TimeZone?): String = writtenTime(time, zone)

internal fun writtenTime(time: Instant, zone: TimeZone?): String = NSDateFormatter().run {
    dateStyle = NSDateFormatterNoStyle
    timeStyle = NSDateFormatterShortStyle
    zone?.let { timeZone = it.toNSTimeZone() }
    stringFromDate(time.toNSDate())
}
