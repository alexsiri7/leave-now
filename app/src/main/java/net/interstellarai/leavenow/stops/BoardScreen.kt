package net.interstellarai.leavenow.stops

import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.alarm.AlarmSession
import net.interstellarai.leavenow.map.LondonMap
import net.interstellarai.leavenow.map.MapLine
import net.interstellarai.leavenow.map.MapMarker
import net.interstellarai.leavenow.map.cameraAround
import net.interstellarai.leavenow.tfl.Departure
import net.interstellarai.leavenow.tfl.LineStatus
import net.interstellarai.leavenow.tfl.TflFailure
import net.interstellarai.leavenow.tfl.TransportMode
import net.interstellarai.leavenow.tfl.isRetried
import net.interstellarai.leavenow.tfl.linesOf
import net.interstellarai.leavenow.tfl.statusIn
import net.interstellarai.leavenow.ui.DisruptionLabels
import net.interstellarai.leavenow.ui.LineBadges
import net.interstellarai.leavenow.ui.LineStatusNotices
import net.interstellarai.leavenow.ui.MapPanel
import net.interstellarai.leavenow.ui.RoundMapButton
import net.interstellarai.leavenow.ui.SideBySide
import net.interstellarai.leavenow.ui.mapBehindPanel
import net.interstellarai.leavenow.ui.mapButtonSize
import net.interstellarai.leavenow.ui.modeColour
import net.interstellarai.leavenow.walk.wholeMinutes
import java.time.ZoneId
import java.util.Formatter
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@Composable
internal fun Board(
    stop: SavedStop,
    viewModel: BoardViewModel,
    walkRecording: WalkRecordingViewModel,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onOpenSettings: () -> Unit,
    onStartAlarm: (AlarmSession) -> Unit,
) {
    var now by remember { mutableStateOf(Clock.System.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(stop, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                while (true) {
                    now = Clock.System.now()
                    delay(1.seconds)
                }
            }
            viewModel.show(stop)
        }
    }
    val shown by viewModel.state.collectAsState()
    val state = shown?.showing(stop) ?: BoardState(stop)
    val statuses by viewModel.statuses.collectAsState()
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(-mapBehindPanel)) {
        val walkSeconds = (state.walk as? BoardState.Walk.Known)?.seconds
        WalkMap(state, walkSeconds, mapBehindPanel, onBack, Modifier.weight(3f)) {
            RoundMapButton(painterResource(R.drawable.ic_edit), stringResource(R.string.edit_saved_title), onEdit)
        }
        MapPanel(Modifier.weight(4f)) {
            val rows = state.rows(now)
            LazyColumn {
                item {
                    Column(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(12.dp)) {
                        WalkRecordingStatus(walkRecording)
                        NameAndAge(state, now)
                        state.failure?.let { DataFailure(it, onOpenSettings) }
                        WhyWalkIsUnknown(state.walk, onOpenSettings)
                        TimeLine(rows, stop.mode, state.walkWithBufferSeconds)
                        LineStatusNotices(state.lines, statuses)
                        if (state.served == null) {
                            val text = if (state.servedFailed) {
                                R.string.line_status_others_unavailable
                            } else {
                                R.string.line_status_checking
                            }
                            Text(stringResource(text))
                        }
                        if (state.loaded?.departures?.isEmpty() == true) Text(stringResource(R.string.board_empty))
                    }
                }
                items(rows) { row ->
                    DepartureRow(
                        row,
                        stop.mode,
                        onStartAlarm = { state.alarmFor(row.departure, Clock.System.now())?.let(onStartAlarm) },
                        statuses = statuses,
                    )
                }
                item { WalkTime(state, walkRecording) }
            }
        }
    }
}

/**
 * The walk from the user to the stop, which takes [walkSeconds], under a button back and [action]. Something else lies
 * over the lowest [coveredBelow].
 */
@Composable
internal fun WalkMap(
    state: BoardState,
    walkSeconds: Int?,
    coveredBelow: Dp,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    // As wide as a button, which keeps the walk time in the middle.
    action: @Composable () -> Unit = { Spacer(Modifier.size(mapButtonSize)) },
) = Box(modifier) {
    val stop = state.stop
    val walk = state.drawnWalk
    val colour = MaterialTheme.colorScheme.onSurface
    var controlsHeight by remember { mutableIntStateOf(0) }
    LondonMap(
        camera = cameraAround(walk?.points ?: listOf(stop.place)),
        closerCamera = cameraAround(listOf(stop.place)),
        markers = listOf(MapMarker(stop.place, modeColour(stop.mode), label = null)),
        lines = listOfNotNull(
            walk?.let { MapLine(it.points, colour, if (it.followsStreets) MapLine.Look.Dots else MapLine.Look.Dashes) },
        ),
        position = state.position,
        description = stringResource(if (walk == null) R.string.board_map else R.string.board_map_with_walk, stop.name),
        coveredAbove = with(LocalDensity.current) { controlsHeight.toDp() },
        coveredBelow = coveredBelow,
        onChoose = {},
    )
    Row(
        Modifier
            .onSizeChanged { controlsHeight = it.height }
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(10.dp),
        Alignment.CenterVertically,
    ) {
        RoundMapButton(painterResource(R.drawable.ic_back), stringResource(R.string.back), onBack)
        Box(Modifier.weight(1f), Alignment.Center) {
            if (walk != null && walkSeconds != null) WalkLabel(walkSeconds)
        }
        action()
    }
}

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

@Composable
private fun NameAndAge(state: BoardState, now: Instant) = FlowRow(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    itemVerticalAlignment = Alignment.CenterVertically,
) {
    Title(state.stop.name)
    val age = state.loaded?.let { now - it.at }
    when {
        age != null && state.failure == null && age < 1.minutes -> Live()
        age != null -> Text(ageText(age), style = MaterialTheme.typography.bodyMedium)
        state.failure == null -> CircularProgressIndicator()
    }
}

@Composable
private fun Live() = Row(
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val color = MaterialTheme.colorScheme.primary
    Box(Modifier.size(8.dp).background(color, CircleShape))
    Text(stringResource(R.string.board_live), color = color, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun WhyWalkIsUnknown(walk: BoardState.Walk, onOpenSettings: () -> Unit) = when (walk) {
    is BoardState.Walk.Known -> Unit
    BoardState.Walk.WorkingOut -> Text(stringResource(R.string.board_walk_working_out))
    BoardState.Walk.LocationRefused -> {
        Text(stringResource(R.string.board_location_refused))
        TextButton(onOpenSettings) { Text(stringResource(R.string.settings_title)) }
    }
    BoardState.Walk.LocationUnavailable -> Text(stringResource(R.string.board_location_unavailable))
}

/** What the walk time is, and the button to time it. */
@Composable
private fun WalkTime(state: BoardState, walkRecording: WalkRecordingViewModel) {
    val recordingState by walkRecording.state.collectAsState()
    val walk = state.walk
    val seconds = (walk as? BoardState.Walk.Known)?.seconds
    HorizontalDivider()
    Column(Modifier.padding(top = 12.dp)) {
        if (seconds != null && state.settings != null) {
            Text(stringResource(R.string.board_walk, seconds, state.settings.bufferSeconds))
        }
        // The recording is compared with the walk time known now, so not before that is worked out.
        if (recordingState == WalkRecordingViewModel.State.None && walk != BoardState.Walk.WorkingOut) {
            TextButton({ walkRecording.start(state.stop, seconds) }) { Text(stringResource(R.string.recording_start)) }
        }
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
        stringResource(R.string.board_updated_seconds, age.inWholeSeconds)
    } else {
        stringResource(R.string.board_updated_minutes, age.inWholeMinutes)
    }

@Composable
internal fun DepartureRow(
    row: BoardState.Row,
    mode: TransportMode,
    onStartAlarm: () -> Unit,
    statuses: Map<String, LineStatus>,
) {
    HorizontalDivider()
    val departure = @Composable { DepartureDetails(row, mode, statuses) }
    val hasGone = row.secondsLeft != null && row.secondsLeft < 0
    val modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
    @Composable
    fun Unavailable(@StringRes reason: Int) = SideBySide(modifier, departure) { MutedLabel(reason) }
    val whyNoTime = row.departure.status.whyNoTime
    when {
        whyNoTime != null -> Unavailable(whyNoTime)
        hasGone -> Unavailable(R.string.board_time_passed)
        row.minutesToLeave != null ->
            SideBySide(modifier, departure) { LeaveInButton(row.minutesToLeave, onStartAlarm) }
        row.catchable == false -> SideBySide(modifier, departure) { TooSoon(onStartAlarm) }
        // The walk time is unknown.
        else -> Box(modifier) { departure() }
    }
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
private fun DepartureDetails(
    row: BoardState.Row,
    mode: TransportMode,
    statuses: Map<String, LineStatus>,
) {
    val departure = row.departure
    val colors = MaterialTheme.colorScheme
    LineBadges(departure.lines, mode) {
        Column(Modifier.weight(1f)) {
            Text(
                departure.destination ?: stringResource(R.string.board_destination_unknown),
                color = if (row.catchable == false) colors.onSurfaceVariant else colors.onSurface,
                style = MaterialTheme.typography.titleMedium,
            )
            val time = when {
                departure.status != Departure.Status.Expected -> scheduled(departure.time)
                row.secondsLeft == null || row.secondsLeft < 0 -> null
                row.secondsLeft < 60 -> stringResource(R.string.board_due)
                else -> stringResource(R.string.board_minutes, row.secondsLeft / 60)
            }
            Text(
                (listOfNotNull(time) + departure.platforms).joinToString(" · "),
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            DisruptionLabels(departure.linesOf(mode).map { it.statusIn(statuses) })
        }
    }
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

@Composable
private fun TooSoon(onStartAlarm: () -> Unit) =
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        MutedLabel(R.string.board_too_soon)
        OutlinedIconButton(
            onStartAlarm,
            Modifier.size(48.dp),
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.outline),
        ) {
            Icon(painterResource(R.drawable.ic_bell), stringResource(R.string.alarm_set), Modifier.size(18.dp))
        }
    }

@Composable
private fun MutedLabel(@StringRes text: Int) = Text(
    stringResource(text),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.labelLarge,
)

@Composable
private fun scheduled(time: Instant) = stringResource(R.string.board_scheduled, clockTime(time))

/** In the phone's time zone when [zone] is null. */
@Composable
internal fun clockTime(time: Instant, zone: ZoneId? = null): String =
    formatted(time, zone, DateUtils.FORMAT_SHOW_TIME)

/** Such as `Mon, Jan 4`, in the user's language. */
@Composable
internal fun weekdayAndDate(time: Instant, zone: ZoneId): String = formatted(
    time,
    zone,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL,
)

@Composable
private fun formatted(time: Instant, zone: ZoneId?, flags: Int): String {
    val millis = time.toEpochMilliseconds()
    return DateUtils.formatDateRange(LocalContext.current, Formatter(), millis, millis, flags, zone?.id).toString()
}
