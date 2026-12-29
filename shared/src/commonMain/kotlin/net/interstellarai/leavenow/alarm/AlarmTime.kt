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
import androidx.compose.ui.text.style.TextAlign
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_at
import net.interstellarai.leavenow.ic_add
import net.interstellarai.leavenow.ic_remove
import net.interstellarai.leavenow.journey_alarm_at_leaving
import net.interstellarai.leavenow.journey_alarm_before_leaving
import net.interstellarai.leavenow.journey_less_time_to_get_out
import net.interstellarai.leavenow.journey_more_time_to_get_out
import net.interstellarai.leavenow.stops.MINUTES_TO_GET_OUT
import net.interstellarai.leavenow.tfl.londonZone
import net.interstellarai.leavenow.ui.clockTime
import net.interstellarai.leavenow.ui.written
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** When the alarm of a journey sounds, between the buttons that change how many [minutes] before leaving that is. */
@Composable
fun AlarmTime(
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
        Icon(painterResource(Res.drawable.ic_remove), stringResource(Res.string.journey_less_time_to_get_out))
    }
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(Res.string.alarm_at, clockTime(alarmAt, londonZone)),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            if (isBeforeLeaving) {
                stringResource(Res.string.journey_alarm_before_leaving, written(minutes))
            } else {
                stringResource(Res.string.journey_alarm_at_leaving)
            },
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    FilledTonalIconButton({ onChange(1) }, enabled = canAdd && minutes < MINUTES_TO_GET_OUT.last) {
        Icon(painterResource(Res.drawable.ic_add), stringResource(Res.string.journey_more_time_to_get_out))
    }
}
