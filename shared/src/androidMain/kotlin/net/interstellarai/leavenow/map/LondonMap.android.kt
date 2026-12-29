package net.interstellarai.leavenow.map

import android.annotation.SuppressLint
import android.util.DisplayMetrics
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.serialization.json.JsonObject
import net.interstellarai.leavenow.location.Coordinates
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.FeatureCollection

/** MapLibre's, which draws the map data in the app's assets. */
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
    val densityDpi = LocalResources.current.displayMetrics.densityDpi
    var labels by remember(style) { mutableStateOf(emptySet<MarkerLabel>()) }
    LaunchedEffect(style, markers) {
        val shownStyle = style ?: return@LaunchedEffect
        val needed = markers.mapNotNull { it.label }.toSet()
        for (label in needed - labels) {
            // The map takes from the density how many pixels of the image are one of its own.
            shownStyle.addImage(label.imageId, drawLabel(label).asAndroidBitmap().apply { this.density = densityDpi })
        }
        shownStyle.show(MARKERS, markersGeoJson(markers))
        for (label in labels - needed) shownStyle.removeImage(label.imageId)
        labels = needed
    }
    LaunchedEffect(style, position) {
        style?.show(POSITION, positionGeoJson(position))
    }
    LaunchedEffect(style, lines) {
        style?.show(LINES, linesGeoJson(lines))
    }
    LaunchedEffect(style, markers, lines, position) {
        style?.show(NAMES, namesGeoJson(markers, lines, position))
    }
    val density = LocalDensity.current
    var movedByUser by remember(view, subject) { mutableStateOf(false) }
    MapTouches(map, onMove = { movedByUser = true })
    val labelled = markers.any { it.label != null }
    val named = markers.any { it.name != null }
    LaunchedEffect(map, subject, camera, labelled, named, coveredAbove, coveredBelow) {
        // Posted, so that the view has its size, which decides the zoom.
        view.post {
            val openMap = map
            if (openMap == null || movedByUser) return@post
            val edges = density.mapEdges(markers, coveredAbove, coveredBelow, view.width, view.height)
            openMap.moveCamera(
                with(edges) { CameraUpdateFactory.newLatLngBounds(camera.toBounds(), left, top, right, bottom) },
            )
        }
    }
    Box(modifier.semantics { contentDescription = description }) {
        AndroidView({ view }, Modifier.fillMaxSize())
        MapInformation(coveredBelow)
    }
}

private fun Style.show(source: String, features: JsonObject) {
    getSourceAs<GeoJsonSource>(source)?.setGeoJson(FeatureCollection.fromJson(features.toString()))
}

/** Transparent, and at this density one of its pixels is one of the map's own. */
private fun obstacleImage() =
    createBitmap(OBSTACLE_SIZE, OBSTACLE_SIZE).apply { density = DisplayMetrics.DENSITY_DEFAULT }

@Composable
private fun MapTouches(map: MapLibreMap?, onMove: () -> Unit) {
    val currentOnMove by rememberUpdatedState(onMove)
    DisposableEffect(map) {
        val moves = MapLibreMap.OnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) currentOnMove()
        }
        map?.addOnCameraMoveStartedListener(moves)
        onDispose { map?.removeOnCameraMoveStartedListener(moves) }
    }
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
fun View.keepDragsFromPage() = setOnTouchListener { view, event ->
    if (event.actionMasked == MotionEvent.ACTION_DOWN) view.parent?.requestDisallowInterceptTouchEvent(true)
    false
}

private fun MapCamera.toBounds() = LatLngBounds.Builder()
    .include(LatLng(southWest.latitude, southWest.longitude))
    .include(LatLng(northEast.latitude, northEast.longitude))
    .build()
