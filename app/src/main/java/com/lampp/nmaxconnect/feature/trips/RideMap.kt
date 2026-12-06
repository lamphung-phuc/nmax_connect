package com.lampp.nmaxconnect.feature.trips

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.map.MapStyle
import com.lampp.nmaxconnect.core.map.useLocalNames
import com.lampp.nmaxconnect.core.trips.RideMapSource
import com.lampp.nmaxconnect.core.trips.Trip
import com.lampp.nmaxconnect.feature.map.ui.map.applyMapLook
import com.lampp.nmaxconnect.feature.map.ui.theme.isMapDark
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * The ride's [path] on a map framed to fit (again whenever [clear] changes), start and end dotted. Still unless
 * [interactive] (a page scrolls over it); then drag and zoom move it, never rotate or tilt. [onSnapshot] gets the map as
 * an image each time it settles, fully drawn. A tinted spinner covers it until the first time it does.
 */
@Composable
fun RideMap(
    path: List<GeoPoint>,
    modifier: Modifier = Modifier,
    clear: MapClear = MapClear(),
    interactive: Boolean = false,
    onSnapshot: ((ImageBitmap) -> Unit)? = null,
) {
    val context = LocalContext.current
    val dark = isMapDark()
    val scheme = MaterialTheme.colorScheme
    val colors = listOf(scheme.primary, scheme.surfaceContainerLowest, scheme.tertiary, scheme.error).map { it.toArgb() }
    // TextureView mode, as Navigate's map: a SurfaceView would punch through the scrolling list.
    val mapView = remember {
        MapLibre.getInstance(context.applicationContext)
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)).apply { onCreate(null) }
    }
    DisposableEffect(mapView) { onDispose { mapView.onDestroy() } } // runs after MapViewLifecycle's stop below
    MapViewLifecycle(mapView)

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var drawn by remember { mutableStateOf(false) }
    LaunchedEffect(mapView, dark) {
        style = null
        drawn = false
        mapView.getMapAsync { m ->
            m.uiSettings.setAllGesturesEnabled(interactive)
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            m.uiSettings.isCompassEnabled = false
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isAttributionEnabled = false
            m.setStyle(Style.Builder().fromUri(MapStyle.url(false))) {
                applyMapLook(context, it, dark) // Navigate's look, day and night, painted over Liberty
                it.useLocalNames()
                it.addRideLayers(colors)
                map = m
                style = it
            }
        }
    }
    LaunchedEffect(style, path) {
        val s = style ?: return@LaunchedEffect
        val line = Feature.fromGeometry(LineString.fromLngLats(path.map { Point.fromLngLat(it.lng, it.lat) }))
        s.set(LINE_ID, line)
        s.set(CASING_ID, line)
        s.set(START_ID, Feature.fromGeometry(Point.fromLngLat(path.first().lng, path.first().lat)))
        s.set(END_ID, Feature.fromGeometry(Point.fromLngLat(path.last().lng, path.last().lat)))
    }
    LaunchedEffect(style, path, clear) {
        val m = map?.takeIf { style != null } ?: return@LaunchedEffect
        val bounds = LatLngBounds.Builder().includes(path.map { LatLng(it.lat, it.lng) }).build()
        val pad = (FIT_DP * context.resources.displayMetrics.density).toInt()
        val (w, h) = mapView.width to mapView.height
        val insets = intArrayOf(
            pad + (w * clear.left).toInt(),
            pad + (h * clear.top).toInt(),
            pad + (w * clear.right).toInt(),
            pad + (h * clear.bottom).toInt(),
        )
        m.getCameraForLatLngBounds(bounds, insets)?.let { m.moveCamera(CameraUpdateFactory.newCameraPosition(it)) }
    }
    val snapshot by rememberUpdatedState(onSnapshot)
    DisposableEffect(map, onSnapshot != null) {
        val m = map
        // Idle = camera still and every tile drawn, so the image has the whole map as the rider left it.
        val listener = MapView.OnDidBecomeIdleListener { m?.snapshot { bitmap -> snapshot?.invoke(bitmap.asImageBitmap()) } }
        if (m != null && onSnapshot != null) mapView.addOnDidBecomeIdleListener(listener)
        onDispose { mapView.removeOnDidBecomeIdleListener(listener) }
    }
    DisposableEffect(mapView) {
        // Idle before the style loads is an empty map: wait for one with the style's tiles.
        val listener = MapView.OnDidBecomeIdleListener { if (style != null) drawn = true }
        mapView.addOnDidBecomeIdleListener(listener)
        onDispose { mapView.removeOnDidBecomeIdleListener(listener) }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        AndroidView(factory = { mapView }, modifier = Modifier.matchParentSize())
        OsmAttribution(Modifier.align(Alignment.BottomStart))
        if (!drawn) {
            Box(Modifier.matchParentSize().background(scheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
    }
}

/** [colors]: line, casing, start, end. Bottom to top: casing, line, start dot, end dot. */
private fun Style.addRideLayers(colors: List<Int>) {
    listOf(CASING_ID, LINE_ID, START_ID, END_ID).forEach { addSource(GeoJsonSource(it)) }
    addLayer(line(CASING_ID, colors[1], LINE_WIDTH + 4f))
    addLayer(line(LINE_ID, colors[0], LINE_WIDTH))
    addLayer(dot(START_ID, colors[2], colors[1]))
    addLayer(dot(END_ID, colors[3], colors[1]))
}

private fun line(id: String, color: Int, width: Float) = LineLayer(id, id).withProperties(
    PropertyFactory.lineColor(color),
    PropertyFactory.lineWidth(width),
    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
)

private fun dot(id: String, color: Int, stroke: Int) = CircleLayer(id, id).withProperties(
    PropertyFactory.circleColor(color),
    PropertyFactory.circleRadius(6f),
    PropertyFactory.circleStrokeColor(stroke),
    PropertyFactory.circleStrokeWidth(2f),
)

private fun Style.set(id: String, feature: Feature) {
    getSourceAs<GeoJsonSource>(id)?.setGeoJson(FeatureCollection.fromFeature(feature))
}

private const val CASING_ID = "ride-casing"
private const val LINE_ID = "ride-line"
private const val START_ID = "ride-start"
private const val END_ID = "ride-end"
private const val LINE_WIDTH = 5f
private const val FIT_DP = 32

/**
 * The ride's map as a still picture, for lists and cards: the live map is drawn once, then its picture is kept and shown
 * instead. Nothing for a ride without a path. A tap anywhere calls [onClick], when given.
 */
@Composable
fun RideMapPreview(trip: Trip, maps: RideMapSource, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val dark = isMapDark()
    val scope = rememberCoroutineScope()
    var image by remember(trip.startMs, dark) { mutableStateOf<ImageBitmap?>(null) }
    var path by remember(trip.startMs, dark) { mutableStateOf<List<GeoPoint>?>(null) }
    LaunchedEffect(trip.startMs, trip.endMs, dark) {
        image = maps.mapImage(trip, dark)
        if (image == null) path = maps.path(trip)
    }
    if (image == null && path != null && path!!.size < 2) return // a ride from before tracks were kept
    var saving by remember(trip.startMs, dark) { mutableStateOf(false) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        val shown = image
        val live = path
        if (shown != null) {
            Image(shown, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            OsmAttribution(Modifier.align(Alignment.BottomStart))
        } else if (live != null) {
            RideMap(live, Modifier.matchParentSize(), onSnapshot = { shot ->
                if (!saving) {
                    saving = true
                    // Kept: the picture replaces the live map. A ride still going on keeps the live map.
                    scope.launch { if (maps.saveMapImage(trip, dark, shot)) image = shot else saving = false }
                }
            })
        }
        // Over the map, which would take the touch.
        if (onClick != null) Box(Modifier.matchParentSize().clickable(onClick = onClick))
    }
}

/** Forwards the host lifecycle to the MapView; the caller destroys it. */
@Composable
private fun MapViewLifecycle(mapView: MapView) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
        }
    }
}

/** OpenStreetMap and OpenMapTiles require visible credit on the map. */
@Composable
private fun OsmAttribution(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.map_osm_attribution),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)).padding(horizontal = 4.dp),
    )
}
