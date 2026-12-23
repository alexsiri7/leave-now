package net.interstellarai.leavenow.alarm

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context

/** What the user must allow before an alarm can be relied on. */
enum class AlarmPermission { Notifications, ExactAlarms }

fun Context.missingAlarmPermissions(): Set<AlarmPermission> = buildSet {
    if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) add(AlarmPermission.Notifications)
    if (!getSystemService(AlarmManager::class.java).canScheduleExactAlarms()) add(AlarmPermission.ExactAlarms)
}
