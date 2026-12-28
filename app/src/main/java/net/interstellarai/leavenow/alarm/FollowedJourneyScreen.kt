package net.interstellarai.leavenow.alarm

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.stops.WalkLabel
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.ui.LineBadge
import net.interstellarai.leavenow.ui.RoundMapButton
import net.interstellarai.leavenow.ui.clockTime
import net.interstellarai.leavenow.ui.dayUnlessToday
import kotlin.time.Instant

/** Fills the window with the followed journey until the user goes back to the rest of the app. */
@Composable
fun FollowedJourneyScreen(journey: FollowedJourney, alarm: AlarmViewModel) {
    val mayBeLate by alarm.mayBeLate.collectAsState()
    BackHandler(onBack = alarm::leaveScreen)
    FollowedJourneyScreen(journey, mayBeLate, alarm::leaveScreen, alarm::silence, alarm::end, alarm::changeTimeToGetOut)
}

@Composable
internal fun FollowedJourneyScreen(
    journey: FollowedJourney,
    mayBeLate: Boolean,
    onBack: () -> Unit,
    onSilence: () -> Unit,
    onEnd: () -> Unit,
    onChangeTimeToGetOut: (byMinutes: Int) -> Unit = {},
) {
    val now by currentTime()
    val isTimeToLeave = journey.isTimeToLeave(now)
    val colors = MaterialTheme.colorScheme
    val back = @Composable {
        RoundMapButton(
            painterResource(R.drawable.ic_back),
            stringResource(R.string.back),
            onBack,
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
    val details = @Composable { modifier: Modifier -> Details(journey, mayBeLate, now, onChangeTimeToGetOut, modifier) }
    Surface(Modifier.fillMaxSize(), color = if (isTimeToLeave) colors.primary else colors.surface) {
        BoxWithConstraints(Modifier.safeDrawingPadding()) {
            // A small window, as on a split screen, has no height to spare for the button.
            val isLow = maxHeight < 360.dp
            Column {
                if (isLow) {
                    Row(Modifier.weight(1f)) {
                        back()
                        details(Modifier.weight(1f))
                    }
                } else {
                    back()
                    details(Modifier.weight(1f))
                }
                End(journey, isTimeToLeave, onSilence, onEnd)
            }
        }
    }
}

/** What there is to know, the most important first. Scrolls when it is too tall. */
@Composable
private fun Details(
    journey: FollowedJourney,
    mayBeLate: Boolean,
    now: Instant,
    onChangeTimeToGetOut: (byMinutes: Int) -> Unit,
    modifier: Modifier,
) =
    BoxWithConstraints(modifier) {
        val room = maxHeight
        val width = maxWidth - 40.dp
        Column(
            Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().heightIn(min = room).padding(horizontal = 20.dp),
            Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            Alignment.CenterHorizontally,
        ) {
            TimeToLeave(journey, now, width, room)
            WhenAlarmSounds(journey, now, onChangeTimeToGetOut)
            if (!journey.noWay) WalkLabel(journey.walkSeconds)
            journey.checkAge(LocalResources.current, now)?.let { Text(it) }
            if (mayBeLate) MayBeLate()
            // The title says that there is none.
            if (!journey.noWay) Column(Modifier.detailsCard(journey.isTimeToLeave(now)), Arrangement.spacedBy(8.dp)) {
                Text(journey.destination, style = MaterialTheme.typography.titleMedium)
                if (journey.rides.isNotEmpty()) Rides(journey.rides)
                Text(LocalContext.current.plannedArrival(journey), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

/** Nothing once it has sounded. */
@Composable
private fun WhenAlarmSounds(journey: FollowedJourney, now: Instant, onChange: (byMinutes: Int) -> Unit) {
    val soundsAt = journey.soundsAt ?: return
    val minutes = journey.minutesToGetOut
    if (minutes == null) {
        Text(LocalContext.current.alarmAt(soundsAt), style = MaterialTheme.typography.titleMedium)
    } else {
        AlarmTime(
            minutes,
            soundsAt,
            isBeforeLeaving = soundsAt < journey.leaveAt,
            canLessen = true,
            canAdd = journey.canSoundEarlier(now),
            onChange,
        )
    }
}

@Composable
private fun TimeToLeave(journey: FollowedJourney, now: Instant, width: Dp, room: Dp) {
    val title = journey.title(LocalContext.current, now)
    when {
        journey.noWay -> NoWay(journey, title, now)
        // A third of the width has room for the longer word.
        journey.isTimeToLeave(now) -> LeaveNow(minOf(92.dp, room * 0.3f, width / 3))
        journey.isHoursAway(now) -> LeaveAt(journey.leaveAt, title, now, minOf(92.dp, room * 0.3f, width / 5))
        else -> {
            // However long ago the user chose the journey.
            val whole = minOf(journey.leaveAt - journey.startedAt, COUNTS_DOWN_FROM)
            val left = ((journey.leaveAt - now) / whole).toFloat()
            Ring(journey.minutesToLeave(now), title, left, minOf(260.dp, width, room * 0.6f))
        }
    }
}

/** In place of the time to leave, which means nothing then. */
@Composable
private fun NoWay(journey: FollowedJourney, title: String, now: Instant) = Column(
    verticalArrangement = Arrangement.spacedBy(12.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Text(title, textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineLarge)
    if (!journey.isTimeToLeave(now)) Text(stringResource(R.string.journey_still_checking))
}

/** By the clock in London. A screen reader says [title]. */
@Composable
private fun LeaveAt(leaveAt: Instant, title: String, now: Instant, size: Dp) = Column(
    Modifier.clearAndSetSemantics { text = AnnotatedString(title) },
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    val captionStyle = MaterialTheme.typography.titleMedium
    val captionColor = MaterialTheme.colorScheme.onSurfaceVariant
    Text(stringResource(R.string.journey_leave_at), color = captionColor, style = captionStyle)
    Text(clockTime(leaveAt, london), textAlign = TextAlign.Center, style = largeText(size))
    LocalContext.current.dayUnlessToday(leaveAt, now)?.let { Text(it, color = captionColor, style = captionStyle) }
}

@Composable
internal fun Rides(rides: List<FollowedJourney.Ride>) = FlowRow(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
    itemVerticalAlignment = Alignment.CenterVertically,
) {
    for ((name, mode) in rides) if (mode == null) Text(name) else LineBadge(name, mode)
}

/** Stops the sound first. From the time to leave, that ends the journey too. */
@Composable
private fun End(journey: FollowedJourney, isTimeToLeave: Boolean, onSilence: () -> Unit, onEnd: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val standsOut = if (isTimeToLeave) colors.surface else colors.primary
    when {
        journey.isSounding -> EndButton(stringResource(R.string.alarm_stop_alarm), onSilence, standsOut)
        isTimeToLeave -> EndButton(stringResource(R.string.alarm_done), onEnd, standsOut)
        else -> EndButton(stringResource(R.string.alarm_stop_following), onEnd)
    }
}
