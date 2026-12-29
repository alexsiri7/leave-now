package net.interstellarai.leavenow.map

import android.annotation.SuppressLint
import android.graphics.PointF
import android.graphics.RectF
import android.util.DisplayMetrics
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import net.interstellarai.leavenow.R
import net.interstellarai.leavenow.location.Coordinates
import net.interstellarai.leavenow.ui.RoundMapButton
import net.interstellarai.leavenow.ui.mapButtonSize
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * A map of London out of the app itself. It opens with [camera] clear of the lowest [coveredBelow] and the highest
 * [coveredAbove], which something else lies over, and follows it until the user moves the map. When the map cannot show
 * all of [camera], it takes [closerCamera] instead. [description] is what a screen reader says for it. [onChoose] gets
 * the index of the marker that was tapped. A new [subject] is shown even after the user has moved the map. One that
 * [scrollsWithPage] is drawn like the views around it, which is slower: MapLibre's usual surface is a layer of its own,
 * which neither moves with a page nor takes a shape.
 */
@Composable
internal fun LondonMap(
    camera: MapCamera,
    markers: List<MapMarker>,
    lines: List<MapLine>,
    position: Coordinates?,
    description: String,
    coveredAbove: Dp,
    coveredBelow: Dp,
    onChoose: (index: Int) -> Unit,
    modifier: Modifier = Modifier,
    closerCamera: MapCamera = camera,
    subject: Any? = null,
    scrollsWithPage: Boolean = false,
) {
    // MapLibre's native code runs on Android only, so previews and JVM tests get the room for the map and no map.
    if (LocalInspectionMode.current) {
        Box(modifier.fillMaxSize().semantics { contentDescription = description })
        return
    }
    val colours = if (isSystemInDarkTheme()) darkMap else lightMap
    val view = rememberMapView(colours.ground, scrollsWithPage)
    val map by produceState<MapLibreMap?>(null, view) { view.getMapAsync { value = it } }
    var style by remember { mutableStateOf<Style?>(null) }
    LaunchedEffect(map, colours) {
        style = null
        val builder = Style.Builder().fromJson(mapStyle(colours)).withImage(OBSTACLE, obstacleImage())
        map?.setStyle(builder) { style = it }
    }
    val drawLabel = markerLabelDrawing()
    var labels by remember(style) { mutableStateOf(emptySet<MarkerLabel>()) }
    LaunchedEffect(style, markers) {
        val shownStyle = style ?: return@LaunchedEffect
        val needed = markers.mapNotNull { it.label }.toSet()
        for (label in needed - labels) shownStyle.addImage(label.imageId, drawLabel(label))
        shownStyle.getSourceAs<GeoJsonSource>(MARKERS)?.setGeoJson(markersGeoJson(markers))
        for (label in labels - needed) shownStyle.removeImage(label.imageId)
        labels = needed
    }
    LaunchedEffect(style, position) {
        style?.getSourceAs<GeoJsonSource>(POSITION)?.setGeoJson(positionGeoJson(position))
    }
    LaunchedEffect(style, lines) {
        style?.getSourceAs<GeoJsonSource>(LINES)?.setGeoJson(linesGeoJson(lines))
    }
    LaunchedEffect(style, markers, lines, position) {
        style?.getSourceAs<GeoJsonSource>(NAMES)?.setGeoJson(namesGeoJson(markers, lines, position))
    }
    val density = LocalDensity.current
    var movedByUser by remember(view, subject) { mutableStateOf(false) }
    MapTouches(map, onMove = { movedByUser = true }, onChoose)
    val labelled = markers.any { it.label != null }
    val named = markers.any { it.name != null }
    LaunchedEffect(map, subject, camera, closerCamera, labelled, named, coveredAbove, coveredBelow) {
        // Posted, so that the view has its size, which decides the zoom.
        view.post {
            val openMap = map
            if (openMap == null || movedByUser) return@post
            with(density) {
                val besideButton = informationMargin + mapButtonSize + markerRoom
                val besideLabels = maxOf(labelRoomBeside.toDp(), besideButton)
                val (left, right) = fitted(
                    (if (labelled) besideLabels else markerRoom).toPx(),
                    (if (labelled) besideLabels else besideButton).toPx(),
                    view.width,
                )
                val aboveMarkers = if (labelled) labelRoomAbove.toDp() + markerRoom else markerRoom
                val (top, bottom) = fitted(
                    (coveredAbove + aboveMarkers + if (named) nameRoomAbove else 0.dp).toPx(),
                    (coveredBelow + markerRoom + if (named) nameRoomBelow else 0.dp).toPx(),
                    view.height,
                )
                fun around(area: MapCamera) =
                    CameraUpdateFactory.newLatLngBounds(area.toBounds(), left, top, right, bottom)
                val whole = around(camera)
                // MapLibre stops at the lowest zoom, also for what would need a lower one.
                val zoom = whole.getCameraPosition(openMap)?.zoom ?: return@post
                openMap.moveCamera(if (zoom > LOWEST_ZOOM) whole else around(closerCamera))
            }
        }
    }
    Box(modifier.semantics { contentDescription = description }) {
        AndroidView({ view }, Modifier.fillMaxSize())
        MapInformation(Modifier.align(Alignment.BottomEnd).padding(bottom = coveredBelow).padding(informationMargin))
    }
}

/** The map data in the app has nothing for lower zooms. */
internal const val LOWEST_ZOOM = 7.0
internal const val HIGHEST_ZOOM = 18.0

/** More than a marker reaches from its place. */
private val markerRoom = 12.dp
private val informationMargin = 12.dp

/** For a label over a marker at the edge. They grow with the text in it. */
private val labelRoomAbove = 44.sp
private val labelRoomBeside = 72.sp

/** For a name over or under a marker at the edge. The map's text does not grow with the system's. */
private val nameRoomAbove = 20.dp
private val nameRoomBelow = 16.dp

/** Transparent, and at this density one of its pixels is one of the map's own. */
private fun obstacleImage() =
    createBitmap(OBSTACLE_SIZE, OBSTACLE_SIZE).apply { density = DisplayMetrics.DENSITY_DEFAULT }

/** Makes the room at both ends smaller where it would take more than half of [length], as on a phone on its side. */
private fun fitted(start: Float, end: Float, length: Int): Pair<Int, Int> {
    val scale = minOf(1f, length / 2 / (start + end))
    return (start * scale).toInt() to (end * scale).toInt()
}

/** How far from a marker a tap still counts as one on it. */
private val tapReach = 24.dp

@Composable
private fun MapTouches(map: MapLibreMap?, onMove: () -> Unit, onChoose: (index: Int) -> Unit) {
    val currentOnMove by rememberUpdatedState(onMove)
    val currentOnChoose by rememberUpdatedState(onChoose)
    val reach = with(LocalDensity.current) { tapReach.toPx() }
    DisposableEffect(map, reach) {
        val moves = MapLibreMap.OnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) currentOnMove()
        }
        val clicks = MapLibreMap.OnMapClickListener { at ->
            val index = map?.markerAt(map.projection.toScreenLocation(at), reach)
            index?.let(currentOnChoose)
            index != null
        }
        map?.addOnCameraMoveStartedListener(moves)
        map?.addOnMapClickListener(clicks)
        onDispose {
            map?.removeOnCameraMoveStartedListener(moves)
            map?.removeOnMapClickListener(clicks)
        }
    }
}

/** What is right under the finger goes before what is only near it. */
private fun MapLibreMap.markerAt(at: PointF, reach: Float): Int? {
    val near = RectF(at.x - reach, at.y - reach, at.x + reach, at.y + reach)
    val marker = queryRenderedFeatures(at, LABEL_LAYER, MARKER_LAYER).firstOrNull()
        ?: queryRenderedFeatures(near, LABEL_LAYER, MARKER_LAYER).firstOrNull()
    return marker?.getNumberProperty(INDEX)?.toInt()
}

@Composable
private fun rememberMapView(loadColour: Color, scrollsWithPage: Boolean): MapView {
    val context = LocalContext.current
    val view = remember {
        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .attributionEnabled(false)
            .logoEnabled(false)
            .compassEnabled(false)
            .rotateGesturesEnabled(false)
            .tiltGesturesEnabled(false)
            .minZoomPreference(LOWEST_ZOOM)
            .maxZoomPreference(HIGHEST_ZOOM)
            .foregroundLoadColor(loadColour.toArgb())
            .textureMode(scrollsWithPage)
        MapView(context, options).apply {
            onCreate(null)
            // Its own description is about MapLibre.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            if (scrollsWithPage) keepDragsFromPage()
        }
    }
    DisposableEffect(view) { onDispose(view::onDestroy) }
    LifecycleStartEffect(view) {
        view.onStart()
        onStopOrDispose { view.onStop() }
    }
    LifecycleResumeEffect(view) {
        view.onResume()
        onPauseOrDispose { view.onPause() }
    }
    return view
}

/** A drag that starts on this view moves what is in it. Otherwise the page around it would scroll instead. */
@SuppressLint("ClickableViewAccessibility") // Only passes the touches on.
internal fun View.keepDragsFromPage() = setOnTouchListener { view, event ->
    if (event.actionMasked == MotionEvent.ACTION_DOWN) view.parent?.requestDisallowInterceptTouchEvent(true)
    false
}

private fun MapCamera.toBounds() = LatLngBounds.Builder()
    .include(LatLng(southWest.latitude, southWest.longitude))
    .include(LatLng(northEast.latitude, northEast.longitude))
    .build()

@Composable
private fun MapInformation(modifier: Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    RoundMapButton(painterResource(R.drawable.ic_information), stringResource(R.string.map_information), { open = true }, modifier)
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.map_information)) },
            text = {
                val credit = stringResource(R.string.map_credit)
                Text(
                    buildAnnotatedString {
                        withLink(LinkAnnotation.Url("https://www.openstreetmap.org/copyright")) { append(credit) }
                    },
                )
            },
            confirmButton = { TextButton({ open = false }) { Text(stringResource(R.string.close)) } },
        )
    }
}
