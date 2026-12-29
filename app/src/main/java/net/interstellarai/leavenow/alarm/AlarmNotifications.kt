package net.interstellarai.leavenow.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import net.interstellarai.leavenow.R

private const val COUNTDOWN_CHANNEL = "countdown"
private const val ALARM_CHANNEL = "alarm"
private const val DROPPED_CHANNEL = "dropped"
private const val CHANGED_CHANNEL = "changed"

internal const val SOUNDING_ID = 2
private const val MISSED_ID = 3
internal const val DROPPED_ID = 4
internal const val CHANGED_ID = 5

/**
 * Only the alerts of a drop and of a change make a sound of their own, as the phone's settings allow. The alarm is left
 * to [AlarmSound], so that nothing sounds twice.
 */
class AlarmNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannels(
            listOf(
                channel(COUNTDOWN_CHANNEL, R.string.alarm_channel_countdown, NotificationManager.IMPORTANCE_LOW),
                channel(ALARM_CHANNEL, R.string.alarm_channel_alarm, NotificationManager.IMPORTANCE_HIGH),
                alerting(DROPPED_CHANNEL, R.string.alarm_channel_dropped),
                alerting(CHANGED_CHANNEL, R.string.alarm_channel_changed),
            ),
        )
    }

    private fun alerting(id: String, @StringRes name: Int) =
        NotificationChannel(id, context.getString(name), NotificationManager.IMPORTANCE_HIGH)
            .apply { enableVibration(true) }

    private fun channel(id: String, @StringRes name: Int, importance: Int) =
        NotificationChannel(id, context.getString(name), importance).apply {
            setSound(null, null)
            enableVibration(false)
        }

    /** [notice] is null until the alarm has been read. */
    fun countdown(notice: AlarmNotice?): Notification = ongoing(COUNTDOWN_CHANNEL, notice)
        .setContentTitle(notice?.title ?: context.getString(R.string.alarm_restoring))
        .addAction(endAction(if (notice?.isTimeToLeave == true) R.string.alarm_stop else R.string.cancel))
        .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        .build()

    fun showCountdown(notice: AlarmNotice) = manager.notify(COUNTDOWN_ID, countdown(notice))

    /** Apart from the countdown, so that it appears as something new. [notice] is null if the alarm is unreadable. */
    fun showSounding(notice: AlarmNotice?) = manager.notify(
        SOUNDING_ID,
        ongoing(ALARM_CHANNEL, notice)
            .setContentTitle(notice?.title ?: context.getString(R.string.alarm_leave_now))
            .addAction(
                if (notice?.soundStopsAlone == true) {
                    action(R.string.alarm_stop, AlarmService.silenceIntent(context))
                } else {
                    endAction(R.string.alarm_stop)
                },
            )
            .setCategory(Notification.CATEGORY_ALARM)
            .build(),
    )

    fun hideSounding() = manager.cancel(SOUNDING_ID)

    fun showDropped(alert: DropAlert) {
        val notification = builder(DROPPED_CHANNEL)
            .setContentTitle(alert.title(context.resources))
            .setContentText(alert.text(context.resources))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (alert.next is DropAlert.Next.Catchable) {
            notification.addAction(action(R.string.alarm_follow_next, AlarmService.followNextIntent(context)))
        }
        manager.notify(DROPPED_ID, notification.addAction(endAction(R.string.alarm_cancel)).build())
    }

    /** False once the user has dismissed it. */
    val showsDropped get() = manager.activeNotifications.any { it.id == DROPPED_ID }

    fun hideDropped() = manager.cancel(DROPPED_ID)

    /** [isNew] makes it alert, also when it takes the place of an earlier one. */
    fun showChanged(alert: ChangeAlert, isNew: Boolean) {
        if (isNew) hideChanged()
        val otherWays = PendingIntent.getActivity(context, 0, otherWaysIntent(context), PendingIntent.FLAG_IMMUTABLE)
        val notification = builder(CHANGED_CHANNEL)
            .setContentTitle(alert.title)
            .setContentText(alert.text)
            .setStyle(Notification.BigTextStyle().bigText(alert.text))
            .setOnlyAlertOnce(true)
            .addAction(button(R.string.journey_other_ways, otherWays))
            .addAction(endAction(R.string.alarm_stop_following))
            .build()
        manager.notify(CHANGED_ID, notification)
    }

    /** False once the user has dismissed it. */
    val showsChanged get() = manager.activeNotifications.any { it.id == CHANGED_ID }

    fun hideChanged() = manager.cancel(CHANGED_ID)

    /** [forWhat] is null if the alarm is unreadable. */
    fun showMissed(forWhat: String?) = manager.notify(
        MISSED_ID,
        builder(COUNTDOWN_CHANNEL)
            .setContentTitle(context.getString(R.string.alarm_missed))
            .setContentText(forWhat)
            .setAutoCancel(true)
            .build(),
    )

    private fun ongoing(channel: String, notice: AlarmNotice?): Notification.Builder = builder(channel)
        .setContentText(notice?.text)
        // A journey's can take more than one line.
        .setStyle(Notification.BigTextStyle().bigText(notice?.text))
        .setSubText(notice?.warnings)
        .setOngoing(true)
        .setOnlyAlertOnce(true)

    private fun endAction(@StringRes label: Int) = action(label, AlarmService.endIntent(context))

    private fun action(@StringRes label: Int, intent: Intent) =
        button(label, PendingIntent.getForegroundService(context, 0, intent, PendingIntent.FLAG_IMMUTABLE))

    private fun button(@StringRes label: Int, onTap: PendingIntent) =
        Notification.Action.Builder(null, context.getString(label), onTap).build()

    private fun builder(channel: String) = Notification.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_alarm)
        .setContentIntent(openApp(context))
        .setVisibility(Notification.VISIBILITY_PUBLIC)

    companion object {
        const val COUNTDOWN_ID = 1
    }
}
