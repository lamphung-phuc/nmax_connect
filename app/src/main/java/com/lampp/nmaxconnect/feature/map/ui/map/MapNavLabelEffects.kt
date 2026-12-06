package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.lampp.nmaxconnect.feature.map.core.data.TrafficControl
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

@Composable
@NonRestartableComposable // reads stay in MapCanvas's recompose scope, as before the move
internal fun MapCanvasState.NavLabelEffects(
    navLabelExclude: List<String>,
    trafficControls: List<TrafficControl>,
    navUpcomingRoads: List<String>,
    onNavRoadLatin: (Map<String, String>) -> Unit,
    navMode: Boolean,
    routePolyline: List<LatLng>,
    routeCum: DoubleArray,
    context: Context,
    mapView: MapView,
    navBarTopHolder: State<Float>,
) {
    // CROSS-STREET-ONLY nav labels (user 2026-07-16: "only show roads we are on or that we
    // directly cross"). Once per 400 m quantum of progress (the loop ticks every 2 s), take the loaded
    // transportation_name features, keep the streets that CROSS or T into the route within a window
    // of 200 m behind to 2,200 m past the quantum, and upload one callout point per street. This is what kills both the parallel-street callouts AND the "ghosts": the
    // include set only changes as the drive progresses, so symbols stop churning through
    // MapLibre's placement fade. The query runs at most once per tick on the main thread (cheap,
    // loaded tiles only); the geometry math runs off it. An empty QUERY (tiles not loaded yet)
    // leaves the previous filter alone; an empty CROSSER set legitimately hides the tier.
    val labelExcludeHolder = rememberUpdatedState(navLabelExclude)
    val navFurniture = remember(trafficControls) { trafficControls.map { it.loc } }
    val navFurnitureHolder = rememberUpdatedState(navFurniture)
    val upcomingRoadsHolder = rememberUpdatedState(navUpcomingRoads)
    val navRoadLatinHolder = rememberUpdatedState(onNavRoadLatin)
    LaunchedEffect(navMode, routePolyline, styleRef) {
        val style = styleRef ?: return@LaunchedEffect
        if (!navMode || routePolyline.size < 2) return@LaunchedEffect
        resetNavLabelsForLine(style)
        var lastApplied: List<String>? = null
        // QUANTIZED (2026-07-16, the "camera dropping frames since the bubbles" report): the
        // first cut ran the query every 4 s and re-filtered whenever the sliding window moved a
        // name in or out - querySourceFeatures materializes every loaded road-name feature on
        // the MAIN thread, and each setFilter re-runs symbol placement, so the pass itself was
        // a periodic frame hitch. Now the window snaps to 400 m quanta of progress: the whole
        // pass (query + geometry + setFilter) runs only when the drive crosses into a new
        // quantum or the upcoming turn targets change - once per ~400 m instead of 15x/minute -
        // and the query carries a class filter so far fewer features are materialized at all.
        var lastQuantum = Long.MIN_VALUE
        var lastUpcoming: List<String>? = null
        // Accumulate local-name -> basemap Latin name across the whole drive (issue #184). Grows as
        // tiles for upcoming roads load; emitted to the VM (voice + banner) only when it gains entries.
        val latinAcc = HashMap<String, String>()
        val classFilter = Expression.match(
            Expression.get("class"), Expression.literal(false),
            *(NAV_LABEL_MAJOR_CLASSES + NAV_LABEL_SLOW_CLASSES).map { Expression.stop(it, true) }.toTypedArray(),
        )
        // While the romanized-name dict is still GROWING (an area's higher-zoom tiles loading in), we
        // re-query every 2 s tick; once it settles (STALE_TICKS with no new name) we stop until the
        // next quantum. This resolves a local road's real name within a couple seconds of its
        // nav-zoom tile loading instead of waiting a full 400 m - the route-overview tile that is
        // loaded when a drive STARTS carries only major road names, so the first turn onto a minor
        // road would otherwise speak the ICU skeleton (issue #184). The expensive crossing geometry
        // stays per-quantum, so this never puts a heavy pass on the every-frame path.
        // The dict only exists for names in another script: where a full pass over the loaded
        // roads adds nothing and the dict is still EMPTY, the region's names are all Latin and the
        // warm-up has nothing to warm, so the tick settles at once (2026-10-03). The query itself
        // is a blocking render-thread round trip that materializes every loaded road name on the
        // main thread (4a at the nav zoom: 100-430 features, 14-58 ms, and a 50 ms frame each time),
        // and the three-tick warm-up ran it three times per 400 m on every Latin-script drive.
        var dictStaleTicks = 0
        var emptyPassTicks = 0 // consecutive quantum passes that placed no label (tiles still loading)
        while (true) {
            val quantum = (navPuck.progressM / 400.0).toLong()
            val upcomingNow = upcomingRoadsHolder.value
            val quantumChanged = quantum != lastQuantum || upcomingNow != lastUpcoming
            if (quantumChanged) { dictStaleTicks = 0; emptyPassTicks = 0 } // new area: re-warm the dict as its tiles land
            if (quantumChanged || dictStaleTicks < 3) {
                val src = basemapSrc(style)?.let { style.getSource(it) } as? VectorSource
                // ZOOMED OUT, the pass is skipped (2026-10-04, a Pixel 9 at about 1 fps while
                // looking around a zoomed-out map mid-drive): the query hands back every road
                // name in every loaded tile, on the main thread, and a view that takes in a
                // metro holds tens of thousands. No callout draws that far out anyway. The
                // quantum is left open, so the pass runs as soon as the view is close again.
                val camZoom = mapRef?.cameraPosition?.zoom ?: 0.0
                if (camZoom < NAV_LABEL_PASS_MIN_ZOOM && !NAV_LABEL_PASS_PROBE) { kotlinx.coroutines.delay(2_000); continue }
                val passT0 = android.os.SystemClock.elapsedRealtime()
                val feats = if (src != null) runCatching {
                    src.querySourceFeatures(arrayOf("transportation_name"), classFilter)
                }.getOrNull().orEmpty() else emptyList()
                (android.os.SystemClock.elapsedRealtime() - passT0).let { ms ->
                    if (ms >= 40) android.util.Log.d("MapNavLabels", "road-name query: ${feats.size} features in $ms ms at z=${"%.1f".format(camZoom)}")
                    if (ms >= 100) MapPerf.slowPass("road names (${feats.size})", ms)
                }
                if (feats.isNotEmpty()) {
                    // DICT (cheap: two string props per feature): capture each named road's romanized
                    // alias once. Runs every qualifying tick so names resolve as tiles load.
                    val latinBefore = latinAcc.size
                    for (f in feats) {
                        val name = runCatching { f.getStringProperty("name") }.getOrNull() ?: continue
                        if (name.isBlank() || name in latinAcc) continue
                        latinAliasOf(f, name)?.let { latinAcc[name] = it }
                    }
                    if (latinAcc.size != latinBefore) {
                        navRoadLatinHolder.value(HashMap(latinAcc))
                        dictStaleTicks = 0
                    } else if (latinAcc.isEmpty()) {
                        dictStaleTicks = 3 // a Latin-script region: nothing to warm (see above)
                    } else {
                        dictStaleTicks++
                    }
                    // LABEL crossing + setFilter (the expensive geometry pass): only per quantum.
                    if (quantumChanged) {
                        // Window of route geometry around the current QUANTUM (not the live puck, so
                        // the include set is byte-stable between quanta): a little behind, ~2 km ahead.
                        val fromM = quantum * 400.0 - 200.0
                        val toM = quantum * 400.0 + 2200.0
                        val window = ArrayList<LatLng>()
                        for (k in routePolyline.indices) {
                            if (routeCum[k] in fromM..toM) window.add(routePolyline[k])
                        }
                        if (window.size >= 2) {
                            // The furniture near this window (drawn lights, stop signs, cameras).
                            val wLatLo = window.minOf { it.lat } - 0.002; val wLatHi = window.maxOf { it.lat } + 0.002
                            val wLngLo = window.minOf { it.lng } - 0.003; val wLngHi = window.maxOf { it.lng } + 0.003
                            val avoidHere = navFurnitureHolder.value.filter { it.lat in wLatLo..wLatHi && it.lng in wLngLo..wLngHi }
                            val exclude = labelExcludeHolder.value
                            val upcoming = upcomingRoadsHolder.value
                            val points = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                val out = LinkedHashMap<String, Feature>()
                                for (f in feats) {
                                    val name = runCatching { f.getStringProperty("name") }.getOrNull() ?: continue
                                    if (name.isBlank() || name in out || name in exclude) continue
                                    val ref = runCatching { f.getStringProperty("ref") }.getOrNull()
                                    if (ref != null && ref in exclude) continue
                                    val cls = runCatching { f.getStringProperty("class") }.getOrNull() ?: continue
                                    val tier = when (cls) {
                                        in NAV_LABEL_MAJOR_CLASSES -> "major"
                                        in NAV_LABEL_SLOW_CLASSES -> "minor"
                                        else -> continue
                                    }
                                    val geom = f.geometry() ?: continue
                                    val lines: List<List<org.maplibre.geojson.Point>> = when (geom) {
                                        is org.maplibre.geojson.LineString -> listOf(geom.coordinates())
                                        is org.maplibre.geojson.MultiLineString -> geom.coordinates()
                                        else -> emptyList()
                                    }
                                    // Proper crossings OR a T-junction endpoint on the route (arterials
                                    // are T-heavy); a next-turn target gets a wider touch radius because
                                    // it meets the route at a shared vertex the crossing test can miss.
                                    val touch = if (name in upcoming) 60.0 else 25.0
                                    val at = lines.firstNotNullOfOrNull { pts ->
                                        crossLabelPoint(pts.map { it.longitude() to it.latitude() }, window, touch, avoidHere)
                                    } ?: continue
                                    // Null = the point did not project onto the route; leave the
                                    // property OFF so the layer's coalesce keeps the callout rather
                                    // than treating it as "already passed" (which hid whole streets).
                                    val atM = com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.alongMeters(
                                        routePolyline, routeCum, LatLng(at.second, at.first), 400.0,
                                    )
                                    out[name] = Feature.fromGeometry(Point.fromLngLat(at.first, at.second)).apply {
                                        addStringProperty("name", name)
                                        addStringProperty("tier", tier)
                                        // Where this callout sits along the route, so the layer can drop it
                                        // the moment the puck is past it (user 2026-09-17: bubbles hung
                                        // behind the car and ran into the bottom bar).
                                        atM?.let { addNumberProperty(NAV_XLABEL_AT_PROP, it) }
                                        runCatching { f.getStringProperty("name:en") }.getOrNull()?.let { addStringProperty("name:en", it) }
                                        runCatching { f.getStringProperty("name:latin") }.getOrNull()?.let { addStringProperty("name:latin", it) }
                                    }
                                    if (out.size >= 60) break
                                }
                                out
                            }
                            val names = points.keys.toList()
                            navLabelFeatures = points.values.toList()
                            if (names != lastApplied) {
                                lastApplied = names
                                runCatching {
                                    style.getSourceAs<GeoJsonSource>(NAV_XLABEL_SRC)
                                        ?.setGeoJson(FeatureCollection.fromFeatures(points.values.toList()))
                                    // The new set's window starts behind the car: move the cut up to
                                    // the puck with it, so nothing already passed shows for a beat.
                                    resetNavLabelCut(style)
                                }
                            }
                            // Mark the quantum done only after a usable pass, so an early empty
                            // query (tiles still loading) retries on the next tick. A pass that
                            // found the roads but placed NO label is not usable either: the cross
                            // streets' tiles often land a beat later, and the quantum being marked
                            // done held the map label-less until the next 400 m (user 2026-09-17,
                            // "they don't show up until I pan a little").
                            if (points.isNotEmpty() || emptyPassTicks >= 4) {
                                emptyPassTicks = 0
                                lastQuantum = quantum
                                lastUpcoming = upcomingNow
                            } else {
                                emptyPassTicks++
                            }
                        }
                    }
                }
            }
            kotlinx.coroutines.delay(2_000)
        }
    }
    // Accelerometer feed for the puck's speed Kalman — collected only during nav, written into a
    // PLAIN array (not compose state: sensor-rate updates through MutableState would recompose
    // the world 60×/s; the frame ticker below reads it directly instead).
    // The passed-callout cut and the fade-out run on their own short tick (2026-09-25): on the 2 s
    // label loop a bubble could hang up to two seconds past its cut, then vanish in one frame.
    LaunchedEffect(navMode, routePolyline, styleRef) {
        val style = styleRef ?: return@LaunchedEffect
        if (!navMode || routePolyline.size < 2) return@LaunchedEffect
        val margin = 28f * context.resources.displayMetrics.density
        while (true) {
            runCatching {
                val map = mapRef
                val w = mapView.width.toFloat()
                val h = mapView.height.toFloat()
                val barTop = navBarTopHolder.value.takeIf { it > 0f } ?: h
                applyNavLabelProgress(
                    style, navPuck.progressM, android.os.SystemClock.uptimeMillis(),
                    zoom = { map?.cameraPosition?.zoom ?: 17.0 },
                    offScreen = { lat, lng ->
                        val p = map?.projection?.toScreenLocation(org.maplibre.android.geometry.LatLng(lat, lng))
                        p == null || p.y > barTop - margin || p.y > h || p.x < -margin || p.x > w + margin
                    },
                )
            }
            kotlinx.coroutines.delay(NAV_XLABEL_TICK_MS)
        }
    }
}
