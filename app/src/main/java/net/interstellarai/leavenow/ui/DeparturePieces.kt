package net.interstellarai.leavenow.ui

import androidx.annotation.StringRes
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.time.Duration
import kotlin.time.Instant
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.isRetried
import net.interstellarai.leavenow.walk.wholeMinutes

@Composable
internal fun WalkLabel(seconds: Int) = Surface(
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.inverseSurface,
) {
    Row(
        Modifier.semantics(mergeDescendants = true) {}.padding(horizontal = 12.dp, vertical = 7.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_walk), stringResource(R.string.walk), Modifier.size(18.dp))
        Text(stringResource(R.string.board_minutes, wholeMinutes(seconds)), style = MaterialTheme.typography.labelLarge)
    }
}

/** How old the departures shown are, which were [loadedAt], and why they are not newer. */
@Composable
internal fun Freshness(loadedAt: Instant?, failure: TflFailure?, now: Instant, onOpenSettings: () -> Unit) {
    if (loadedAt == null && failure == null) CircularProgressIndicator()
    loadedAt?.let { Text(ageText(now - it)) }
    failure?.let { DataFailure(it, onOpenSettings) }
}

@Composable
private fun DataFailure(failure: TflFailure, onOpenSettings: () -> Unit) {
    Failure(failure)
    if (failure.isRetried) Text(stringResource(R.string.board_retrying))
    if (failure == TflFailure.InvalidKey) {
        TextButton(onOpenSettings) { Text(stringResource(R.string.settings_title)) }
    }
}

@Composable
private fun ageText(age: Duration) =
    if (age.inWholeMinutes < 1) {
        stringResource(R.string.board_updated_just_now)
    } else {
        stringResource(R.string.board_updated_minutes, age.inWholeMinutes)
    }

/** Null for a departure with an expected time. */
@get:StringRes
internal val Departure.Status.whyNoTime: Int?
    get() = when (this) {
        Departure.Status.Cancelled -> R.string.board_cancelled
        Departure.Status.NoEstimate -> R.string.board_no_estimate
        Departure.Status.Expected -> null
    }

@Composable
internal fun LeaveInButton(minutes: Long, onStartAlarm: () -> Unit) {
    val underAMinute = minutes == 0L
    val description =
        if (underAMinute) stringResource(R.string.alarm_set_leave_soon) else stringResource(R.string.alarm_set_leave_in, minutes)
    Button(
        onStartAlarm,
        Modifier.heightIn(min = 48.dp).semantics { contentDescription = description },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Icon(painterResource(R.drawable.ic_bell), contentDescription = null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            if (underAMinute) {
                stringResource(R.string.leave_in_under_a_minute_short)
            } else {
                stringResource(R.string.leave_in_short, minutes)
            },
        )
    }
}
