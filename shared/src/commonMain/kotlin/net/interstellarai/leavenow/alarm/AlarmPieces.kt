package net.interstellarai.leavenow.alarm

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlinx.coroutines.delay
import net.interstellarai.leavenow.Res
import net.interstellarai.leavenow.alarm_leave_now
import net.interstellarai.leavenow.alarm_minutes_unit
import net.interstellarai.leavenow.alarm_needs_exact_alarms
import net.interstellarai.leavenow.alarm_not_allowed
import net.interstellarai.leavenow.alarm_open
import net.interstellarai.leavenow.alarm_under_a_minute
import net.interstellarai.leavenow.ic_bell
import net.interstellarai.leavenow.leave_in_title
import net.interstellarai.leavenow.trip_open
import net.interstellarai.leavenow.ui.SideBySide
import net.interstellarai.leavenow.ui.WarningLabel
import net.interstellarai.leavenow.ui.words
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.hypot
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@Composable
fun currentTime(): State<Instant> = produceState(Clock.System.now()) {
    while (true) {
        value = Clock.System.now()
        delay(1.seconds)
    }
}

@Composable
fun LeaveNow(size: Dp) = Text(
    stringResource(Res.string.alarm_leave_now),
    textAlign = TextAlign.Center,
    style = largeText(size),
)

/** As large at every font size, because it has the room it needs and no more. */
@Composable
fun largeText(size: Dp): TextStyle =
    MaterialTheme.typography.displayLarge.copy(fontSize = with(LocalDensity.current) { size.toSp() }, lineHeight = 1.em)

/**
 * The [minutes] to leave inside a ring, of which [left] is still to come. No ring where the texts would not fit in it.
 * A screen reader says [title].
 */
@Composable
fun Ring(minutes: Long, title: String, left: Float, diameter: Dp) {
    val number = if (minutes == 0L) stringResource(Res.string.alarm_under_a_minute) else "$minutes"
    val above = stringResource(Res.string.leave_in_title)
    val below = stringResource(Res.string.alarm_minutes_unit)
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

/** Why the phone can delay the alarm, with the way to allow it. */
@Composable
fun MayBeLate() = Column(Modifier.fillMaxWidth()) {
    Text(stringResource(Res.string.alarm_needs_exact_alarms))
    AllowExactAlarms()
}

/** What the alarm is for, over the colour of its screen. */
@Composable
fun Modifier.detailsCard(isTimeToLeave: Boolean): Modifier {
    val background = when {
        !isTimeToLeave -> MaterialTheme.colorScheme.surfaceContainer
        // Away from the colour of the text, so that it stays readable.
        isSystemInDarkTheme() -> Color.White.copy(alpha = 0.35f)
        else -> Color.Black.copy(alpha = 0.2f)
    }
    return fillMaxWidth().background(background, RoundedCornerShape(22.dp)).padding(18.dp, 14.dp)
}

/** Outlined in [outline] without a [container], which is the colour of one that stands out. */
@Composable
fun EndButton(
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
fun AlarmBar(alarm: Alarm, mayBeLate: Boolean, onOpen: () -> Unit) {
    val now by currentTime()
    when (alarm) {
        is FollowedJourney -> AlarmBar(
            alarm.title(words(), now),
            onOpen,
            details = {
                val color = LocalContentColor.current
                // The title names it already.
                if (!alarm.noWay) Text(alarm.destination, style = MaterialTheme.typography.bodyMedium)
                if (alarm.isLate && !alarm.noWay) {
                    WarningLabel(alarm.plannedArrival(words()), color = color)
                }
                alarm.checkAge(words(), now)?.let { WarningLabel(it, color = color) }
                if (mayBeLate) WarningLabel(stringResource(Res.string.alarm_not_allowed), color = color)
            },
            end = { Rides(if (alarm.noWay) emptyList() else alarm.ridesNow) },
        )
        is ActiveTrip -> {
            val notice = alarm.notice(words(), now, mayBeLate)
            AlarmBar(
                notice.title,
                onOpen,
                details = { Text(notice.text, style = MaterialTheme.typography.bodyMedium) },
                end = { Rides(listOfNotNull(alarm.step.ride)) },
                openLabel = Res.string.trip_open,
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
    openLabel: StringResource = Res.string.alarm_open,
) = Surface(
    Modifier.fillMaxWidth()
        .clickable(onClickLabel = stringResource(openLabel), role = Role.Button, onClick = onOpen),
    color = MaterialTheme.colorScheme.primary,
) {
    SideBySide(
        Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        start = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(Res.drawable.ic_bell), contentDescription = null, Modifier.size(20.dp))
                Column {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    details()
                }
            }
        },
        end = end,
    )
}
