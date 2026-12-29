package net.interstellarai.leavenow.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toJavaZoneId
import net.interstellarai.leavenow.tfl.londonZone
import java.time.ZoneId
import java.util.Formatter
import kotlin.time.Instant

@Composable
actual fun clockTime(time: Instant, zone: TimeZone?): String =
    LocalContext.current.clockTime(time, zone?.toJavaZoneId())

@Composable
actual fun weekdayAndDate(time: Instant): String =
    LocalContext.current.weekdayAndDate(time, londonZone.toJavaZoneId())

/** As the composable one. */
fun Context.clockTime(time: Instant, zone: ZoneId?): String = formatted(time, zone, DateUtils.FORMAT_SHOW_TIME)

/** As the composable one. */
fun Context.weekdayAndDate(time: Instant, zone: ZoneId): String = formatted(
    time,
    zone,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL,
)

private fun Context.formatted(time: Instant, zone: ZoneId?, flags: Int): String {
    val millis = time.toEpochMilliseconds()
    return DateUtils.formatDateRange(this, Formatter(), millis, millis, flags, zone?.id).toString()
}
