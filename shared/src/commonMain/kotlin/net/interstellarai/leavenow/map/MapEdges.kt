package net.interstellarai.leavenow.map

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.interstellarai.leavenow.ui.mapButtonSize

/** The map data in the app has nothing for lower zooms. */
const val LOWEST_ZOOM = 7.0
const val HIGHEST_ZOOM = 18.0

/** More than a marker reaches from its place. */
private val markerRoom = 12.dp
internal val informationMargin = 12.dp

/** For a label over a marker at the edge. They grow with the text in it. */
private val labelRoomAbove = 44.sp
private val labelRoomBeside = 72.sp

/** For a name over or under a marker at the edge. The map's text does not grow with the system's. */
private val nameRoomAbove = 20.dp
private val nameRoomBelow = 16.dp

/** The parts at the edges of a map, in pixels, that its places must stay out of when it opens. */
class MapEdges(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** What the edges depend on in the markers of a map. */
data class ShownWithMarkers(val hasLabels: Boolean, val hasNames: Boolean)

fun List<MapMarker>.shownWith() = ShownWithMarkers(hasLabels = any { it.label != null }, hasNames = any { it.name != null })

/** For a map of this [width] and [height] in pixels. */
fun Density.mapEdges(
    markers: ShownWithMarkers,
    coveredAbove: Dp,
    coveredBelow: Dp,
    width: Int,
    height: Int,
): MapEdges {
    val (labelled, named) = markers
    val besideButton = informationMargin + mapButtonSize + markerRoom
    val besideLabels = maxOf(labelRoomBeside.toDp(), besideButton)
    val (left, right) = fitted(
        (if (labelled) besideLabels else markerRoom).toPx(),
        (if (labelled) besideLabels else besideButton).toPx(),
        width,
    )
    val aboveMarkers = if (labelled) labelRoomAbove.toDp() + markerRoom else markerRoom
    val (top, bottom) = fitted(
        (coveredAbove + aboveMarkers + if (named) nameRoomAbove else 0.dp).toPx(),
        (coveredBelow + markerRoom + if (named) nameRoomBelow else 0.dp).toPx(),
        height,
    )
    return MapEdges(left, top, right, bottom)
}

/** Makes the room at both ends smaller where it would take more than two thirds of [length], as on a phone on its side. */
private fun fitted(start: Float, end: Float, length: Int): Pair<Int, Int> {
    val scale = minOf(1f, length * 2 / 3 / (start + end))
    return (start * scale).toInt() to (end * scale).toInt()
}
