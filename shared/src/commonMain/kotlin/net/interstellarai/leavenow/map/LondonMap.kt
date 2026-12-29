package net.interstellarai.leavenow.map

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import net.interstellarai.leavenow.location.Coordinates

/**
 * A map of London out of the app itself. It opens with [camera] clear of the lowest [coveredBelow] and the highest
 * [coveredAbove], which something else lies over, and follows it until the user moves the map. [description] is what a
 * screen reader says for it. A new [subject] is shown even after the user has moved the map. One that [scrollsWithPage]
 * is drawn like the views around it, which is slower on Android: MapLibre's usual surface is a layer of its own, which
 * neither moves with a page nor takes a shape.
 */
@Composable
expect fun LondonMap(
    camera: MapCamera,
    markers: List<MapMarker>,
    lines: List<MapLine>,
    position: Coordinates?,
    description: String,
    coveredAbove: Dp,
    coveredBelow: Dp,
    modifier: Modifier = Modifier,
    subject: Any? = null,
    scrollsWithPage: Boolean = false,
)
