package net.interstellarai.leavenow.alarm

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_allow_notifications
import net.interstellarai.leavenow.alarm_open_exact_alarm_settings
import net.interstellarai.leavenow.alarm_open_notification_settings
import net.interstellarai.leavenow.alarm_needs_exact_alarms
import net.interstellarai.leavenow.alarm_needs_notifications
import net.interstellarai.leavenow.trip_needs_notifications
import net.interstellarai.leavenow.trip_without_location
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

actual val alarmNeedsNotifications: StringResource get() = Res.string.alarm_needs_notifications

actual val alarmNeedsExactAlarms: StringResource get() = Res.string.alarm_needs_exact_alarms

actual val tripNeedsNotifications: StringResource get() = Res.string.trip_needs_notifications

actual val tripWithoutLocation: StringResource get() = Res.string.trip_without_location

@Composable
actual fun AllowNotifications() {
    val context = LocalContext.current
    // Android stops showing the prompt after repeated refusals, leaving its settings as the only way.
    var refused by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(RequestPermission()) { granted -> refused = !granted }
    if (refused || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        TextButton(context::openNotificationSettings) {
            Text(stringResource(Res.string.alarm_open_notification_settings))
        }
    } else {
        TextButton({ request.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
            Text(stringResource(Res.string.alarm_allow_notifications))
        }
    }
}

@Composable
actual fun AllowExactAlarms() {
    val context = LocalContext.current
    TextButton(context::openExactAlarmSettings) { Text(stringResource(Res.string.alarm_open_exact_alarm_settings)) }
}

private fun Context.openNotificationSettings() = startActivity(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
)

private fun Context.openExactAlarmSettings() = startActivity(
    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", packageName, null)),
)
