package net.interstellarai.leavenow.alarm

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.journey.mapLines
import net.interstellarai.leavenow.journey.marks
import net.interstellarai.leavenow.location.AllowLocation
import net.interstellarai.leavenow.location.Fix
import net.interstellarai.leavenow.location.preciseLocationAllowed
import net.interstellarai.leavenow.tfl.londonZone
import net.interstellarai.leavenow.trip_arrival
import net.interstellarai.leavenow.trip_current_step
import net.interstellarai.leavenow.trip_end
import net.interstellarai.leavenow.trip_leaves
import net.interstellarai.leavenow.trip_leaves_from
import net.interstellarai.leavenow.trip_next_step
import net.interstellarai.leavenow.trip_step_back
import net.interstellarai.leavenow.trip_without_location
import net.interstellarai.leavenow.ui.BackHandler
import net.interstellarai.leavenow.ui.clockTime
import net.interstellarai.leavenow.ui.words
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** Fills the window with the trip until the user goes back to the rest of the app. */
@Composable
fun TripScreen(trip: ActiveTrip, alarm: AlarmViewModel, tripMap: TripMapViewModel, fix: Fix?) {
    BackHandler(onBack = alarm::leaveScreen)
    KeepBus(trip.bus?.vehicleId, tripMap)
    val shownOnMap by tripMap.state.collectAsState()
    TripScreen(
        trip,
        fix,
        shownOnMap.bus,
        onBack = alarm::leaveScreen,
        onStepBack = { alarm.stepBack(trip) },
        onNextStep = { alarm.nextStep(trip) },
        onEnd = alarm::end,
    )
}

@Composable
fun TripScreen(
    trip: ActiveTrip,
    fix: Fix?,
    calls: BusCalls?,
    onBack: () -> Unit,
    onStepBack: () -> Unit,
    onNextStep: () -> Unit,
    onEnd: () -> Unit,
) {
    val now by currentTime()
    JourneyWindow(
        MaterialTheme.colorScheme.surface,
        onBack,
        details = { modifier -> Details(trip, fix, calls, now, onStepBack, onNextStep, modifier) },
        end = { EndButton(stringResource(Res.string.trip_end), onEnd) },
    )
}

/**
 * The current step with the buttons to change it, then the trip on a map and all steps, which are beside the rest in a
 * wide window. Scrolls when it is too tall.
 */
@Composable
private fun Details(
    trip: ActiveTrip,
    fix: Fix?,
    calls: BusCalls?,
    now: Instant,
    onStepBack: () -> Unit,
    onNextStep: () -> Unit,
    modifier: Modifier,
) = BoxWithConstraints(modifier) {
    val height = tripMapHeight(maxHeight)
    val bus = calls?.let { trip.bus?.onItsWay(it, now) }
    val whereNow = @Composable {
        Text(trip.stepTitle(words()), style = MaterialTheme.typography.displaySmall)
        if (trip.isWaiting) Waiting(trip.stepsNow()[trip.current])
        if (!trip.isRiding) bus?.let { StopsAway(it.stopsAway) }
        ChangeStep(trip, onStepBack, onNextStep)
        if (!preciseLocationAllowed()) {
            Text(stringResource(Res.string.trip_without_location))
            AllowLocation()
        }
    }
    val map = @Composable {
        if (trip.steps.any { it.paths.isNotEmpty() }) {
            val colour = MaterialTheme.colorScheme.onSurface
            TripMap(
                lines = remember(trip.steps, colour) { trip.mapLines(walkColour = colour) },
                marks = remember(trip.steps, colour) { trip.marks(colour) },
                trip.destination,
                way = trip.steps.mapNotNull { it.ride?.name }.joinToString(),
                fix?.takeIf { it.isRecent(now) }?.position,
                bus,
                busLine = trip.rideAhead?.let { trip.steps[it].ride?.name },
                subject = trip.startedAt,
                Modifier.height(height),
            )
        }
    }
    val column = Modifier.padding(horizontal = 20.dp)
    val arrangement = Arrangement.spacedBy(12.dp)
    if (maxWidth >= 600.dp) {
        Row(Modifier.verticalScroll(rememberScrollState()).fillMaxWidth()) {
            Column(column.weight(1f), arrangement) {
                whereNow()
                map()
            }
            Column(column.weight(1f), arrangement) { Steps(trip) }
        }
    } else {
        Column(Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().then(column), arrangement) {
            whereNow()
            map()
            Steps(trip)
        }
    }
}

@Composable
private fun Waiting(ride: FollowedJourney.Step) {
    val time = clockTime(ride.startsAt, londonZone)
    Text(
        ride.from?.let { stringResource(Res.string.trip_leaves_from, it, time) } ?: stringResource(Res.string.trip_leaves, time),
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun ChangeStep(trip: ActiveTrip, onStepBack: () -> Unit, onNextStep: () -> Unit) = FlowRow(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    val size = Modifier.heightIn(min = 48.dp)
    OutlinedButton(onStepBack, size, enabled = trip.current > 0) { Text(stringResource(Res.string.trip_step_back)) }
    FilledTonalButton(onNextStep, size, enabled = !trip.isAtLast) { Text(stringResource(Res.string.trip_next_step)) }
}

/** Where to, every step with its time, and the arrival. */
@Composable
private fun Steps(trip: ActiveTrip) = Column(Modifier.detailsCard(isTimeToLeave = false), Arrangement.spacedBy(4.dp)) {
    Text(trip.destination, style = MaterialTheme.typography.titleLarge)
    trip.stepsNow().forEachIndexed { index, step ->
        if (index == trip.current) CurrentStep(step, trip.destination) else OtherStep(step, trip.destination, index < trip.current)
    }
    Text(
        stringResource(Res.string.trip_arrival, clockTime(trip.expectedArrival, londonZone)),
        style = MaterialTheme.typography.titleMedium,
    )
}

private val stepPadding = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)

@Composable
private fun CurrentStep(step: FollowedJourney.Step, destination: String) {
    val colors = MaterialTheme.colorScheme
    val isCurrent = stringResource(Res.string.trip_current_step)
    CompositionLocalProvider(
        LocalContentColor provides colors.onPrimaryContainer,
        LocalTextStyle provides LocalTextStyle.current.copy(fontWeight = FontWeight.Bold),
    ) {
        Step(
            step,
            destination,
            Modifier.semantics(mergeDescendants = true) { stateDescription = isCurrent }
                .background(colors.primaryContainer, RoundedCornerShape(14.dp))
                .then(stepPadding),
        )
    }
}

@Composable
private fun OtherStep(step: FollowedJourney.Step, destination: String, isDone: Boolean) {
    val colors = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalContentColor provides if (isDone) colors.onSurfaceVariant else colors.onSurface) {
        Step(step, destination, stepPadding)
    }
}
