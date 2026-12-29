package net.interstellarai.leavenow.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_set_leave_in
import net.interstellarai.leavenow.alarm_set_leave_soon
import net.interstellarai.leavenow.board_cancelled
import net.interstellarai.leavenow.board_minutes
import net.interstellarai.leavenow.board_no_estimate
import net.interstellarai.leavenow.board_retrying
import net.interstellarai.leavenow.board_updated_just_now
import net.interstellarai.leavenow.board_updated_minutes
import net.interstellarai.leavenow.ic_bell
import net.interstellarai.leavenow.ic_walk
import net.interstellarai.leavenow.leave_in_short
import net.interstellarai.leavenow.leave_in_under_a_minute_short
import net.interstellarai.leavenow.settings_title
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.isRetried
import net.interstellarai.leavenow.walk
import net.interstellarai.leavenow.walk.wholeMinutes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Instant

@Composable
fun WalkLabel(seconds: Int) = Surface(
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.inverseSurface,
) {
    Row(
        Modifier.semantics(mergeDescendants = true) {}.padding(horizontal = 12.dp, vertical = 7.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
        Icon(painterResource(Res.drawable.ic_walk), stringResource(Res.string.walk), Modifier.size(18.dp))
        Text(stringResource(Res.string.board_minutes, written(wholeMinutes(seconds))), style = MaterialTheme.typography.labelLarge)
    }
}

/** How old the departures shown are, which were [loadedAt], and why they are not newer. */
@Composable
fun Freshness(loadedAt: Instant?, failure: TflFailure?, now: Instant, onOpenSettings: () -> Unit) {
    if (loadedAt == null && failure == null) CircularProgressIndicator()
    loadedAt?.let { Text(ageText(now - it)) }
    failure?.let { DataFailure(it, onOpenSettings) }
}

@Composable
private fun DataFailure(failure: TflFailure, onOpenSettings: () -> Unit) {
    Failure(failure)
    if (failure.isRetried) Text(stringResource(Res.string.board_retrying))
    if (failure == TflFailure.InvalidKey) {
        TextButton(onOpenSettings) { Text(stringResource(Res.string.settings_title)) }
    }
}

@Composable
private fun ageText(age: Duration) =
    if (age.inWholeMinutes < 1) {
        stringResource(Res.string.board_updated_just_now)
    } else {
        stringResource(Res.string.board_updated_minutes, written(age.inWholeMinutes))
    }

/** Null for a departure with an expected time. */
val Departure.Status.whyNoTime: StringResource?
    get() = when (this) {
        Departure.Status.Cancelled -> Res.string.board_cancelled
        Departure.Status.NoEstimate -> Res.string.board_no_estimate
        Departure.Status.Expected -> null
    }

@Composable
fun LeaveInButton(minutes: Long, onStartAlarm: () -> Unit) {
    val underAMinute = minutes == 0L
    val description =
        if (underAMinute) stringResource(Res.string.alarm_set_leave_soon) else stringResource(Res.string.alarm_set_leave_in, written(minutes))
    Button(
        onStartAlarm,
        Modifier.heightIn(min = 48.dp).semantics { contentDescription = description },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Icon(painterResource(Res.drawable.ic_bell), contentDescription = null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            if (underAMinute) {
                stringResource(Res.string.leave_in_under_a_minute_short)
            } else {
                stringResource(Res.string.leave_in_short, written(minutes))
            },
        )
    }
}
