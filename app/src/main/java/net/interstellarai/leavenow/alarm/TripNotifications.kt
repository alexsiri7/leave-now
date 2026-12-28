package net.interstellarai.leavenow.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import net.interstellarai.leavenow.R

private const val TRIP_CHANNEL = "trip"

/** Without a sound or a vibration. */
class TripNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannel(
            NotificationChannel(TRIP_CHANNEL, context.getString(R.string.trip_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }

    /** [notice] is null until the trip has been read. */
    fun step(notice: AlarmNotice?): Notification = builder()
        .setContentTitle(notice?.title ?: context.getString(R.string.trip_restoring))
        .setContentText(notice?.text)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .addAction(action(R.string.trip_next_step, TripService.nextIntent(context)))
        .addAction(action(R.string.trip_end, TripService.endIntent(context)))
        .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        .build()

    fun showStep(notice: AlarmNotice) = manager.notify(TRIP_ID, step(notice))

    /** In place of the step, which nothing keeps up to date until the user opens the app. */
    fun showPaused() = manager.notify(
        TRIP_ID,
        builder().setContentTitle(context.getString(R.string.trip_paused)).setAutoCancel(true).build(),
    )

    private fun action(@StringRes label: Int, intent: Intent): Notification.Action {
        val onTap = PendingIntent.getForegroundService(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(null, context.getString(label), onTap).build()
    }

    private fun builder() = Notification.Builder(context, TRIP_CHANNEL)
        .setSmallIcon(R.drawable.ic_alarm)
        .setContentIntent(openApp(context))
        .setVisibility(Notification.VISIBILITY_PUBLIC)

    companion object {
        const val TRIP_ID = 6
    }
}
