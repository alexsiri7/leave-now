package net.interstellarai.leavenow.alarm

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.StringResource

/** Why an alarm needs [AlarmPermission.Notifications]. */
expect val alarmNeedsNotifications: StringResource

/** Without the permission, Android can delay the alarm, but an iPhone has none. */
expect val alarmNeedsExactAlarms: StringResource

/** As [alarmNeedsNotifications], for a trip. */
expect val tripNeedsNotifications: StringResource

/** What a trip lacks without precise location. */
expect val tripWithoutLocation: StringResource

/** The button that asks for [AlarmPermission.Notifications], or opens the phone's settings once that is refused. */
@Composable
expect fun AllowNotifications()

/** As [AllowNotifications], for [AlarmPermission.ExactAlarms]. */
@Composable
expect fun AllowExactAlarms()
