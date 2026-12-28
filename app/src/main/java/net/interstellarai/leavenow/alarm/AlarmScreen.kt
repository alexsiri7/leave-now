package net.interstellarai.leavenow.alarm

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.stops.BoardState
import net.interstellarai.leavenow.stops.WalkLabel
import net.interstellarai.leavenow.stops.WalkMap
import net.interstellarai.leavenow.ui.LineBadges
import net.interstellarai.leavenow.ui.RoundMapButton
import net.interstellarai.leavenow.ui.SideBySide
import net.interstellarai.leavenow.ui.WarningLabel
import net.interstellarai.leavenow.ui.clockTime
import net.interstellarai.leavenow.ui.withLargeNumber
import kotlin.math.hypot
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Fills the window with the alarm until the user goes back to the rest of the app. */
@Composable
fun AlarmScreen(session: AlarmSession, alarm: AlarmViewModel, walk: AlarmWalkViewModel) {
    val mayBeLate by alarm.mayBeLate.collectAsState()
    val board by walk.state.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(session.naptanId, session.mode, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { walk.show(session.naptanId, session.mode) }
    }
    BackHandler(onBack = alarm::leaveScreen)
    AlarmScreen(session, mayBeLate, board, alarm::leaveScreen, alarm::end, alarm::followNext)
}

/** Without a [board], leaves the room for the map empty. */
@Composable
internal fun AlarmScreen(
    session: AlarmSession,
    mayBeLate: Boolean,
    board: BoardState?,
    onBack: () -> Unit,
    onEnd: () -> Unit,
    onFollowNext: () -> Unit,
) {
    val now by currentTime()
    val colors = MaterialTheme.colorScheme
    val background = if (session.isActive) colors.surface else colors.primary
    val map = @Composable { modifier: Modifier, fade: Dp, walkSeconds: Int? ->
        Box(modifier) {
            if (board == null) {
                RoundMapButton(
                    painterResource(R.drawable.ic_back),
                    stringResource(R.string.back),
                    onBack,
                    Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                )
            } else {
                WalkMap(board, walkSeconds, coveredBelow = fade, onBack, Modifier.fillMaxSize())
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(fade)
                        .background(Brush.verticalGradient(listOf(background.copy(alpha = 0f), background))),
                )
            }
        }
    }
    val details = @Composable { modifier: Modifier, besideTime: (@Composable (Modifier) -> Unit)? ->
        Column(modifier) {
            Details(session, session.countdown(now, mayBeLate), now, onFollowNext, Modifier.weight(1f), besideTime)
            if (session.isActive) {
                EndButton(stringResource(R.string.alarm_cancel), onEnd)
            } else {
                EndButton(stringResource(R.string.alarm_stop_alarm), onEnd, container = colors.surface)
            }
        }
    }
    Surface(
        Modifier.fillMaxSize(),
        color = background,
        contentColor = if (session.isActive) colors.onSurface else colors.onPrimary,
    ) {
        val insets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
        BoxWithConstraints(Modifier.windowInsetsPadding(insets)) {
            when {
                maxWidth <= maxHeight -> Column {
                    map(Modifier.weight(2f).fillMaxWidth(), 48.dp, session.walkSeconds)
                    details(Modifier.weight(3f), null)
                }
                maxWidth >= 480.dp -> Row {
                    map(Modifier.weight(1f).fillMaxHeight(), 0.dp, session.walkSeconds)
                    details(Modifier.weight(1f).statusBarsPadding(), null)
                }
                // Half of a small window, as on a split screen, has room for the map or the time to leave, but is too
                // narrow for the other texts, and for the walk time beside the map's back button. It is below the map.
                else -> details(Modifier) { map(it, 0.dp, null) }
            }
        }
    }
}

@Composable
internal fun currentTime(): State<Instant> = produceState(Clock.System.now()) {
    while (true) {
        value = Clock.System.now()
        delay(1.seconds)
    }
}

/**
 * What there is to know, the most important first. Scrolls when it is too tall. The time to leave shares its width with
 * [besideTime], if there is one.
 */
@Composable
private fun Details(
    session: AlarmSession,
    countdown: Countdown,
    now: Instant,
    onFollowNext: () -> Unit,
    modifier: Modifier,
    besideTime: (@Composable (Modifier) -> Unit)?,
) = BoxWithConstraints(modifier) {
    val room = maxHeight
    val width = maxWidth
    val drop = session.dropAlert(now)
    Column(
        Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().heightIn(min = room),
        Arrangement.spacedBy(12.dp, if (besideTime == null) Alignment.CenterVertically else Alignment.Top),
        Alignment.CenterHorizontally,
    ) {
        if (besideTime == null) {
            TimeToLeave(session, countdown, now, width - 40.dp, room)
        } else {
            BesideEachOther(
                room,
                start = { besideTime(Modifier) },
                end = {
                    Box(Modifier.statusBarsPadding(), Alignment.Center) {
                        TimeToLeave(session, countdown, now, width / 2 - 40.dp, room)
                    }
                },
                below = { WarningsAndWalk(countdown, drop, session.walkSeconds) },
            )
        }
        Column(
            Modifier.padding(horizontal = 20.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterHorizontally,
        ) {
            Notices(countdown, drop, onFollowNext, areSummedUp = besideTime != null)
            Departure(session, countdown, now)
        }
    }
}

/**
 * [start] and [end] get half of the width each. Their height leaves [below] inside [room], and room for what follows
 * unless [start] would be too low to show the walk. It always fits [end].
 */
@Composable
private fun BesideEachOther(
    room: Dp,
    start: @Composable () -> Unit,
    end: @Composable () -> Unit,
    below: @Composable () -> Unit,
) = Layout(listOf(start, end, below)) { (starts, ends, belows), constraints ->
    val half = constraints.maxWidth / 2
    val placedBelow = belows.single().measure(Constraints.fixedWidth(constraints.maxWidth))
    val placedEnd = ends.single().measure(Constraints.fixedWidth(half))
    val height = maxOf(
        placedEnd.height,
        minOf(room.roundToPx() - placedBelow.height, 160.dp.roundToPx()),
        (room * 0.7f).roundToPx() - placedBelow.height,
    )
    val placedStart = starts.single().measure(Constraints.fixed(half, height))
    layout(constraints.maxWidth, height + placedBelow.height) {
        placedStart.place(0, 0)
        placedEnd.place(half, (height - placedEnd.height) / 2)
        placedBelow.place(0, height)
    }
}

/** The warnings go first, because they must show without scrolling, also with large text. */
@Composable
private fun WarningsAndWalk(countdown: Countdown, drop: DropAlert?, walkSeconds: Int) = FlowRow(
    Modifier.padding(start = 12.dp, top = 4.dp, end = 12.dp),
    Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
    Arrangement.spacedBy(4.dp),
    Alignment.CenterVertically,
) {
    Warnings(countdown, drop, warningColor(countdown))
    WalkLabel(walkSeconds)
}

/** In short, what makes the countdown less certain than it looks. */
@Composable
private fun Warnings(countdown: Countdown, drop: DropAlert?, color: Color) {
    val resources = LocalResources.current
    drop?.let { WarningLabel(it.title(resources), color = color) }
    countdown.warnings(resources)?.let { WarningLabel(it, color = color) }
}

/** Readable on the colour that fills the screen from the time to leave. */
@Composable
private fun warningColor(countdown: Countdown) =
    if (countdown.minutesToLeave != null) MaterialTheme.colorScheme.tertiary else LocalContentColor.current

@Composable
private fun TimeToLeave(session: AlarmSession, countdown: Countdown, now: Instant, width: Dp, room: Dp) {
    val minutes = countdown.minutesToLeave
    if (minutes == null) {
        // A third of the width has room for the longer word.
        LeaveNow(minOf(92.dp, room * 0.3f, width / 3))
    } else {
        val whole = session.leaveAt - session.startedAt
        val left = (session.leaveIn(now) / whole).toFloat()
        Ring(minutes, countdown.title(LocalResources.current), left, minOf(260.dp, width, room * 0.6f))
    }
}

@Composable
internal fun LeaveNow(size: Dp) = Text(
    stringResource(R.string.alarm_leave_now),
    textAlign = TextAlign.Center,
    style = largeText(size),
)

/** As large at every font size, because it has the room it needs and no more. */
@Composable
internal fun largeText(size: Dp): TextStyle =
    MaterialTheme.typography.displayLarge.copy(fontSize = with(LocalDensity.current) { size.toSp() }, lineHeight = 1.em)

/**
 * The [minutes] to leave inside a ring, of which [left] is still to come. No ring where the texts would not fit in it.
 * A screen reader says [title].
 */
@Composable
internal fun Ring(minutes: Long, title: String, left: Float, diameter: Dp) {
    val number = if (minutes == 0L) stringResource(R.string.alarm_under_a_minute) else "$minutes"
    val above = stringResource(R.string.leave_in_title)
    val below = stringResource(R.string.alarm_minutes_unit)
    val captionStyle = MaterialTheme.typography.titleMedium
    val numberStyle = largeText(maxOf(diameter * 0.37f, 40.dp))

    val measurer = rememberTextMeasurer()
    val caption = measurer.measure(above, captionStyle).size
    val digits = measurer.measure(number, numberStyle).size
    val stroke = with(LocalDensity.current) { 14.dp.toPx() }
    val inside = with(LocalDensity.current) { diameter.toPx() } / 2 - stroke
    val textsFit = hypot(caption.width / 2f, digits.height / 2f + caption.height) <= inside &&
        hypot(digits.width / 2f, digits.height / 2f) <= inside

    val colors = MaterialTheme.colorScheme
    val ring = Modifier.size(diameter).drawBehind {
        val corner = Offset(stroke / 2, stroke / 2)
        val arc = Size(size.width - stroke, size.height - stroke)
        drawArc(colors.surfaceVariant, 0f, 360f, useCenter = false, corner, arc, style = Stroke(stroke))
        val angle = 360 * left.coerceIn(0f, 1f)
        drawArc(colors.primary, -90f, angle, useCenter = false, corner, arc, style = Stroke(stroke, cap = StrokeCap.Round))
    }
    Column(
        Modifier.clearAndSetSemantics { text = AnnotatedString(title) }.then(if (textsFit) ring else Modifier),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        Text(above, color = colors.onSurfaceVariant, style = captionStyle)
        if (textsFit) {
            Text(number, style = numberStyle)
            Text(below, color = colors.onSurfaceVariant, style = captionStyle)
        } else {
            // Beside each other, which leaves height for what is below.
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(number, Modifier.alignByBaseline(), style = numberStyle)
                Text(below, Modifier.alignByBaseline(), color = colors.onSurfaceVariant, style = captionStyle)
            }
        }
    }
}

/** What makes the countdown less certain than it looks. Only what [Warnings] leaves out if they [areSummedUp] there. */
@Composable
private fun Notices(countdown: Countdown, drop: DropAlert?, onFollowNext: () -> Unit, areSummedUp: Boolean) {
    val resources = LocalResources.current
    drop?.let {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
            if (!areSummedUp) WarningLabel(it.title(resources), color = warningColor(countdown))
            Text(it.text(resources))
            if (it.next is DropAlert.Next.Catchable) {
                val color = LocalContentColor.current
                OutlinedButton(
                    onFollowNext,
                    Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = color),
                    border = BorderStroke(2.dp, color),
                ) { Text(stringResource(R.string.alarm_follow_next)) }
            }
        }
    }
    if (!areSummedUp) countdown.age(resources)?.let { Text(it) }
    if (countdown.mayBeLate) MayBeLate()
}

/** Why Android can delay the alarm, with the way to allow it. */
@Composable
internal fun MayBeLate() = Column(Modifier.fillMaxWidth()) {
    Text(stringResource(R.string.alarm_needs_exact_alarms))
    AllowExactAlarms()
}

/** What the alarm is for, over the colour of its screen. */
@Composable
internal fun Modifier.detailsCard(isTimeToLeave: Boolean): Modifier {
    val background = when {
        !isTimeToLeave -> MaterialTheme.colorScheme.surfaceContainer
        // Away from the colour of the text, so that it stays readable.
        isSystemInDarkTheme() -> Color.White.copy(alpha = 0.35f)
        else -> Color.Black.copy(alpha = 0.2f)
    }
    return fillMaxWidth().background(background, RoundedCornerShape(22.dp)).padding(18.dp, 14.dp)
}

@Composable
private fun Departure(session: AlarmSession, countdown: Countdown, now: Instant) {
    val colors = MaterialTheme.colorScheme
    SideBySide(
        Modifier.detailsCard(isTimeToLeave = !session.isActive),
        start = {
            LineBadges(session.followed.departure.lines, session.mode) {
                Column(Modifier.weight(1f)) {
                    Text(
                        countdown.destination ?: stringResource(R.string.board_destination_unknown),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    val time = if (session.isActive) {
                        stringResource(R.string.alarm_leave_at, clockTime(session.leaveAt))
                    } else {
                        timeToSpare(session, now)
                    }
                    time?.let {
                        Text(
                            it,
                            color = if (session.isActive) colors.onSurfaceVariant else LocalContentColor.current,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        },
        end = { MinutesToArrival(countdown.minutesToArrival) },
    )
}

/** Null when there is none, or the departure may not come at all. */
@Composable
private fun timeToSpare(session: AlarmSession, now: Instant): String? {
    val toSpare = session.followed.departure.time - now - session.walkSeconds.seconds
    return when {
        session.drop != null || toSpare < Duration.ZERO -> null
        toSpare.inWholeMinutes < 1 -> stringResource(R.string.alarm_to_spare_under_a_minute)
        else -> stringResource(R.string.alarm_to_spare, toSpare.inWholeMinutes)
    }
}

/** A screen reader also says that this is the arrival, not the time to leave. */
@Composable
private fun MinutesToArrival(minutes: Long) {
    val isDue = minutes < 1
    val description =
        if (isDue) stringResource(R.string.alarm_arrival_due) else stringResource(R.string.alarm_arrival, minutes)
    Text(
        if (isDue) {
            AnnotatedString(stringResource(R.string.board_due))
        } else {
            withLargeNumber(stringResource(R.string.board_minutes, minutes))
        },
        Modifier.semantics { contentDescription = description },
        style = if (isDue) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelLarge.copy(lineHeight = 1.em),
    )
}

/** Outlined in [outline] without a [container], which is the colour of one that stands out. */
@Composable
internal fun EndButton(
    label: String,
    onClick: () -> Unit,
    container: Color? = null,
    outline: Color = MaterialTheme.colorScheme.outline,
) {
    val colors = MaterialTheme.colorScheme
    val modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).heightIn(min = 56.dp)
    // Less than usual at the sides, so that large text stays on one line.
    val padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
    if (container == null) {
        OutlinedButton(
            onClick,
            modifier,
            contentPadding = padding,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface),
            border = BorderStroke(2.dp, outline),
        ) { Text(label, textAlign = TextAlign.Center) }
    } else {
        Button(
            onClick,
            modifier,
            contentPadding = padding,
            colors = ButtonDefaults.buttonColors(container, contentColorFor(container)),
        ) { Text(label, textAlign = TextAlign.Center) }
    }
}

/** The way back to the alarm or the trip, above the rest of the app. */
@Composable
internal fun AlarmBar(alarm: Alarm, mayBeLate: Boolean, onOpen: () -> Unit) {
    val now by currentTime()
    when (alarm) {
        is AlarmSession -> {
            val countdown = alarm.countdown(now, mayBeLate)
            AlarmBar(
                countdown.title(LocalResources.current),
                onOpen,
                details = { Warnings(countdown, alarm.dropAlert(now), LocalContentColor.current) },
                end = { LineBadges(alarm.followed.departure.lines, alarm.mode) },
            )
        }
        is FollowedJourney -> AlarmBar(
            alarm.title(LocalContext.current, now),
            onOpen,
            details = {
                val color = LocalContentColor.current
                // The title names it already.
                if (!alarm.noWay) Text(alarm.destination, style = MaterialTheme.typography.bodyMedium)
                if (alarm.isLate && !alarm.noWay) {
                    WarningLabel(LocalContext.current.plannedArrival(alarm), color = color)
                }
                alarm.checkAge(LocalResources.current, now)?.let { WarningLabel(it, color = color) }
                if (mayBeLate) WarningLabel(stringResource(R.string.alarm_not_allowed), color = color)
            },
            end = { Rides(if (alarm.noWay) emptyList() else alarm.ridesNow) },
        )
        is ActiveTrip -> {
            val notice = alarm.notice(LocalContext.current, now, mayBeLate)
            AlarmBar(
                notice.title,
                onOpen,
                details = { Text(notice.text, style = MaterialTheme.typography.bodyMedium) },
                end = { Rides(listOfNotNull(alarm.step.ride)) },
                openLabel = R.string.trip_open,
            )
        }
    }
}

@Composable
private fun AlarmBar(
    title: String,
    onOpen: () -> Unit,
    details: @Composable () -> Unit,
    end: @Composable () -> Unit,
    @StringRes openLabel: Int = R.string.alarm_open,
) = Surface(
    Modifier.fillMaxWidth()
        .clickable(onClickLabel = stringResource(openLabel), role = Role.Button, onClick = onOpen),
    color = MaterialTheme.colorScheme.primary,
) {
    SideBySide(
        Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        start = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_bell), contentDescription = null, Modifier.size(20.dp))
                Column {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    details()
                }
            }
        },
        end = end,
    )
}
