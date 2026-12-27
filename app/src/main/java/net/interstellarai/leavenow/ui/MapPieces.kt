package net.interstellarai.leavenow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.interstellarai.leavenow.R

internal val mapButtonSize = 48.dp

/** [description] is what a screen reader says for [icon]. */
@Composable
internal fun RoundMapButton(icon: Painter, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick,
        modifier.size(mapButtonSize),
        shape = CircleShape,
        color = if (isSystemInDarkTheme()) colors.surfaceVariant else colors.surface,
        contentColor = colors.onSurface,
        shadowElevation = 4.dp,
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, description, Modifier.size(22.dp)) }
    }
}

/** Beside a [RoundMapButton]. */
@Composable
internal fun MapPill(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick,
        modifier,
        // Round ends for one line. A circle would cut off the corners of large text on several.
        shape = RoundedCornerShape(28.dp),
        color = if (isSystemInDarkTheme()) colors.surfaceVariant else colors.surface,
        contentColor = colors.onSurface,
        shadowElevation = 4.dp,
    ) {
        Row(
            Modifier.heightIn(min = 52.dp).padding(horizontal = 18.dp, vertical = 8.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
            content,
        )
    }
}

/** How far a map goes on behind [MapPanel], so that it shows beside the round corners. */
internal val mapBehindPanel = 28.dp

/** Lies over the lower part of the map. */
@Composable
internal fun MapPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Surface(
    modifier.fillMaxWidth(),
    shape = RoundedCornerShape(topStart = mapBehindPanel, topEnd = mapBehindPanel),
    shadowElevation = 12.dp,
) {
    Column(Modifier.padding(start = 20.dp, top = 10.dp, end = 20.dp, bottom = 20.dp)) {
        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .padding(bottom = 14.dp)
                .size(40.dp, 4.dp)
                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.36f), CircleShape),
        )
        content()
    }
}

/** One text, so that a screen reader reads the number with its unit. Zero [minutes] is less than one. */
@Composable
internal fun TimeToLeave(minutes: Long, modifier: Modifier = Modifier) {
    val text =
        if (minutes == 0L) stringResource(R.string.leave_in_under_a_minute) else stringResource(R.string.board_minutes, minutes)
    Text(
        withLargeNumber(text),
        modifier,
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge.copy(lineHeight = TextUnit.Unspecified),
    )
}

/** [text] must have a number in it. */
internal fun withLargeNumber(text: String): AnnotatedString = buildAnnotatedString {
    append(text)
    // Not found by the number itself, which some languages write in digits of their own.
    val digits = SpanStyle(fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
    addStyle(digits, text.indexOfFirst { it.isDigit() || it == '<' }, text.indexOfLast(Char::isDigit) + 1)
}

/** Says that something is wrong, such as a disruption, with a sign as well as by colour. */
@Composable
internal fun WarningLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.tertiary,
) =
    Row(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_warning), contentDescription = null, Modifier.size(18.dp), color)
        Text(text, color = color, style = MaterialTheme.typography.labelLarge)
    }
