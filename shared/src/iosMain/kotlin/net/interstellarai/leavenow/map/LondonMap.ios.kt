package net.interstellarai.leavenow.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import net.interstellarai.leavenow.location.Coordinates

/** Only the room for the map, until the iPhone app has one. */
@Composable
actual fun LondonMap(
    camera: MapCamera,
    markers: List<MapMarker>,
    lines: List<MapLine>,
    position: Coordinates?,
    description: String,
    coveredAbove: Dp,
    coveredBelow: Dp,
    modifier: Modifier,
    subject: Any?,
    scrollsWithPage: Boolean,
) = Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant).semantics { contentDescription = description })
