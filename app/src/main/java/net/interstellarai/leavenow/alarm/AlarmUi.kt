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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.AlarmViewModel.Problem
import net.interstellarai.leavenow.ui.LineBadges
import net.interstellarai.leavenow.ui.SideBySide
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** The alarm that is set, if any, and why one that was asked for is not. */
@Composable
fun AlarmStatus(viewModel: AlarmViewModel) {
    val session by viewModel.session.collectAsState()
    val mayBeLate by viewModel.mayBeLate.collectAsState()
    val problem by viewModel.problem.collectAsState()
    LifecycleResumeEffect(Unit) {
        viewModel.checkPermissions()
        onPauseOrDispose {}
    }
    session?.let { AlarmCard(it, mayBeLate, viewModel::end) }
    when (val shown = problem) {
        is Problem.NotAllowed -> NotAllowed(shown.missing, viewModel::dismissProblem)
        Problem.NotStored -> NotSet(R.string.alarm_not_stored, viewModel::dismissProblem)
        Problem.DepartureGone -> NotSet(R.string.alarm_departure_gone, viewModel::dismissProblem)
        null -> Unit
    }
}

@Composable
private fun NotSet(@StringRes reason: Int, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.alarm_not_set)) },
        text = { Text(stringResource(reason)) },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
internal fun AlarmCard(session: AlarmSession, mayBeLate: Boolean, onEnd: () -> Unit) {
    var now by remember { mutableStateOf(Clock.System.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Clock.System.now()
            delay(1.seconds)
        }
    }
    val resources = LocalResources.current
    val countdown = session.countdown(now, mayBeLate)
    Card(Modifier.fillMaxWidth().padding(16.dp)) {
        SideBySide(
            Modifier.padding(16.dp),
            start = {
                Text(countdown.title(resources), style = MaterialTheme.typography.titleLarge)
                LineBadges(session.followed.departure.lines, session.mode) {
                    Text(countdown.arrivalWithoutLine(resources))
                }
                countdown.age(resources)?.let { Text(it) }
                if (countdown.mayBeLate) {
                    Text(stringResource(R.string.alarm_needs_exact_alarms))
                    AllowExactAlarms()
                }
            },
            end = {
                Button(onEnd) {
                    Text(stringResource(if (session.isActive) R.string.alarm_cancel else R.string.alarm_stop))
                }
            },
        )
    }
}

@Composable
private fun NotAllowed(missing: Set<AlarmPermission>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.alarm_not_set)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (AlarmPermission.Notifications in missing) Text(stringResource(R.string.alarm_needs_notifications))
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
private fun AllowExactAlarms() {
    val context = LocalContext.current
    TextButton(context::openExactAlarmSettings) { Text(stringResource(R.string.alarm_open_exact_alarm_settings)) }
}

private fun Context.openNotificationSettings() = startActivity(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
)

private fun Context.openExactAlarmSettings() = startActivity(
    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", packageName, null)),
)
