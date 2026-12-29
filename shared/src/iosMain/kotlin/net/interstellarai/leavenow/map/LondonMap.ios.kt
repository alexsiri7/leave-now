package net.interstellarai.leavenow.map

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import net.interstellarai.leavenow.location.Coordinates
import org.jetbrains.skia.Image
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.UIImage

val LocalMaps = staticCompositionLocalOf<IphoneMaps> { error("No maps") }

/** MapLibre's, which draws the map data in the app. */
@OptIn(ExperimentalForeignApi::class)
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
) {
    val maps = LocalMaps.current
    val shown = remember { ShownMap(maps) }
    val map = shown.map
    val density = LocalDensity.current
    val colours = if (isSystemInDarkTheme()) darkMap else lightMap
    LaunchedEffect(colours) { map.showStyle(mapStyle(colours)) }

    // Each new style starts without what was in the one before.
    val style = shown.loadedStyles
    val drawLabel = markerLabelDrawing()
    var labels by remember(style) { mutableStateOf(emptySet<MarkerLabel>()) }
    LaunchedEffect(style) {
        if (style > 0) map.addImage(ImageBitmap(OBSTACLE_SIZE, OBSTACLE_SIZE).toUIImage(scale = 1.0), OBSTACLE)
    }
    LaunchedEffect(style, markers) {
        if (style == 0) return@LaunchedEffect
        val needed = markers.mapNotNull { it.label }.toSet()
        for (label in needed - labels) {
            map.addImage(drawLabel(label).toUIImage(density.density.toDouble()), label.imageId)
        }
        map.fillSource(MARKERS, markersGeoJson(markers).toString())
        for (label in labels - needed) map.removeImage(label.imageId)
        labels = needed
    }
    LaunchedEffect(style, position) {
        if (style > 0) map.fillSource(POSITION, positionGeoJson(position).toString())
    }
    LaunchedEffect(style, lines) { if (style > 0) map.fillSource(LINES, linesGeoJson(lines).toString()) }
    LaunchedEffect(style, markers, lines, position) {
        if (style > 0) map.fillSource(NAMES, namesGeoJson(markers, lines, position).toString())
    }

    var size by remember { mutableStateOf(IntSize.Zero) }
    val labelled = markers.any { it.label != null }
    val named = markers.any { it.name != null }
    LaunchedEffect(subject) { shown.isMovedByUser = false }
    LaunchedEffect(subject, camera, labelled, named, coveredAbove, coveredBelow, size) {
        if (shown.isMovedByUser || size == IntSize.Zero) return@LaunchedEffect
        val edges = density.mapEdges(markers, coveredAbove, coveredBelow, size.width, size.height)
        fun points(pixels: Int) = (pixels / density.density).toDouble()
        with(edges) { map.showArea(camera, points(left), points(top), points(right), points(bottom)) }
    }
    Box(modifier.fillMaxSize().onSizeChanged { size = it }.semantics { contentDescription = description }) {
        UIKitView(
            factory = { map.view },
            modifier = Modifier.fillMaxSize(),
            // A drag that starts on the map moves the map, and not a page around it.
            properties = UIKitInteropProperties(interactionMode = UIKitInteropInteractionMode.NonCooperative),
        )
        MapInformation(coveredBelow)
    }
}

private class ShownMap(maps: IphoneMaps) : IphoneMapListener {
    var loadedStyles by mutableIntStateOf(0)
        private set
    var isMovedByUser = false

    val map = maps.make(this, LOWEST_ZOOM, HIGHEST_ZOOM)

    override fun styleLoaded() {
        loadedStyles++
    }

    override fun movedByUser() {
        isMovedByUser = true
    }
}

/** [scale] is how many of its pixels are one point. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ImageBitmap.toUIImage(scale: Double): UIImage {
    val png = checkNotNull(Image.makeFromBitmap(asSkiaBitmap()).encodeToData()).bytes
    val data = png.usePinned { NSData.create(bytes = it.addressOf(0), length = png.size.toULong()) }
    return UIImage(data = data, scale = scale)
}
