package net.interstellarai.leavenow.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import net.interstellarai.leavenow.LeaveNowApplication

/** Brings the alarm back when it or a check of a followed journey is due, and when a restart or an update of the app has ended its process. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_ALARM_DUE -> AlarmService.start(context, due = true)
            ACTION_CHECK_DUE,
            // Android forgets its alarms when it restarts.
            Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                if ((context.applicationContext as LeaveNowApplication).alarms.isStored) AlarmService.start(context)
        }
    }
}
