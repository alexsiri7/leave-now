package net.interstellarai.leavenow.alarm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm.AlarmViewModel.Active
import net.interstellarai.leavenow.alarm.AlarmViewModel.Problem
import net.interstellarai.leavenow.alarm_needs_exact_alarms
import net.interstellarai.leavenow.alarm_needs_notifications
import net.interstellarai.leavenow.alarm_not_set
import net.interstellarai.leavenow.alarm_not_stored
import net.interstellarai.leavenow.alarm_replace
import net.interstellarai.leavenow.alarm_replace_title
import net.interstellarai.leavenow.alarm_replaces_journey
import net.interstellarai.leavenow.alarm_replaces_trip
import net.interstellarai.leavenow.alarm_time_to_leave_passed
import net.interstellarai.leavenow.cancel
import net.interstellarai.leavenow.close
import net.interstellarai.leavenow.trip_needs_notifications
import net.interstellarai.leavenow.trip_not_started
import net.interstellarai.leavenow.trip_not_stored
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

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
            NotSet(Res.string.trip_not_stored, viewModel::dismissProblem, title = Res.string.trip_not_started)
        } else {
            NotSet(Res.string.alarm_not_stored, viewModel::dismissProblem)
        }
        Problem.TimeToLeavePassed -> NotSet(Res.string.alarm_time_to_leave_passed, viewModel::dismissProblem)
        null -> Unit
    }
}

@Composable
private fun NotSet(reason: StringResource, onDismiss: () -> Unit, title: StringResource = Res.string.alarm_not_set) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(reason)) },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(Res.string.close)) } },
    )
}

@Composable
private fun WouldReplace(active: Active, onReplace: () -> Unit, onDismiss: () -> Unit) {
    val isActive = when (active) {
        Active.Journey -> Res.string.alarm_replaces_journey
        Active.Trip -> Res.string.alarm_replaces_trip
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.alarm_replace_title)) },
        text = { Text(stringResource(isActive)) },
        confirmButton = { TextButton(onReplace) { Text(stringResource(Res.string.alarm_replace)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}

@Composable
private fun NotAllowed(isTrip: Boolean, missing: Set<AlarmPermission>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isTrip) Res.string.trip_not_started else Res.string.alarm_not_set)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (AlarmPermission.Notifications in missing) {
                    Text(stringResource(if (isTrip) Res.string.trip_needs_notifications else Res.string.alarm_needs_notifications))
                }
                if (AlarmPermission.ExactAlarms in missing) Text(stringResource(Res.string.alarm_needs_exact_alarms))
            }
        },
        confirmButton = {
            if (AlarmPermission.Notifications in missing) AllowNotifications() else AllowExactAlarms()
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}
