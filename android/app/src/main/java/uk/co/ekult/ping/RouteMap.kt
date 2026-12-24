package uk.co.ekult.ping

import android.annotation.SuppressLint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point as GeoPoint

// OpenStreetMap data, no key. Its server sees which area is looked at, not whose route it is.
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val CLOSE_ZOOM = 15.0
private const val BLUE = "#0050EF"

@SuppressLint("ClickableViewAccessibility") // the listener only claims the gesture
@Composable
fun RouteMap(day: Day?, focus: Point?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val view = remember {
        MapLibre.getInstance(context)
        // Texture mode: a surface would not fade and slide with the page.
        val options = MapLibreMapOptions.createFromAttributes(context).textureMode(true)
        MapView(context, options).apply {
            onCreate(null)
            // Moving the map sideways is not a swipe to the next page.
            setOnTouchListener { v, _ ->
                v.parent.requestDisallowInterceptTouchEvent(true)
                false
            }
        }
    }
    var ready by remember { mutableStateOf<Pair<MapLibreMap, Style>?>(null) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, view) {
        var started = false
        var resumed = false
        fun pause() {
            if (resumed) view.onPause()
            resumed = false
        }
        fun stop() {
            pause()
            if (started) view.onStop()
            started = false
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { view.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> { view.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> pause()
                Lifecycle.Event.ON_STOP -> stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        view.getMapAsync { map ->
            map.setStyle(STYLE_URL) { style ->
                addLayers(style)
                ready = map to style
            }
        }
        onDispose {
            lifecycle.removeObserver(observer)
            ready = null
            stop()
            view.onDestroy()
        }
    }

    LaunchedEffect(ready, day) {
        val (map, style) = ready ?: return@LaunchedEffect
        show(map, style, day)
    }
    LaunchedEffect(ready, focus) {
        val (map, _) = ready ?: return@LaunchedEffect
        focus?.let { map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.lat, it.lon), CLOSE_ZOOM + 1)) }
    }
    AndroidView({ view }, modifier)
}

private fun addLayers(style: Style) {
    listOf("route", "stops", "end").forEach { style.addSource(GeoJsonSource(it)) }
    style.addLayer(LineLayer("route", "route").withProperties(lineColor(BLUE), lineWidth(4f)))
    style.addLayer(
        CircleLayer("end", "end").withProperties(
            circleColor("#E51400"), circleRadius(8f), circleStrokeColor("#FFFFFF"), circleStrokeWidth(3f),
        ),
    )
    style.addLayer(
        CircleLayer("stops", "stops").withProperties(
            circleColor(BLUE), circleRadius(14f), circleStrokeColor("#FFFFFF"), circleStrokeWidth(2f),
        ),
    )
    style.addLayer(
        SymbolLayer("stop-numbers", "stops").withProperties(
            textField(get("number")), textFont(arrayOf("Noto Sans Regular")), textSize(16f),
            textColor("#FFFFFF"), textAllowOverlap(true),
        ),
    )
}

private fun show(map: MapLibreMap, style: Style, day: Day?) {
    val route = day?.route.orEmpty()
    val stops = day?.moments.orEmpty().filterIsInstance<Moment.Stop>()
    style.getSourceAs<GeoJsonSource>("route")?.setGeoJson(
        FeatureCollection.fromFeatures(
            if (route.size < 2) emptyList() else listOf(Feature.fromGeometry(LineString.fromLngLats(route.map { it.geo() }))),
        ),
    )
    style.getSourceAs<GeoJsonSource>("stops")?.setGeoJson(
        FeatureCollection.fromFeatures(
            stops.mapIndexed { i, stop ->
                Feature.fromGeometry(stop.center.geo()).apply { addStringProperty("number", "${i + 1}") }
            },
        ),
    )
    // The last position of the day; under the stop's number when the phone is still there.
    style.getSourceAs<GeoJsonSource>("end")?.setGeoJson(
        FeatureCollection.fromFeatures(listOfNotNull(route.lastOrNull()).map { Feature.fromGeometry(it.geo()) }),
    )
    val first = route.firstOrNull() ?: return
    if (route.all { metres(first, it) < 300 }) {
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(first.lat, first.lon), CLOSE_ZOOM))
    } else {
        val bounds = LatLngBounds.Builder().apply { route.forEach { include(LatLng(it.lat, it.lon)) } }.build()
        map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds, 100))
    }
}

private fun Point.geo(): GeoPoint = GeoPoint.fromLngLat(lon, lat)
