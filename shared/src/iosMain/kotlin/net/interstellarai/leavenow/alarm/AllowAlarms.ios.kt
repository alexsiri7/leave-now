package net.interstellarai.leavenow.alarm

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_allow_alarms
import net.interstellarai.leavenow.alarm_allow_notifications
import net.interstellarai.leavenow.alarm_needs_alarms_iphone
import net.interstellarai.leavenow.alarm_needs_notifications_iphone
import net.interstellarai.leavenow.location_open_iphone_settings
import net.interstellarai.leavenow.openIphoneSettings
import net.interstellarai.leavenow.trip_needs_notifications_iphone
import net.interstellarai.leavenow.trip_without_location_iphone
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

val LocalPermissions = staticCompositionLocalOf<IphonePermissions> { error("No permissions") }

actual val alarmNeedsNotifications: StringResource get() = Res.string.alarm_needs_notifications_iphone

actual val alarmNeedsExactAlarms: StringResource get() = Res.string.alarm_needs_alarms_iphone

actual val tripNeedsNotifications: StringResource get() = Res.string.trip_needs_notifications_iphone

actual val tripWithoutLocation: StringResource get() = Res.string.trip_without_location_iphone

@Composable
actual fun AllowNotifications() = Allow(AlarmPermission.Notifications, Res.string.alarm_allow_notifications)

@Composable
actual fun AllowExactAlarms() = Allow(AlarmPermission.ExactAlarms, Res.string.alarm_allow_alarms)

@Composable
private fun Allow(permission: AlarmPermission, label: StringResource) {
    val permissions = LocalPermissions.current
    val answers by permissions.answers.collectAsState()
    if (permission in answers.canAsk) {
        TextButton({ permissions.ask(permission) }) { Text(stringResource(label)) }
    } else {
        TextButton(::openIphoneSettings) { Text(stringResource(Res.string.location_open_iphone_settings)) }
    }
}
