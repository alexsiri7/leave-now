package net.interstellarai.leavenow.alarm

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.stops.MINUTES_TO_GET_OUT
import kotlin.time.Instant

/** When the alarm of a journey sounds, between the buttons that change how many [minutes] before leaving that is. */
@Composable
internal fun AlarmTime(
    minutes: Int,
    alarmAt: Instant,
    /** False when it is at the time to leave, because less than [minutes] are left or they are 0. */
    isBeforeLeaving: Boolean,
    canLessen: Boolean,
    canAdd: Boolean,
    onChange: (byMinutes: Int) -> Unit,
) = Row(
    Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
) {
    FilledTonalIconButton({ onChange(-1) }, enabled = canLessen && minutes > MINUTES_TO_GET_OUT.first) {
        Icon(painterResource(R.drawable.ic_remove), stringResource(R.string.journey_less_time_to_get_out))
    }
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            LocalContext.current.alarmAt(alarmAt),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            if (isBeforeLeaving) {
                stringResource(R.string.journey_alarm_before_leaving, minutes)
            } else {
                stringResource(R.string.journey_alarm_at_leaving)
            },
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    FilledTonalIconButton({ onChange(1) }, enabled = canAdd && minutes < MINUTES_TO_GET_OUT.last) {
        Icon(painterResource(R.drawable.ic_add), stringResource(R.string.journey_more_time_to_get_out))
    }
}
