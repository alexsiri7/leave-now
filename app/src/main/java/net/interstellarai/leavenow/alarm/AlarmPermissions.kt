package net.interstellarai.leavenow.alarm

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context

fun Context.missingAlarmPermissions(): Set<AlarmPermission> = buildSet {
    if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) add(AlarmPermission.Notifications)
    if (!getSystemService(AlarmManager::class.java).canScheduleExactAlarms()) add(AlarmPermission.ExactAlarms)
}
