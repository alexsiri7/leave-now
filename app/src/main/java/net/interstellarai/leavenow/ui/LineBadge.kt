package net.interstellarai.leavenow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.interstellarai.leavenow.tfl.TransportMode

internal data class LineColours(val background: Color, val text: Color)

/** What WCAG asks for between text and its background. */
private const val READABLE_CONTRAST = 4.5f

/** Darkens [colour] only until the text is readable. */
private fun whiteTextOn(colour: Color): LineColours {
    val readable = (100 downTo 0).asSequence()
        .map { percent -> colour.darkenedTo(percent / 100f) }
        .first { it.contrastWithWhite() >= READABLE_CONTRAST }
    return LineColours(readable, Color.White)
}

/** For a pale [colour], where white would be readable only after darkening it beyond recognition. */
private fun darkTextOn(colour: Color) = LineColours(colour, ink)

private fun Color.darkenedTo(brightness: Float) = Color(red * brightness, green * brightness, blue * brightness)

private fun Color.contrastWithWhite() = 1.05f / (luminance() + 0.05f)

/**
 * By [line]'s name, because a stored alarm has no ID for it. The colours are from TfL's Digital colour standard. A line
 * it does not name gets its mode's colour. A followed Tube train can serve several, such as
 * `Circle/Hammersmith & City`, and gets the colour of the first.
 */
internal fun lineColours(mode: TransportMode, line: String): LineColours = when (mode) {
    TransportMode.BUS -> whiteTextOn(Color(0xFFDC241F))
    TransportMode.DLR -> whiteTextOn(Color(0xFF00AFAD))
    TransportMode.ELIZABETH_LINE -> whiteTextOn(Color(0xFF60399E))
    TransportMode.TUBE -> when (line.substringBefore('/')) {
        "Bakerloo" -> whiteTextOn(Color(0xFFB26300))
        "Central" -> whiteTextOn(Color(0xFFDC241F))
        "Circle" -> darkTextOn(Color(0xFFFFC80A))
        "District" -> whiteTextOn(Color(0xFF007D32))
        "Hammersmith & City" -> darkTextOn(Color(0xFFF589A6))
        "Jubilee" -> whiteTextOn(Color(0xFF838D93))
        "Metropolitan" -> whiteTextOn(Color(0xFF9B0058))
        "Northern" -> whiteTextOn(Color(0xFF000000))
        "Piccadilly" -> whiteTextOn(Color(0xFF0019A8))
        "Victoria" -> whiteTextOn(Color(0xFF039BE5))
        "Waterloo & City" -> darkTextOn(Color(0xFF76D0BD))
        else -> whiteTextOn(Color(0xFF0019A8))
    }
    TransportMode.OVERGROUND -> when (line) {
        "Liberty" -> whiteTextOn(Color(0xFF61686B))
        "Lioness" -> darkTextOn(Color(0xFFFFA600))
        "Mildmay" -> whiteTextOn(Color(0xFF006FE6))
        "Suffragette" -> whiteTextOn(Color(0xFF18A95D))
        "Weaver" -> whiteTextOn(Color(0xFF9B0058))
        "Windrush" -> whiteTextOn(Color(0xFFDC241F))
        else -> whiteTextOn(Color(0xFFFA7B05))
    }
}

/** For what belongs to the whole mode, such as a stop. */
internal fun modeColour(mode: TransportMode): Color = lineColours(mode, line = "").background

private val badgeShape = RoundedCornerShape(8.dp)

/** One that is [hollow] has the line's colour only around its edge. */
@Composable
internal fun LineBadge(line: String, mode: TransportMode, modifier: Modifier = Modifier, hollow: Boolean = false) {
    val colours = lineColours(mode, line)
    val colors = MaterialTheme.colorScheme
    // Without it, the darkest colours merge into the dark theme's background.
    val border = if (isSystemInDarkTheme()) Modifier.border(1.dp, colors.outline, badgeShape) else Modifier
    val inside =
        if (hollow) Modifier.padding(3.dp).background(colors.surface, RoundedCornerShape(5.dp)) else Modifier
    Box(
        modifier
            .background(colours.background, badgeShape)
            .then(border)
            .defaultMinSize(minWidth = 44.dp, minHeight = 30.dp)
            .then(inside)
            .padding(horizontal = if (hollow) 5.dp else 8.dp, vertical = if (hollow) 1.dp else 4.dp),
        Alignment.Center,
    ) {
        Text(
            line,
            color = if (hollow) colors.onSurfaceVariant else colours.text,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** A badge for each of [lines], as in [LineBadge], then what else there is to say, on as many rows as that needs. */
@Composable
internal fun LineBadges(
    lines: List<String>,
    mode: TransportMode,
    modifier: Modifier = Modifier,
    hollow: Boolean = false,
    rest: @Composable FlowRowScope.() -> Unit = {},
) = FlowRow(
    modifier,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
    itemVerticalAlignment = Alignment.CenterVertically,
) {
    lines.forEach { LineBadge(it, mode, hollow = hollow) }
    rest()
}
