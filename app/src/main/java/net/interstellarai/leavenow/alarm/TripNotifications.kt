package net.interstellarai.leavenow.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.ui.clockTime
import kotlin.time.Instant

private const val TRIP_CHANNEL = "trip"
internal const val GET_OFF_CHANNEL = "trip_get_off"
internal const val NEXT_RIDE_CHANNEL = "trip_next_ride"

private val GET_OFF_PATTERN = longArrayOf(0, 800)
private val NEXT_RIDE_PATTERN = longArrayOf(0, 200, 200, 200)

/** The step notification is silent and without vibration; each trip alert has its own vibrating channel. */
class TripNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(TRIP_CHANNEL, context.getString(R.string.trip_channel), NotificationManager.IMPORTANCE_LOW),
                alertChannel(GET_OFF_CHANNEL, R.string.trip_channel_get_off, GET_OFF_PATTERN),
                alertChannel(NEXT_RIDE_CHANNEL, R.string.trip_channel_next_ride, NEXT_RIDE_PATTERN),
            ),
        )
    }

    private fun alertChannel(id: String, @StringRes name: Int, pattern: LongArray) =
        NotificationChannel(id, context.getString(name), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)
            vibrationPattern = pattern
        }

    /** [notice] is null until the trip has been read. */
    fun step(notice: AlarmNotice?): Notification = builder(TRIP_CHANNEL)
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
        builder(TRIP_CHANNEL).setContentTitle(context.getString(R.string.trip_paused)).setAutoCancel(true).build(),
    )

    fun showAlert(trip: ActiveTrip, alert: ActiveTrip.Alert) {
        val step = trip.stepsNow()[alert.step]
        val notification = when (alert.moment) {
            ActiveTrip.Alert.Moment.GetOff -> builder(GET_OFF_CHANNEL)
                .setContentTitle(context.getString(R.string.trip_get_off, step.to ?: trip.destination))
            ActiveTrip.Alert.Moment.NextRide -> builder(NEXT_RIDE_CHANNEL)
                .setContentTitle(context.getString(R.string.trip_next_ride, step.ride?.name ?: return))
                .apply {
                    step.from?.let {
                        setContentText(context.getString(R.string.trip_leaves_from, it, context.clockTime(step.startsAt, london)))
                    }
                }
        }
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        manager.notify(alertTag(trip.startedAt, alert.step), alertId(alert.moment), notification)
    }

    fun shownAlerts(trip: ActiveTrip): Set<ActiveTrip.Alert> {
        val active = manager.activeNotifications.map { it.id to it.tag }.toSet()
        return trip.steps.indices.flatMap { step ->
            if (trip.steps[step].ride == null) {
                emptyList()
            } else {
                ActiveTrip.Alert.Moment.entries.mapNotNull { moment ->
                    ActiveTrip.Alert(moment, step).takeIf { (alertId(moment) to alertTag(trip.startedAt, step)) in active }
                }
            }
        }.toSet()
    }

    fun hideAlertsExcept(trip: ActiveTrip?) {
        for (shown in manager.activeNotifications) {
            val moment = when (shown.id) {
                GET_OFF_ID -> ActiveTrip.Alert.Moment.GetOff
                NEXT_RIDE_ID -> ActiveTrip.Alert.Moment.NextRide
                else -> continue
            }
            val keep = trip != null && trip.steps.indices.any { step ->
                trip.isCurrent(ActiveTrip.Alert(moment, step)) && shown.tag == alertTag(trip.startedAt, step)
            }
            if (!keep) manager.cancel(shown.tag, shown.id)
        }
    }

    private fun alertId(moment: ActiveTrip.Alert.Moment) = when (moment) {
        ActiveTrip.Alert.Moment.GetOff -> GET_OFF_ID
        ActiveTrip.Alert.Moment.NextRide -> NEXT_RIDE_ID
    }

    private fun alertTag(startedAt: Instant, step: Int) = "${startedAt.toEpochMilliseconds()}:$step"

    private fun action(@StringRes label: Int, intent: Intent): Notification.Action {
        val onTap = PendingIntent.getForegroundService(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(null, context.getString(label), onTap).build()
    }

    private fun builder(channel: String) = Notification.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_alarm)
        .setContentIntent(openApp(context))
        .setVisibility(Notification.VISIBILITY_PUBLIC)

    companion object {
        const val TRIP_ID = 6
        const val GET_OFF_ID = 7
        const val NEXT_RIDE_ID = 8
    }
}
