package net.interstellarai.leavenow.map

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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import net.interstellarai.leavenow.R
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
 * A map of London out of the app itself. It opens with [camera] clear of the lowest [coveredBelow], which something else
 * lies over. [description] is what a screen reader says for it.
 */
@Composable
fun LondonMap(
    camera: MapCamera,
    markers: List<MapMarker>,
    lines: List<MapLine>,
    description: String,
    coveredBelow: Dp,
    modifier: Modifier = Modifier,
) {
    val colours = if (isSystemInDarkTheme()) darkMap else lightMap
    val view = rememberMapView(colours.ground)
    val map by produceState<MapLibreMap?>(null, view) { view.getMapAsync { value = it } }
    var style by remember { mutableStateOf<Style?>(null) }
    LaunchedEffect(map, colours) {
        style = null
        map?.setStyle(Style.Builder().fromJson(mapStyle(colours))) { style = it }
    }
    LaunchedEffect(style, markers) {
        style?.getSourceAs<GeoJsonSource>(MARKERS)?.setGeoJson(markersGeoJson(markers))
    }
    LaunchedEffect(style, lines) {
        style?.getSourceAs<GeoJsonSource>(LINES)?.setGeoJson(linesGeoJson(lines))
    }
    val density = LocalDensity.current
    LaunchedEffect(map, camera) {
        val (edge, right, bottom) = with(density) {
            listOf(markerRoom, informationMargin + mapButtonSize + markerRoom, coveredBelow + markerRoom).map { it.roundToPx() }
        }
        // Posted, so that the view has its size, which decides the zoom.
        view.post {
            map?.moveCamera(CameraUpdateFactory.newLatLngBounds(camera.toBounds(), edge, edge, right, bottom))
        }
    }
    Box(modifier.semantics { contentDescription = description }) {
        AndroidView({ view }, Modifier.fillMaxSize())
        MapInformation(Modifier.align(Alignment.TopEnd).padding(informationMargin))
    }
}

/** More than a marker reaches from its place. */
private val markerRoom = 12.dp
private val informationMargin = 12.dp

@Composable
private fun rememberMapView(loadColour: Color): MapView {
    val context = LocalContext.current
    val view = remember {
        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .attributionEnabled(false)
            .logoEnabled(false)
            .compassEnabled(false)
            .rotateGesturesEnabled(false)
            .tiltGesturesEnabled(false)
            .minZoomPreference(7.0)
            .maxZoomPreference(18.0)
            .foregroundLoadColor(loadColour.toArgb())
        MapView(context, options).apply {
            onCreate(null)
            // Its own description is about MapLibre.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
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
