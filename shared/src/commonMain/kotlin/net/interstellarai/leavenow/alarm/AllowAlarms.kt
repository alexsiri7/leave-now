package net.interstellarai.leavenow.alarm

import androidx.compose.runtime.Composable

/** The button that asks for [AlarmPermission.Notifications], or opens the phone's settings once that is refused. */
@Composable
expect fun AllowNotifications()

/** As [AllowNotifications], for [AlarmPermission.ExactAlarms]. */
@Composable
expect fun AllowExactAlarms()
