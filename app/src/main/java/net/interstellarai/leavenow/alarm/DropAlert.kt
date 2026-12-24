package net.interstellarai.leavenow.alarm

import android.content.res.Resources
import net.interstellarai.leavenow.R
import kotlin.time.Instant

/** What the user is told when the followed departure has dropped. */
data class DropAlert(val dropped: Countdown, val next: Next) {
    sealed interface Next {
        data class Catchable(val countdown: Countdown) : Next

        /** It was offered, but it is too late to leave for it. There may be later ones that are not known yet. */
        data object TooLate : Next

        /** TfL predicted none that the user could catch. */
        data object None : Next
    }

    fun title(resources: Resources): String =
        resources.getString(R.string.alarm_dropped, dropped.departure(resources))

    fun text(resources: Resources): String = when (next) {
        is Next.Catchable -> resources.getString(R.string.alarm_dropped_next, next.countdown.arrival(resources))
        Next.TooLate -> resources.getString(R.string.alarm_dropped_next_too_late, dropped.line)
        Next.None -> resources.getString(R.string.alarm_dropped_no_next, dropped.line)
    }
}

/** Null unless the followed departure has dropped. */
fun AlarmSession.dropAlert(now: Instant): DropAlert? = drop?.let { drop ->
    val moved = followNext(now)
    val next = when {
        moved != null -> DropAlert.Next.Catchable(moved.undated(now))
        drop.next != null -> DropAlert.Next.TooLate
        else -> DropAlert.Next.None
    }
    DropAlert(dropped = undated(now), next)
}

/** The countdown itself shows how old the data is. */
private fun AlarmSession.undated(now: Instant) = countdown(now, mayBeLate = false).copy(predictionAge = null)
