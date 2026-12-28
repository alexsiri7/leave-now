package net.interstellarai.leavenow.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import net.interstellarai.leavenow.MainActivity
import kotlin.time.Instant

/** What Android itself keeps for the app, and goes off even if the app is not running. */
class SystemAlarm(private val context: Context) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    /** For the alarm that sounds. Replaces the time, or removes the alarm when [at] is null. Returns false if Android does not allow one. */
    fun set(at: Instant?): Boolean {
        val due = broadcast(ACTION_ALARM_DUE)
        if (at == null) {
            alarmManager.cancel(due)
        } else {
            if (!alarmManager.canScheduleExactAlarms()) return false
            alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(at.toEpochMilliseconds(), openApp(context)), due)
        }
        return true
    }

    /**
     * For checking a followed journey while the phone is idle. As [set], but Android does not show the time to the
     * user. Does nothing without permission, when the app keeps the phone awake instead.
     */
    fun setCheck(at: Instant?) {
        val due = broadcast(ACTION_CHECK_DUE)
        if (at == null) {
            alarmManager.cancel(due)
        } else if (alarmManager.canScheduleExactAlarms()) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilliseconds(), due)
        }
    }

    private fun broadcast(action: String) = PendingIntent.getBroadcast(
        context,
        0,
        // Without the flag, Android can hold the broadcast back behind those of other apps.
        Intent(context, AlarmReceiver::class.java).setAction(action).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
        PendingIntent.FLAG_IMMUTABLE,
    )
}

internal const val ACTION_ALARM_DUE = "net.interstellarai.leavenow.ALARM_DUE"
internal const val ACTION_CHECK_DUE = "net.interstellarai.leavenow.CHECK_DUE"

/** From an alert that a followed journey has changed. Without its places, which the app has stored. */
internal const val ACTION_OTHER_WAYS = "net.interstellarai.leavenow.OTHER_WAYS"

internal fun otherWaysIntent(context: Context): Intent =
    Intent(context, MainActivity::class.java).setAction(ACTION_OTHER_WAYS)

internal fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
    context,
    0,
    Intent(context, MainActivity::class.java),
    PendingIntent.FLAG_IMMUTABLE,
)
