package net.interstellarai.leavenow.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import net.interstellarai.leavenow.LeaveNowApplication

/** Brings the alarm or the trip back when the alarm or a check of a followed journey is due, and when a restart or an update of the app has ended its process. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_ALARM_DUE -> AlarmService.start(context, due = true)
            // Android forgets its alarms when it restarts. A trip needs TfL, whose key is locked until the next of these.
            Intent.ACTION_LOCKED_BOOT_COMPLETED ->
                whenKnown(context) { if (it == Alarms.Kind.Journey) AlarmService.start(context) }
            ACTION_CHECK_DUE, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                whenKnown(context) { startStored(context, it) }
        }
    }

    private fun whenKnown(context: Context, use: (Alarms.Kind?) -> Unit) {
        val result = goAsync()
        withStoredKind(context, { result?.finish() }, use)
    }
}
