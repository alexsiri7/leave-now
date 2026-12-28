package net.interstellarai.leavenow.alarm

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.AlarmViewModel.Active
import net.interstellarai.leavenow.alarm.AlarmViewModel.Problem

/** Why the alarm or trip that was asked for is not started, if it is not. */
@Composable
fun AlarmProblem(viewModel: AlarmViewModel) {
    val problem by viewModel.problem.collectAsState()
    LifecycleResumeEffect(Unit) {
        viewModel.checkPermissions()
        onPauseOrDispose {}
    }
    when (val shown = problem) {
        is Problem.NotAllowed -> NotAllowed(shown.requested is ActiveTrip, shown.missing, viewModel::dismissProblem)
        is Problem.WouldReplace -> WouldReplace(shown.active, viewModel::replace, viewModel::dismissProblem)
        is Problem.NotStored -> if (shown.requested is ActiveTrip) {
            NotSet(R.string.trip_not_stored, viewModel::dismissProblem, title = R.string.trip_not_started)
        } else {
            NotSet(R.string.alarm_not_stored, viewModel::dismissProblem)
        }
        Problem.DepartureGone -> NotSet(R.string.alarm_departure_gone, viewModel::dismissProblem)
        Problem.TimeToLeavePassed -> NotSet(R.string.alarm_time_to_leave_passed, viewModel::dismissProblem)
        null -> Unit
    }
}

@Composable
private fun NotSet(@StringRes reason: Int, onDismiss: () -> Unit, @StringRes title: Int = R.string.alarm_not_set) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(reason)) },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun WouldReplace(active: Active, onReplace: () -> Unit, onDismiss: () -> Unit) {
    val isActive = when (active) {
        Active.Departure -> R.string.alarm_replaces_alarm
        Active.Journey -> R.string.alarm_replaces_journey
        Active.Trip -> R.string.alarm_replaces_trip
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.alarm_replace_title)) },
        text = { Text(stringResource(isActive)) },
        confirmButton = { TextButton(onReplace) { Text(stringResource(R.string.alarm_replace)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun NotAllowed(isTrip: Boolean, missing: Set<AlarmPermission>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isTrip) R.string.trip_not_started else R.string.alarm_not_set)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (AlarmPermission.Notifications in missing) {
                    Text(stringResource(if (isTrip) R.string.trip_needs_notifications else R.string.alarm_needs_notifications))
                }
                if (AlarmPermission.ExactAlarms in missing) Text(stringResource(R.string.alarm_needs_exact_alarms))
            }
        },
        confirmButton = {
            if (AlarmPermission.Notifications in missing) AllowNotifications() else AllowExactAlarms()
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun AllowNotifications() {
    val context = LocalContext.current
    // Android stops showing the prompt after repeated refusals, leaving its settings as the only way.
    var refused by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(RequestPermission()) { granted -> refused = !granted }
    if (refused || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        TextButton(context::openNotificationSettings) {
            Text(stringResource(R.string.alarm_open_notification_settings))
        }
    } else {
        TextButton({ request.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
            Text(stringResource(R.string.alarm_allow_notifications))
        }
    }
}

@Composable
internal fun AllowExactAlarms() {
    val context = LocalContext.current
    TextButton(context::openExactAlarmSettings) { Text(stringResource(R.string.alarm_open_exact_alarm_settings)) }
}

private fun Context.openNotificationSettings() = startActivity(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
)

private fun Context.openExactAlarmSettings() = startActivity(
    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", packageName, null)),
)
