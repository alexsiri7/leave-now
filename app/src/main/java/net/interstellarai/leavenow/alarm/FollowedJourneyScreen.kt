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
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Fills the window with the followed journey until the user goes back to the rest of the app. */
@Composable
fun FollowedJourneyScreen(journey: FollowedJourney, alarm: AlarmViewModel, onOtherWays: () -> Unit = {}) {
    val mayBeLate by alarm.mayBeLate.collectAsState()
    val now by currentTime()
    BackHandler(onBack = alarm::leaveScreen)
    val change = journey.changeToConfirm
    if (change != null && !journey.isTimeToLeave(now)) {
        ChangedPlanScreen(
            journey,
            change,
            now,
            mayBeLate,
            onBack = alarm::leaveScreen,
            onSilence = alarm::silence,
            onConfirm = { alarm.confirmChange(journey, change) },
            onOtherWays,
        )
    } else {
        FollowedJourneyScreen(journey, mayBeLate, alarm::leaveScreen, alarm::silence, alarm::end, alarm::changeTimeToGetOut)
    }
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
    JourneyWindow(
        color = if (isTimeToLeave) colors.primary else colors.surface,
        onBack,
        details = { modifier -> Details(journey, mayBeLate, now, onChangeTimeToGetOut, modifier) },
        end = { End(journey, isTimeToLeave, onSilence, onEnd) },
    )
}

/** The back button, [details] in the height that is left, and [end] below it, which is told whether the window is low. */
@Composable
internal fun JourneyWindow(
    color: Color,
    onBack: () -> Unit,
    details: @Composable (Modifier) -> Unit,
    end: @Composable (isLow: Boolean) -> Unit,
    contentColor: Color = contentColorFor(color),
) {
    val back = @Composable {
        RoundMapButton(
            painterResource(R.drawable.ic_back),
            stringResource(R.string.back),
            onBack,
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
    Surface(Modifier.fillMaxSize(), color = color, contentColor = contentColor) {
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
                end(isLow)
            }
        }
    }
}

/** When to leave and the alarm, then the trip. Beside each other in a wide window. Scrolls when it is too tall. */
@Composable
private fun Details(
    journey: FollowedJourney,
    mayBeLate: Boolean,
    now: Instant,
    onChangeTimeToGetOut: (byMinutes: Int) -> Unit,
    modifier: Modifier,
) = BoxWithConstraints(modifier) {
    val room = maxHeight
    val isWide = maxWidth >= 600.dp && journey.steps.isNotEmpty()
    val width = (if (isWide) maxWidth / 2 else maxWidth) - 40.dp
    val whenToLeave = @Composable {
        TimeToLeave(journey, now, width, room)
        // The user may not have seen the change before it was time to leave.
        if (journey.isTimeToLeave(now) && !journey.noWay && journey.change?.isToOtherLines == true) {
            Text(
                journey.takeInstead(LocalResources.current),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        WhenAlarmSounds(journey, now, onChangeTimeToGetOut)
        // The first step says it too.
        if (!journey.noWay && journey.steps.isEmpty()) WalkLabel(journey.walkSeconds)
        journey.checkAge(LocalResources.current, now)?.let { Text(it) }
        if (mayBeLate) MayBeLate()
    }
    // The title says that there is no way.
    val trip = @Composable { if (!journey.noWay) TripCard(journey, now) }
    val column = Modifier.heightIn(min = room).padding(horizontal = 20.dp)
    val arrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
    if (isWide) {
        Row(Modifier.verticalScroll(rememberScrollState()).fillMaxWidth()) {
            Column(column.weight(1f), arrangement, Alignment.CenterHorizontally) { whenToLeave() }
            Column(column.weight(1f), arrangement) { trip() }
        }
    } else {
        Column(
            Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().then(column),
            arrangement,
            Alignment.CenterHorizontally,
        ) {
            whenToLeave()
            trip()
        }
    }
}

/** Where to, every step with its time, and the arrival. */
@Composable
private fun TripCard(journey: FollowedJourney, now: Instant) =
    Column(Modifier.detailsCard(journey.isTimeToLeave(now)), Arrangement.spacedBy(12.dp)) {
        Text(journey.destination, style = MaterialTheme.typography.titleLarge)
        val steps = journey.stepsNow()
        steps.forEach { Step(it, journey.destination) }
        if (steps.isEmpty() && journey.rides.isNotEmpty()) Rides(journey.rides)
        Text(LocalContext.current.plannedArrival(journey), style = MaterialTheme.typography.titleMedium)
    }

@Composable
private fun Step(step: FollowedJourney.Step, destination: String) = Row(
    Modifier.fillMaxWidth(),
    Arrangement.spacedBy(12.dp),
    Alignment.CenterVertically,
) {
    Text(clockTime(step.startsAt, london), style = MaterialTheme.typography.titleMedium)
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        val ride = step.ride
        if (ride == null) {
            Text(stringResource(R.string.journey_step_walk_to, step.to ?: destination))
        } else {
            Rides(listOf(ride))
            step.from?.let { Text(stringResource(R.string.journey_step_from, it)) }
            step.to?.let {
                Text(stringResource(R.string.journey_step_off, it), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
    Text(stringResource(R.string.board_minutes, (step.endsAt - step.startsAt + 30.seconds).inWholeMinutes))
}

/** Or when it did. Nothing while it sounds, or once it is time to leave. Without [onChange] it cannot be changed here. */
@Composable
internal fun WhenAlarmSounds(journey: FollowedJourney, now: Instant, onChange: ((byMinutes: Int) -> Unit)?) {
    val soundsAt = journey.soundsAt
    if (soundsAt == null) {
        if (!journey.isSounding && !journey.isTimeToLeave(now)) {
            Text(
                stringResource(R.string.journey_alarm_went_off, clockTime(journey.alarmAt, london)),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        return
    }
    val minutes = journey.minutesToGetOut
    if (minutes == null || onChange == null) {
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
            // Smaller above the steps, so that the trip shows without scrolling.
            val size = if (journey.steps.isEmpty()) 260.dp else 200.dp
            Ring(journey.minutesToLeave(now), title, left, minOf(size, width, room * 0.6f))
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
