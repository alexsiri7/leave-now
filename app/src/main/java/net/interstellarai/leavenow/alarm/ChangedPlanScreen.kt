package net.interstellarai.leavenow.alarm

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.tfl.london
import net.interstellarai.leavenow.ui.BarPart
import net.interstellarai.leavenow.ui.LegBar
import net.interstellarai.leavenow.ui.WarningLabel
import net.interstellarai.leavenow.ui.amber
import net.interstellarai.leavenow.ui.clockTime
import net.interstellarai.leavenow.ui.darkAmber
import kotlin.time.Instant

/** In place of the countdown until the user confirms the [change], but never from the time to leave. */
@Composable
internal fun ChangedPlanScreen(
    journey: FollowedJourney,
    change: Change,
    now: Instant,
    mayBeLate: Boolean,
    onBack: () -> Unit,
    onSilence: () -> Unit,
    onConfirm: () -> Unit,
    onOtherWays: () -> Unit,
) = JourneyWindow(
    color = if (isSystemInDarkTheme()) darkAmber else amber,
    onBack,
    details = { modifier -> ChangedPlan(journey, change, now, mayBeLate, modifier) },
    end = { isLow -> Answers(journey.isSounding, areBesideEachOther = isLow, onSilence, onConfirm, onOtherWays) },
    contentColor = MaterialTheme.colorScheme.onSurface,
)

/** Scrolls when it is too tall. */
@Composable
private fun ChangedPlan(journey: FollowedJourney, change: Change, now: Instant, mayBeLate: Boolean, modifier: Modifier) {
    val resources = LocalResources.current
    val color = MaterialTheme.colorScheme.onSurface
    Column(
        modifier.verticalScroll(rememberScrollState()).fillMaxWidth().padding(horizontal = 20.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        WarningLabel(change.cause.text(resources), color = color)
        Text(journey.whatToTake(change, resources), style = MaterialTheme.typography.displaySmall)
        if (journey.noWay) Text(stringResource(R.string.journey_still_checking)) else NewPlan(journey, change)
        NewAlarmTime(journey)
        journey.checkAge(resources, now)?.let { Text(it) }
        if (mayBeLate) WarningLabel(stringResource(R.string.alarm_not_allowed), color = color)
    }
}

/** Whatever the change is, because it can follow one to other lines that the user has not seen. */
private fun FollowedJourney.whatToTake(change: Change, resources: Resources): String = when {
    noWay -> noWayTitle(resources)
    change.kind == Change.Kind.TakeOther -> takeInstead(resources)
    rides.isEmpty() -> resources.getString(R.string.walk)
    else -> resources.getString(R.string.change_take, wayNames)
}

@Composable
private fun NewPlan(journey: FollowedJourney, change: Change) = Column(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(22.dp)).padding(18.dp, 14.dp),
    Arrangement.spacedBy(12.dp),
) {
    NewTimeToLeave(journey.leaveAt, change.leaveAtBefore)
    val steps = journey.stepsNow()
    // An earlier version of the app stored none.
    if (steps.isEmpty()) Rides(journey.ridesNow) else LegBar(steps.map { it.barPart() })
    Text(LocalContext.current.arrivalInTime(journey), style = MaterialTheme.typography.titleMedium)
}

private fun FollowedJourney.Step.barPart(): BarPart {
    val duration = endsAt - startsAt
    return if (ride == null) BarPart.Walk(duration) else BarPart.Ride(duration, ride.name, ride.mode)
}

/** With the one [before] struck through, which a screen reader does not say by itself. */
@Composable
private fun NewTimeToLeave(leaveAt: Instant, before: Instant) {
    val context = LocalContext.current
    val time = context.clockTime(leaveAt, london)
    val timeBefore = context.clockTime(before, london).takeIf { it != time }
    val description = if (timeBefore == null) {
        stringResource(R.string.alarm_leave_at, time)
    } else {
        stringResource(R.string.change_leave_at_instead, time, timeBefore)
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val typography = MaterialTheme.typography
    Column(Modifier.clearAndSetSemantics { text = AnnotatedString(description) }) {
        Text(stringResource(R.string.journey_leave_at), color = muted, style = typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(time, Modifier.alignByBaseline(), style = typography.headlineLarge)
            timeBefore?.let {
                Text(
                    it,
                    Modifier.alignByBaseline(),
                    color = muted,
                    textDecoration = TextDecoration.LineThrough,
                    style = typography.headlineSmall,
                )
            }
        }
    }
}

/** Or when it went off. Nothing while it sounds. */
@Composable
private fun NewAlarmTime(journey: FollowedJourney) {
    if (journey.isSounding) return
    val context = LocalContext.current
    val text = journey.soundsAt?.let { context.alarmAt(it) }
        ?: stringResource(R.string.journey_alarm_went_off, context.clockTime(journey.alarmAt, london))
    Text(text, style = MaterialTheme.typography.titleMedium)
}

/** While the alarm sounds, only the button that stops it. */
@Composable
private fun Answers(
    isSounding: Boolean,
    areBesideEachOther: Boolean,
    onSilence: () -> Unit,
    onConfirm: () -> Unit,
    onOtherWays: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val gotIt = @Composable { EndButton(stringResource(R.string.change_got_it), onConfirm, colors.inverseSurface) }
    val otherWays = @Composable {
        EndButton(stringResource(R.string.journey_other_ways), onOtherWays, outline = colors.onSurface)
    }
    when {
        isSounding -> EndButton(stringResource(R.string.alarm_stop_alarm), onSilence, colors.inverseSurface)
        areBesideEachOther -> Row {
            Box(Modifier.weight(1f)) { gotIt() }
            Box(Modifier.weight(1f)) { otherWays() }
        }
        else -> Column {
            gotIt()
            otherWays()
        }
    }
}
