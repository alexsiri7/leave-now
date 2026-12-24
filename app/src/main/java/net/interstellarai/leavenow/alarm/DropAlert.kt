package net.interstellarai.leavenow.alarm

import android.content.res.Resources
import net.interstellarai.leavenow.R
import kotlin.time.Instant

/** What the user is told when the followed departure has dropped. */
data class DropAlert(
    /** Of the alarm that it is about. */
    val startedAt: Instant,
    val dropped: Countdown,
    /** Null when there is none that the user can still catch. */
    val next: Countdown?,
) {
    fun title(resources: Resources): String =
        resources.getString(R.string.alarm_dropped, dropped.departure(resources))

    fun text(resources: Resources): String =
        if (next == null) {
            resources.getString(R.string.alarm_dropped_no_next, dropped.line)
        } else {
            resources.getString(R.string.alarm_dropped_next, next.arrival(resources))
        }
}

/** Null unless the followed departure has dropped. */
fun AlarmSession.dropAlert(now: Instant): DropAlert? = drop?.let {
    DropAlert(startedAt, dropped = undated(now), next = followNext(now)?.undated(now))
}

/** The countdown itself shows how old the data is. */
private fun AlarmSession.undated(now: Instant) = countdown(now, mayBeLate = false).copy(predictionAge = null)
