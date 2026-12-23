package net.interstellarai.leavenow.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import net.interstellarai.leavenow.MainActivity
import kotlin.time.Instant

/** The one alarm that Android itself keeps for the app, which goes off even if the app is not running. */
class SystemAlarm(private val context: Context) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    /** Replaces the time, or removes the alarm when [at] is null. Does nothing while Android does not allow it. */
    fun set(at: Instant?) {
        val due = PendingIntent.getBroadcast(
            context,
            0,
            // Without the flag, Android can hold the broadcast back behind those of other apps.
            Intent(context, AlarmReceiver::class.java).setAction(ACTION_ALARM_DUE)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            PendingIntent.FLAG_IMMUTABLE,
        )
        if (at == null) {
            alarmManager.cancel(due)
        } else if (alarmManager.canScheduleExactAlarms()) {
            alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(at.toEpochMilliseconds(), openApp(context)), due)
        }
    }
}

internal const val ACTION_ALARM_DUE = "net.interstellarai.leavenow.ALARM_DUE"

internal fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
    context,
    0,
    Intent(context, MainActivity::class.java),
    PendingIntent.FLAG_IMMUTABLE,
)
