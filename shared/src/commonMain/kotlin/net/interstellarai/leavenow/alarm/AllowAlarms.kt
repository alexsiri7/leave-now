package net.interstellarai.leavenow.alarm

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.StringResource

/** Why an alarm needs [AlarmPermission.Notifications]. */
expect val alarmNeedsNotifications: StringResource

/** As [alarmNeedsNotifications], for a trip. */
expect val tripNeedsNotifications: StringResource

/** The button that asks for [AlarmPermission.Notifications], or opens the phone's settings once that is refused. */
@Composable
expect fun AllowNotifications()

/** As [AllowNotifications], for [AlarmPermission.ExactAlarms]. */
@Composable
expect fun AllowExactAlarms()
