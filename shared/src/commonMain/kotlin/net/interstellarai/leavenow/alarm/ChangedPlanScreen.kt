package net.interstellarai.leavenow.alarm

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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_leave_at
import net.interstellarai.leavenow.alarm_not_allowed
import net.interstellarai.leavenow.alarm_stop_alarm
import net.interstellarai.leavenow.change_got_it
import net.interstellarai.leavenow.change_leave_at_instead
import net.interstellarai.leavenow.change_take
import net.interstellarai.leavenow.journey_leave_at
import net.interstellarai.leavenow.journey_other_ways
import net.interstellarai.leavenow.journey_still_checking
import net.interstellarai.leavenow.ui.BarPart
import net.interstellarai.leavenow.ui.LegBar
import net.interstellarai.leavenow.ui.WarningLabel
import net.interstellarai.leavenow.ui.Words
import net.interstellarai.leavenow.ui.amber
import net.interstellarai.leavenow.ui.clockTime
import net.interstellarai.leavenow.ui.darkAmber
import net.interstellarai.leavenow.ui.words
import net.interstellarai.leavenow.walk
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** In place of the countdown until the user confirms the [change], but never from the time to leave. */
@Composable
fun ChangedPlanScreen(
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
    val words = words()
    val color = MaterialTheme.colorScheme.onSurface
    Column(
        modifier.verticalScroll(rememberScrollState()).fillMaxWidth().padding(horizontal = 20.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        val causes = if (journey.noWay) listOf(change.cause) else change.causes
        causes.map { it.text(words) }.distinct().forEach { WarningLabel(it, color = color) }
        Text(journey.whatToTake(change, words), style = MaterialTheme.typography.displaySmall)
        if (journey.noWay) {
            Text(stringResource(Res.string.journey_still_checking))
        } else {
            NewPlan(journey, change.unconfirmed.map { it.leaveAtBefore })
        }
        WhenAlarmSounds(journey, now, onChange = null)
        journey.checkAge(words, now)?.let { Text(it) }
        if (mayBeLate) WarningLabel(stringResource(Res.string.alarm_not_allowed), color = color)
    }
}

private fun FollowedJourney.whatToTake(change: Change, words: Words): String = when {
    noWay -> noWayTitle(words)
    change.isToOtherLines -> takeInstead(words)
    rides.isEmpty() -> words.text(Res.string.walk)
    else -> words.text(Res.string.change_take, wayNames)
}

@Composable
private fun NewPlan(journey: FollowedJourney, timesBefore: List<Instant>) = Column(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(22.dp)).padding(18.dp, 14.dp),
    Arrangement.spacedBy(12.dp),
) {
    NewTimeToLeave(journey.leaveAt, timesBefore)
    val steps = journey.stepsNow()
    // An earlier version of the app stored none.
    if (steps.isEmpty()) Rides(journey.ridesNow) else LegBar(steps.map { it.barPart() })
    Text(journey.arrivalInTime(words()), style = MaterialTheme.typography.titleMedium)
}

private fun FollowedJourney.Step.barPart(): BarPart {
    val duration = endsAt - startsAt
    return ride?.let { BarPart.Ride(duration, it.name, it.mode) } ?: BarPart.Walk(duration)
}

/**
 * With the latest of the other times [before] struck through, because waiting for that one costs the most. A screen
 * reader does not say by itself that it is struck through.
 */
@Composable
private fun NewTimeToLeave(leaveAt: Instant, before: List<Instant>) {
    val words = words()
    val time = words.clockTime(leaveAt)
    val timeBefore = before.sortedDescending().map(words::clockTime).firstOrNull { it != time }
    val description = if (timeBefore == null) {
        stringResource(Res.string.alarm_leave_at, time)
    } else {
        stringResource(Res.string.change_leave_at_instead, time, timeBefore)
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val typography = MaterialTheme.typography
    Column(Modifier.clearAndSetSemantics { text = AnnotatedString(description) }) {
        Text(stringResource(Res.string.journey_leave_at), color = muted, style = typography.titleMedium)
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
    val gotIt = @Composable { EndButton(stringResource(Res.string.change_got_it), onConfirm, colors.inverseSurface) }
    val otherWays = @Composable {
        EndButton(stringResource(Res.string.journey_other_ways), onOtherWays, outline = colors.onSurface)
    }
    when {
        isSounding -> EndButton(stringResource(Res.string.alarm_stop_alarm), onSilence, colors.inverseSurface)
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
