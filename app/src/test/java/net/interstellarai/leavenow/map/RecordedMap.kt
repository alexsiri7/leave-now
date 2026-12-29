package net.interstellarai.leavenow.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.RectF
import android.os.Bundle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import net.interstellarai.leavenow.location.Coordinates
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdate
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMap.OnCameraMoveStartedListener
import org.maplibre.android.maps.MapLibreMap.OnMapClickListener
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.OnMapReadyCallback
import org.maplibre.android.maps.Projection
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.Source
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowViewGroup
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

/** To instrument, for the shadows below to stand in for MapLibre, whose native code loads only on Android. */
const val MAPLIBRE = "org.maplibre.android"

/** Gives a Robolectric test the recorded map in place of MapLibre's. */
@Config(
    instrumentedPackages = [MAPLIBRE],
    shadows = [
        RecordedMapView::class, RecordedMap::class, RecordedProjection::class, RecordedStyle::class,
        RecordedSource::class,
    ],
)
abstract class WithRecordedMap

/** What the app has given MapLibre to draw in this view. Nothing is drawn. */
val MapView.recorded: RecordedMap get() = Shadow.extract(Shadow.extract<RecordedMapView>(this).map)

@Implements(MapView::class)
class RecordedMapView : ShadowViewGroup() {
    @RealObject
    private lateinit var view: MapView

    val map: MapLibreMap by lazy {
        Shadow.newInstanceOf(MapLibreMap::class.java).also { Shadow.extract<RecordedMap>(it).showIn(view, it) }
    }

    @Implementation
    fun initialize(context: Context, options: MapLibreMapOptions) = Unit

    @Implementation
    fun onCreate(state: Bundle?) = Unit

    @Implementation
    fun onStart() = Unit

    @Implementation
    fun onResume() = Unit

    @Implementation
    fun onPause() = Unit

    @Implementation
    fun onStop() = Unit

    @Implementation
    fun onDestroy() = Unit

    @Implementation
    fun getMapAsync(callback: OnMapReadyCallback) = callback.onMapReady(map)
}

/** Places everything as MapLibre does: Web Mercator, with a world of 512 dp at zoom 0. */
@Implements(MapLibreMap::class)
class RecordedMap {
    private lateinit var view: MapView
    private lateinit var map: MapLibreMap
    private val style: Style = Shadow.newInstanceOf(Style::class.java)
    private val moveListeners = mutableListOf<OnCameraMoveStartedListener>()
    private val clickListeners = mutableListOf<OnMapClickListener>()

    var styleJson: String? = null
        private set
    private var camera: CameraPosition? = null

    fun showIn(view: MapView, map: MapLibreMap) {
        this.view = view
        this.map = map
    }

    /** Empty until the app has set the source of this [id]. */
    fun features(id: String): List<Feature> = Shadow.extract<RecordedStyle>(style).features(id)

    /** In pixels of the view. Null until the app has moved the camera. */
    fun onScreen(place: Coordinates): PointF? {
        val (target, zoom) = camera?.run { target!! to zoom } ?: return null
        val world = worldPixels(zoom)
        return PointF(
            (view.width / 2 + (mercatorX(place.longitude) - mercatorX(target.longitude)) * world).toFloat(),
            (view.height / 2 + (mercatorY(place.latitude) - mercatorY(target.latitude)) * world).toFloat(),
        )
    }

    private fun worldPixels(zoom: Double) = 512 * view.resources.displayMetrics.density * 2.0.pow(zoom)

    fun tap(place: Coordinates) =
        clickListeners.toList().forEach { it.onMapClick(LatLng(place.latitude, place.longitude)) }

    fun moveByHand() =
        moveListeners.toList().forEach { it.onCameraMoveStarted(OnCameraMoveStartedListener.REASON_API_GESTURE) }

    @Implementation
    fun setStyle(builder: Style.Builder, callback: Style.OnStyleLoaded?) {
        styleJson = builder.json
        Shadow.extract<RecordedStyle>(style).declare(builder.json)
        callback?.onStyleLoaded(style)
    }

    @Implementation
    fun addOnCameraMoveStartedListener(listener: OnCameraMoveStartedListener) {
        moveListeners += listener
    }

    @Implementation
    fun removeOnCameraMoveStartedListener(listener: OnCameraMoveStartedListener) {
        moveListeners -= listener
    }

    @Implementation
    fun addOnMapClickListener(listener: OnMapClickListener) {
        clickListeners += listener
    }

    @Implementation
    fun removeOnMapClickListener(listener: OnMapClickListener) {
        clickListeners -= listener
    }

    @Implementation
    fun moveCamera(update: CameraUpdate) {
        camera = update.getCameraPosition(map)
    }

    /** [padding] is from the left, the top, the right and the bottom. */
    @Implementation
    fun getCameraForLatLngBounds(bounds: LatLngBounds, padding: IntArray): CameraPosition {
        val (left, top, right, bottom) = padding.toList()
        val west = mercatorX(bounds.longitudeWest)
        val east = mercatorX(bounds.longitudeEast)
        val north = mercatorY(bounds.latitudeNorth)
        val south = mercatorY(bounds.latitudeSouth)
        val fitting = min((view.width - left - right) / (east - west), (view.height - top - bottom) / (south - north))
        val zoom = log2(fitting / worldPixels(zoom = 0.0)).coerceIn(LOWEST_ZOOM, HIGHEST_ZOOM)
        val world = worldPixels(zoom)
        val x = (west + east) / 2 + (right - left) / 2 / world
        val y = (north + south) / 2 + (bottom - top) / 2 / world
        return CameraPosition.Builder().target(LatLng(latitudeOf(y), x * 360 - 180)).zoom(zoom).build()
    }

    @Implementation
    fun getProjection(): Projection =
        Shadow.newInstanceOf(Projection::class.java).also { Shadow.extract<RecordedProjection>(it).map = this }

    @Implementation
    fun queryRenderedFeatures(at: PointF, vararg layers: String): List<Feature> =
        queryRenderedFeatures(RectF(at.x - 1, at.y - 1, at.x + 1, at.y + 1), *layers)

    /** Of the markers only, each as if it were a point. */
    @Implementation
    fun queryRenderedFeatures(area: RectF, vararg layers: String): List<Feature> = features(MARKERS).filter {
        val marker = it.geometry() as Point
        val at = onScreen(Coordinates(marker.latitude(), marker.longitude()))!!
        area.contains(at.x, at.y)
    }
}

private fun mercatorX(longitude: Double) = (longitude + 180) / 360

private fun mercatorY(latitude: Double): Double {
    val radians = Math.toRadians(latitude)
    return (1 - ln(tan(radians) + 1 / cos(radians)) / PI) / 2
}

private fun latitudeOf(mercatorY: Double) = Math.toDegrees(atan(sinh(PI * (1 - 2 * mercatorY))))

@Implements(Projection::class)
class RecordedProjection {
    lateinit var map: RecordedMap

    @Implementation
    fun toScreenLocation(place: LatLng): PointF = map.onScreen(Coordinates(place.latitude, place.longitude))!!
}

@Implements(Style::class)
class RecordedStyle {
    private val sources = mutableMapOf<String, GeoJsonSource>()
    private var declared = emptySet<String>()

    /** Takes over the sources of this style, without what was in those of an earlier one. */
    fun declare(styleJson: String) {
        declared = Json.parseToJsonElement(styleJson).jsonObject.getValue("sources").jsonObject.keys
        sources.clear()
    }

    fun features(id: String): List<Feature> =
        sources[id]?.let { Shadow.extract<RecordedSource>(it).content?.features() }.orEmpty()

    @Implementation
    fun getSource(id: String): Source? =
        if (id in declared) sources.getOrPut(id) { Shadow.newInstanceOf(GeoJsonSource::class.java) } else null

    @Implementation
    fun getSourceAs(id: String): Source? = getSource(id)

    @Implementation
    fun addImage(name: String, image: Bitmap) = Unit

    @Implementation
    fun removeImage(name: String) = Unit
}

@Implements(GeoJsonSource::class)
class RecordedSource {
    var content: FeatureCollection? = null
        private set

    @Implementation
    fun setGeoJson(features: FeatureCollection) {
        content = features
    }
}
