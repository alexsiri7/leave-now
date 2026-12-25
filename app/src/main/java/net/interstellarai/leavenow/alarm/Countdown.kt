package net.interstellarai.leavenow.alarm

import android.content.res.Resources
import net.interstellarai.leavenow.R
import kotlin.time.Duration
import kotlin.time.Instant

/** What the user is told about an alarm, in the notification and in the app alike. Minutes are rounded down. */
data class Countdown(
    /** Null once it is time to leave. */
    val minutesToLeave: Long?,
    val line: String,
    /** Null when TfL does not know it. */
    val destination: String?,
    val minutesToArrival: Long,
    /** Null while the prediction is fresh. */
    val predictionAge: Duration?,
    /** Android refuses to wake the app for it. */
    val mayBeLate: Boolean,
) {
    fun title(resources: Resources): String = when (minutesToLeave) {
        null -> resources.getString(R.string.alarm_leave_now)
        0L -> resources.getString(R.string.alarm_leave_soon)
        else -> resources.getString(R.string.alarm_leave_in, minutesToLeave)
    }

    fun departure(resources: Resources): String =
        if (destination == null) line else resources.getString(R.string.alarm_departure, line, destination)

    fun arrival(resources: Resources): String =
        if (minutesToArrival < 1) {
            resources.getString(R.string.alarm_arrival_due, departure(resources))
        } else {
            resources.getString(R.string.alarm_arrival, departure(resources), minutesToArrival)
        }

    /** For where the line is shown as a badge in front. */
    fun arrivalWithoutLine(resources: Resources): String = when {
        destination == null && minutesToArrival < 1 -> resources.getString(R.string.alarm_badge_arrival_due)
        destination == null -> resources.getString(R.string.alarm_badge_arrival, minutesToArrival)
        minutesToArrival < 1 -> resources.getString(R.string.alarm_badge_arrival_due_to, destination)
        else -> resources.getString(R.string.alarm_badge_arrival_to, destination, minutesToArrival)
    }

    fun age(resources: Resources): String? = predictionAge?.let {
        if (it.inWholeMinutes < 1) {
            resources.getString(R.string.alarm_data_age_seconds, it.inWholeSeconds)
        } else {
            resources.getString(R.string.alarm_data_age_minutes, it.inWholeMinutes)
        }
    }
}

fun AlarmSession.countdown(now: Instant, mayBeLate: Boolean) = Countdown(
    minutesToLeave = if (isActive) leaveIn(now).inWholeMinutes.coerceAtLeast(0) else null,
    line = followed.departure.lines.joinToString("/"),
    destination = followed.departure.destination,
    minutesToArrival = (followed.departure.time - now).inWholeMinutes.coerceAtLeast(0),
    predictionAge = predictionAge(now).takeIf { isStale(now) },
    mayBeLate = mayBeLate,
)
