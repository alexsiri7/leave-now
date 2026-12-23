package net.interstellarai.leavenow.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.annotation.StringRes
import net.interstellarai.leavenow.R

private const val COUNTDOWN_CHANNEL = "countdown"
private const val ALARM_CHANNEL = "alarm"

private const val SOUNDING_ID = 2
private const val MISSED_ID = 3

/** None of them makes a sound of its own: that is left to [AlarmSound], so that nothing sounds twice. */
class AlarmNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannels(
            listOf(
                channel(COUNTDOWN_CHANNEL, R.string.alarm_channel_countdown, NotificationManager.IMPORTANCE_LOW),
                channel(ALARM_CHANNEL, R.string.alarm_channel_alarm, NotificationManager.IMPORTANCE_HIGH),
            ),
        )
    }

    private fun channel(id: String, @StringRes name: Int, importance: Int) =
        NotificationChannel(id, context.getString(name), importance).apply {
            setSound(null, null)
            enableVibration(false)
        }

    /** [countdown] is null until the alarm has been read. */
    fun countdown(countdown: Countdown?): Notification = ongoing(COUNTDOWN_CHANNEL, countdown)
        .setContentTitle(countdown?.title(context.resources) ?: context.getString(R.string.alarm_restoring))
        .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        .build()

    fun showCountdown(countdown: Countdown) = manager.notify(COUNTDOWN_ID, countdown(countdown))

    /** Apart from the countdown, so that it appears as something new. [countdown] is null if the alarm is unreadable. */
    fun showSounding(countdown: Countdown?) = manager.notify(
        SOUNDING_ID,
        ongoing(ALARM_CHANNEL, countdown)
            .setContentTitle(context.getString(R.string.alarm_leave_now))
            .setCategory(Notification.CATEGORY_ALARM)
            .build(),
    )

    fun hideSounding() = manager.cancel(SOUNDING_ID)

    /** [departure] is null if the alarm is unreadable. */
    fun showMissed(departure: String?) = manager.notify(
        MISSED_ID,
        builder(COUNTDOWN_CHANNEL)
            .setContentTitle(context.getString(R.string.alarm_missed))
            .setContentText(departure)
            .setAutoCancel(true)
            .build(),
    )

    private fun ongoing(channel: String, countdown: Countdown?): Notification.Builder {
        val sounding = channel == ALARM_CHANNEL || countdown != null && countdown.minutesToLeave == null
        val label = context.getString(if (sounding) R.string.alarm_stop else R.string.cancel)
        val end = PendingIntent.getForegroundService(
            context,
            0,
            AlarmService.endIntent(context),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return builder(channel)
            .setContentText(countdown?.arrival(context.resources))
            .setSubText(countdown?.let(::warnings))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, label, end).build())
    }

    /** In the one line that Android shows of these. Opening the app explains more. */
    private fun warnings(countdown: Countdown): String? = listOfNotNull(
        countdown.age(context.resources),
        if (countdown.mayBeLate) context.getString(R.string.alarm_not_allowed) else null,
    ).joinToString(" · ").ifEmpty { null }

    private fun builder(channel: String) = Notification.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_alarm)
        .setContentIntent(openApp(context))
        .setVisibility(Notification.VISIBILITY_PUBLIC)

    companion object {
        const val COUNTDOWN_ID = 1
    }
}
