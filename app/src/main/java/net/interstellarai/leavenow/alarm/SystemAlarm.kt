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

    /** Replaces the time, or removes the alarm when [at] is null. Returns false if Android does not allow one. */
    fun set(at: Instant?): Boolean {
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
        } else {
            if (!alarmManager.canScheduleExactAlarms()) return false
            alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(at.toEpochMilliseconds(), openApp(context)), due)
        }
        return true
    }
}

internal const val ACTION_ALARM_DUE = "net.interstellarai.leavenow.ALARM_DUE"

internal fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
    context,
    0,
    Intent(context, MainActivity::class.java),
    PendingIntent.FLAG_IMMUTABLE,
)
