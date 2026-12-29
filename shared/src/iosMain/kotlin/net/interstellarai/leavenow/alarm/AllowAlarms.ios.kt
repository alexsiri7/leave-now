package net.interstellarai.leavenow.alarm

import androidx.compose.runtime.Composable
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_needs_notifications
import net.interstellarai.leavenow.trip_needs_notifications
import org.jetbrains.compose.resources.StringResource

// The iPhone app cannot follow a journey yet, so it asks for neither.

actual val alarmNeedsNotifications: StringResource get() = Res.string.alarm_needs_notifications

actual val tripNeedsNotifications: StringResource get() = Res.string.trip_needs_notifications

@Composable
actual fun AllowNotifications() = Unit

@Composable
actual fun AllowExactAlarms() = Unit
