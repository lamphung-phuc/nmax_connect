package com.lampp.nmaxconnect.feature.map.ui.map

import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

// Last marker/ambient lists actually pushed to the GeoJSON sources, so applyData can skip a redundant
// setGeoJson (a full symbol re-tessellation) when they're unchanged. Nulled on style reload (the fresh
// source is empty and must repopulate). Single map instance, so file scope is fine.
internal var lastAppliedMarkers: List<MapMarker>? = null
internal var lastAppliedAmbient: List<MapMarker>? = null
private var lastAppliedParking: LatLng? = null
private var lastSavedIconTick = -1
internal var lastAppliedSavedPins: List<SavedPin>? = null // saved-place pins (issue #171), same gate pattern
private var lastAccuracyLoc: LatLng? = null
private var lastAccuracyM: Float? = null
internal var parkingApplied = false // distinguishes "never applied" from "applied null"
internal var lastAppliedControls: List<com.lampp.nmaxconnect.feature.map.core.data.TrafficControl>? = null
internal var lastAppliedTransitStops: List<com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapStop>? = null

internal var lastTransitBusHidden: Boolean? = null // gate the poi_transit filter flip
internal var origPoiTransitFilter: Expression? = null // basemap filter to restore when coverage goes
internal var lastOsmPoiVis: String? = null // identity-gate the basemap-POI visibility flips
internal var lastPreviewTransitHidden: Boolean? = null // route preview: transit icons step aside too
internal var lastPoiFuelOnly: Boolean? = null // identity-gate the nav gas-stations-only filter flips

internal var lastControlsVis: String? = null // identity-gate the traffic-control visibility flips
internal var lastAppliedRouteLine: List<LatLng>? = null // identity-gate the route upload — applyData runs

// every recomposition and re-tessellating a
// thousands-of-vertices linestring per fix burned
// frame budget exactly while the ticker eased the camera
private var lastNavRouteMode = false // nav→browse transition clears the ahead-suffix layer once

// AUDIT FIX 3 (2026-07-15): the rest of applyData's tail gets the same identity gates the
// markers/ambient/route uploads already had - with the route CHOOSER open, every recomposition
// (a compass tick, a scale-bar step during the fit flight) re-uploaded all alternate polylines
// and re-set gradients mid-flight. All reset in the style-reload block (fresh style = empty
// sources + default props) or the layers go invisible after a theme/palette/satellite flip.
internal var lastAppliedAlternates: List<Pair<Int, List<LatLng>>>? = null
internal var lastAppliedAltColor: String? = null
internal var lastAppliedMe: LatLng? = null
internal var lastAppliedMeBearing: Float? = null
internal var lastAppliedPreview: LatLng? = null
internal var previewApplied = false // distinguishes "never applied" from "applied null"
internal var lastRouteMode = -1 // 0=dashed 1=browse 2=nav; transition one-shots key off this
internal var lastBrowseGradKey: Int? = null
internal var lastMeLayerKey: Int? = null

private val ambientRedoHandler = android.os.Handler(android.os.Looper.getMainLooper())
private val ambientRedo = arrayOfNulls<Runnable>(1) // the pending Both-mode twin pass (early)
private val ambientRedo2 = arrayOfNulls<Runnable>(1) // ... and the late one
private const val TWIN_PASS_STILL_MS = 700L

/** A rail crossing or hump this close to a light or stop sign moves aside. */
private const val CONTROL_NUDGE_M = 25.0

internal val ROUTE_FREEFLOW = android.graphics.Color.parseColor("#1F6FEB")
private val ROUTE_DRIVEN = android.graphics.Color.parseColor("#9AA0A6")
private val TRAFFIC_MODERATE = android.graphics.Color.parseColor("#E8923D") // amber
private val TRAFFIC_HEAVY = android.graphics.Color.parseColor("#D93838") // red
private val TRAFFIC_SEVERE = android.graphics.Color.parseColor("#A11D1D") // dark red

/** The traffic stretches of [route] as one line feature each, colored by level, starting no
 *  earlier than the driven fraction [p]. Fractions are of the route's length. */
private fun trafficSpanLines(route: List<LatLng>, spans: List<Triple<Float, Float, Int>>, p: Float): FeatureCollection {
    if (route.size < 2 || spans.isEmpty()) return FeatureCollection.fromFeatures(emptyList<Feature>())
    val cum = DoubleArray(route.size)
    for (i in 1 until route.size) cum[i] = cum[i - 1] + route[i - 1].distanceTo(route[i])
    val total = cum.last()
    if (total <= 0.0) return FeatureCollection.fromFeatures(emptyList<Feature>())
    fun at(m: Double): Point {
        var i = 1
        while (i < cum.size - 1 && cum[i] < m) i++
        val seg = cum[i] - cum[i - 1]
        val f = if (seg <= 0.0) 0.0 else ((m - cum[i - 1]) / seg).coerceIn(0.0, 1.0)
        val a = route[i - 1]; val b = route[i]
        return Point.fromLngLat(a.lng + (b.lng - a.lng) * f, a.lat + (b.lat - a.lat) * f)
    }
    val features = spans.mapNotNull { (s, e, lvl) ->
        val m0 = maxOf(s, p).toDouble() * total; val m1 = e.toDouble() * total
        if (m1 - m0 < 1.0) return@mapNotNull null
        val pts = ArrayList<Point>()
        pts.add(at(m0))
        for (i in route.indices) if (cum[i] > m0 && cum[i] < m1) pts.add(Point.fromLngLat(route[i].lng, route[i].lat))
        pts.add(at(m1))
        val c = trafficLevelColor(lvl)
        Feature.fromGeometry(LineString.fromLngLats(pts)).apply {
            addStringProperty("color", String.format("#%06X", c and 0xFFFFFF))
        }
    }
    return FeatureCollection.fromFeatures(features)
}

private fun trafficLevelColor(level: Int): Int = when {
    level <= 1 -> TRAFFIC_MODERATE
    level == 2 -> TRAFFIC_HEAVY
    else -> TRAFFIC_SEVERE
}

/** Route line as **solid** color bands over lineProgress (0..1 by length): gray for the
 *  driven part (< [p]); ahead, per-segment live traffic from [spans] (startFrac, endFrac,
 *  level) over a free-flow base — or the plain [routeInt] when there are no spans
 *  (no live data). A `step` expression, so the driven/ahead boundary and
 *  the span edges are HARD — no gradient fade between colors (test-drive feedback). */
internal fun routeGradient(
    p: Float,
    routeInt: Int,
    spans: List<Triple<Float, Float, Int>>,
    driven: Int = ROUTE_DRIVEN, // TRANSPARENT when the "road behind you" trail is off
    // Whether the ROUTE carries traffic spans, which a piece of it may not: a piece with no span
    // of its own is free-flowing road, not a route without traffic data. Judged by the piece
    // alone, the 400 m under the car drew in the trip's overall traffic color (amber on a trip
    // running a little slow) wherever no span touched it, beside a blue line ahead.
    routeHasSpans: Boolean = spans.isNotEmpty(),
): Expression {
    val freeflow = if (!routeHasSpans) routeInt else ROUTE_FREEFLOW

    // Color AT fraction f (half-open: a stop at b colors [b, next)). Driven part is gray
    // STRICTLY BEFORE p (p == 0 preview paints no gray nub), so the cut lands exactly at p.
    fun colorAt(f: Float): Int {
        if (p > 0f && f < p) return driven
        for ((s, e, lvl) in spans) if (f >= s && f < e) return trafficLevelColor(lvl)
        return freeflow
    }
    // EXACT breakpoints, not 256-sample slop: the driven/ahead cut at p precisely (so the
    // gray/color boundary sits DEAD under the arrow — the old sampling put it up to
    // route-length/256 m off, which read as a soft "gradient" ahead of the arrow), plus every
    // traffic-span edge. A hard `step` at each — no fade. "We either drove it or we didn't."
    val breaks = sortedSetOf<Float>()
    if (p > 0f) breaks.add(p.coerceIn(0.0001f, 0.9999f))
    for ((s, e, _) in spans) {
        if (s in 0.0001f..0.9999f) breaks.add(s)
        if (e in 0.0001f..0.9999f) breaks.add(e)
    }
    val base = colorAt(0f)
    val stops = ArrayList<Expression.Stop>()
    var prev = base
    for (b in breaks) {
        val c = colorAt(b)
        if (c != prev) { stops.add(Expression.stop(b, Expression.color(c))); prev = c }
    }
    // A `step` line-gradient needs ≥1 stop or MapLibre rejects the whole expression
    // ("line-gradient Expected at least 4 arguments, but found only 2") — which happens on EVERY
    // route with no driven-gray and no traffic spans (any directions preview, and early nav before
    // progress > 0): the line then renders unstyled and the error spams each refresh. Seed a single
    // base-color stop so a band-less route is a valid solid line.
    if (stops.isEmpty()) stops.add(Expression.stop(0.9999f, Expression.color(base)))
    return Expression.step(Expression.lineProgress(), Expression.color(base), *stops.toTypedArray())
}

internal fun applyData(
    map: org.maplibre.android.maps.MapLibreMap,
    style: Style,
    context: android.content.Context,
    dark: Boolean,
    ambientCoversView: Boolean,
    route: List<LatLng>,
    routeColor: String,
    trafficSpans: List<Triple<Float, Float, Int>>,
    alternates: List<Pair<Int, List<LatLng>>>,
    altColor: String,
    markers: List<MapMarker>,
    ambientPois: List<MapMarker>,
    trafficControls: List<com.lampp.nmaxconnect.feature.map.core.data.TrafficControl>,
    transitStops: List<com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapStop>,
    me: LatLng?,
    bearing: Float?,
    meAccuracyM: Float?,
    meStale: Boolean,
    preview: LatLng?,
    routeProgress: Float,
    navMode: Boolean,
    parkingSpot: LatLng? = null,
    savedPins: List<SavedPin> = emptyList(),
    poisEnabled: Boolean = true,
) {
    // Accuracy halo: shown only for a vague fix (see ACCURACY_HALO_MIN_M) and never during nav,
    // where the puck snaps to the road anyway. Identity-gated like everything else here.
    val wantAcc = if (!navMode && me != null && meAccuracyM != null && meAccuracyM > ACCURACY_HALO_MIN_M) meAccuracyM else null
    if (me !== lastAccuracyLoc || wantAcc != lastAccuracyM) {
        val fc = if (wantAcc == null || me == null) FeatureCollection.fromFeatures(emptyList<Feature>())
        else FeatureCollection.fromFeature(Feature.fromGeometry(accuracyCircle(me, wantAcc.toDouble())))
        style.getSourceAs<GeoJsonSource>(ACCURACY_SRC)?.setGeoJson(fc)
        lastAccuracyLoc = me
        lastAccuracyM = wantAcc
    }
    // The parking pin (identity-gated like the markers below).
    if (!parkingApplied || parkingSpot != lastAppliedParking) {
        val fc = if (parkingSpot == null) FeatureCollection.fromFeatures(emptyList<Feature>())
        else FeatureCollection.fromFeatures(listOf(Feature.fromGeometry(Point.fromLngLat(parkingSpot.lng, parkingSpot.lat))))
        style.getSourceAs<GeoJsonSource>(PARKING_SRC)?.setGeoJson(fc)
        lastAppliedParking = parkingSpot
        parkingApplied = true
    }
    // Saved-place pins (issue #171), identity-gated like the rest. Icon bitmaps are per
    // (icon, color) and added on demand; getImage probes are cheap and a style reload
    // resets lastAppliedSavedPins so they re-add on the fresh style.
    // A custom map marker's own icon (issue #669) replaces the pin once its image has arrived.
    val iconTick = MyMapIcons.tick.intValue
    if (savedPins != lastAppliedSavedPins || iconTick != lastSavedIconTick) {
        lastSavedIconTick = iconTick
        val feats = savedPins.mapIndexed { i, pin ->
            val own = pin.iconUrl?.let { u -> MyMapIcons.get(u)?.let { MyMapIcons.key(u) to it } }
            val imgKey = own?.first ?: "map-saved-${pin.icon}-${java.lang.Long.toHexString(pin.color)}${if (pin.big) "-big" else ""}"
            if (style.getImage(imgKey) == null) style.addImage(imgKey, own?.second ?: PoiIcons.savedPin(context, pin.icon, pin.color, if (pin.big) 76 else 64))
            Feature.fromGeometry(Point.fromLngLat(pin.lng, pin.lat)).apply {
                addNumberProperty(SAVED_INDEX_PROP, i)
                addStringProperty(SAVED_ICON_PROP, imgKey)
                addStringProperty("name", pin.name)
            }
        }
        style.getSourceAs<GeoJsonSource>(SAVED_SRC)?.setGeoJson(FeatureCollection.fromFeatures(feats))
        lastAppliedSavedPins = savedPins
    }
    // Identity-gate the route geometry upload (same pattern as markers/ambient below): applyData
    // runs on EVERY recomposition — during nav that's each fix/speedo tick — and re-tessellating
    // a thousands-of-vertices linestring that hasn't changed burned frame budget exactly while
    // the 60 fps ticker eased the camera.
    // SAME LINE, NEW OBJECT (user 2026-09-23, "the blue line flickers off for a second"): the
    // two-minute recheck adopts a route with identical geometry when it only upgrades traffic or
    // steps, and this gate compared IDENTITY, so it re-seeded the whole route: cleared and hid the
    // far tail and reset the ahead line to "everything ahead", while the ticker (keyed on the
    // polyline's CONTENT, so not restarted) never repaired it until its next ~300 m slide. Equal
    // geometry now skips the re-seed; only a real swap redraws.
    if (route !== lastAppliedRouteLine && lastAppliedRouteLine?.let { it.size == route.size && it == route } == true) {
        lastAppliedRouteLine = route
    }
    if (route !== lastAppliedRouteLine) {
        val routeFc = if (route.size >= 2) {
            FeatureCollection.fromFeature(
                Feature.fromGeometry(LineString.fromLngLats(route.map { Point.fromLngLat(it.lng, it.lat) })),
            )
        } else {
            FeatureCollection.fromFeatures(emptyList<Feature>())
        }
        style.getSourceAs<GeoJsonSource>(ROUTE_SRC)?.setGeoJson(routeFc)
        // Mid-nav ROUTE SWAP (reroute / faster route): seed the ahead layer with the WHOLE new
        // route immediately — the ticker only repaints it after the puck re-engages and moves a
        // throttle unit, and until then the new geometry showed entirely traversed-gray with the
        // OLD route's blue suffix ghosted on top for a second. Progress on a fresh route ≈ 0, so
        // "everything is ahead" is the correct seed; the ticker takes over from the next engage.
        if (navMode && route.size >= 2) {
            // The OLD route's far tail is stale geometry now - clear it; the relaunched ticker
            // re-anchors the window on the new route and repopulates the tail (AUDIT FIX 9).
            style.getSourceAs<GeoJsonSource>(ROUTE_TAIL_SRC)?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
            style.routeSet(ROUTE_TAIL_LAYER, PropertyFactory.visibility(Property.NONE))
            // The old route's pieces in either copy go too; the relaunched ticker starts from
            // copy A of the ahead line, seeded here.
            for (id in arrayOf(ROUTE_TAIL_LAYER_B, ROUTE_AHEAD_LAYER_B, ROUTE_CUT_LAYER, ROUTE_CUT_LAYER_B)) {
                style.routeSet(id, PropertyFactory.visibility(Property.NONE))
            }
            style.getSourceAs<GeoJsonSource>(ROUTE_AHEAD_SRC)?.setGeoJson(routeFc)
            val seedInt = runCatching { android.graphics.Color.parseColor(routeColor) }.getOrDefault(ROUTE_FREEFLOW)
            style.routeSet(
                ROUTE_AHEAD_LAYER,
                PropertyFactory.visibility(Property.VISIBLE),
                PropertyFactory.lineOpacity(1f),
                PropertyFactory.lineGradient(routeGradient(0f, seedInt, trafficSpans)),
                outline = routeOutlineGradient(0f, dark),
            )
        }
        lastAppliedRouteLine = route
    }
    // Route line, Google-style: the part already DRIVEN grays out behind the vehicle;
    // the part AHEAD shows live traffic PER SEGMENT — a free-flow base with amber/red
    // bands over the congested stretches (from [trafficSpans]) — or, with none,
    // the plain route color. A line-progress gradient (routeProgress =
    // fraction traveled, 0 when not navigating → nothing grayed).
    val routeInt = runCatching { android.graphics.Color.parseColor(routeColor) }
        .getOrDefault(ROUTE_FREEFLOW)
    // 0 when not navigating (no driven-gray); only floor to a visible sliver once moving.
    val p = if (routeProgress <= 0f) 0f else routeProgress.coerceIn(0.001f, 0.998f)
    // AUDIT FIX 3d (2026-07-15): the visibility flips and the ahead-source clears are mode
    // TRANSITION work, and the browse gradient only depends on (progress, color, spans) - none
    // of it needs to re-run on every recomposition. Transition one-shots key off lastRouteMode;
    // the gradient keys off its own inputs. The nav→browse ahead-clear (lastNavRouteMode) is
    // covered by the transition path (browse entered from mode 2).
    val routeMode = if (!navMode) 1 else 2
    val modeChanged = routeMode != lastRouteMode
    if (!navMode) {
        if (modeChanged) {
            // Driving, not navigating (preview / route picker): the solid traffic-colored line,
            // no driven-gray. The nav ahead-suffix layer is cleared ONCE on the nav→browse
            // transition so the last drive's remnant doesn't linger under previews.
            style.getLayer(ALT_ROUTE_LAYER)?.setProperties(PropertyFactory.visibility(Property.VISIBLE))
            style.getLayer(ALT_ROUTE_EDGE_LAYER)?.setProperties(PropertyFactory.visibility(Property.VISIBLE))
            if (lastRouteMode == 2) {
                style.getSourceAs<GeoJsonSource>(ROUTE_AHEAD_SRC)?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
                style.getSourceAs<GeoJsonSource>(ROUTE_CUT_SRC)?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
                style.routeSet(ROUTE_CUT_LAYER, PropertyFactory.visibility(Property.NONE))
                style.routeSet(ROUTE_AHEAD_LAYER, PropertyFactory.visibility(Property.NONE))
                style.getSourceAs<GeoJsonSource>(ROUTE_TAIL_SRC)?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
                style.routeSet(ROUTE_TAIL_LAYER, PropertyFactory.visibility(Property.NONE))
                hideRouteCopiesB(style)
            }
            lastBrowseGradKey = null // fresh mode = re-apply the gradient below
        }
        val gradKey = 31 * (31 * (31 * p.toRawBits() + routeInt) + trafficSpans.hashCode()) + System.identityHashCode(route)
        if (gradKey != lastBrowseGradKey) {
            lastBrowseGradKey = gradKey
            style.routeSet(
                ROUTE_LAYER,
                PropertyFactory.visibility(Property.VISIBLE),
                PropertyFactory.lineGradient(routeGradient(p, routeInt, trafficSpans)),
                outline = routeOutlineGradient(p, dark),
            )
            style.getSourceAs<GeoJsonSource>(ROUTE_TRAFFIC_SRC)?.setGeoJson(trafficSpanLines(route, trafficSpans, p))
            style.getLayer(ROUTE_TRAFFIC_LAYER)?.setProperties(PropertyFactory.visibility(Property.VISIBLE))
        }
    } else {
        // NAV: the frame ticker owns the route rendering — the driven/ahead GEOMETRY split
        // (ahead suffix on ROUTE_AHEAD_LAYER, traversed gray on ROUTE_LAYER). Writing a
        // gradient from recomposition here would fight it once per fix.
        if (modeChanged) {
            style.getLayer(ROUTE_TRAFFIC_LAYER)?.setProperties(PropertyFactory.visibility(Property.NONE))
            style.routeSet(ROUTE_LAYER, PropertyFactory.visibility(Property.VISIBLE))
        }
    }
    lastRouteMode = routeMode
    lastNavRouteMode = navMode

    // AUDIT FIX 3a (2026-07-15): with the chooser open this re-uploaded EVERY alternate polyline
    // (up to 4 full routes, re-tessellated on the render thread) on every recomposition - during
    // the exact fit flight the user is watching. Gate like the primary route above.
    if (alternates != lastAppliedAlternates || altColor != lastAppliedAltColor) {
        val altFc = FeatureCollection.fromFeatures(
            alternates.filter { it.second.size >= 2 }.map { (idx, line) ->
                Feature.fromGeometry(
                    LineString.fromLngLats(line.map { Point.fromLngLat(it.lng, it.lat) }),
                ).apply { addNumberProperty(ALT_INDEX_PROP, idx) }
            },
        )
        style.getSourceAs<GeoJsonSource>(ALT_ROUTE_SRC)?.setGeoJson(altFc)
        // "fill|edge": the alternate's own color and its outline.
        style.getLayer(ALT_ROUTE_LAYER)?.setProperties(PropertyFactory.lineColor(altColor.substringBefore('|')))
        if ('|' in altColor) style.getLayer(ALT_ROUTE_EDGE_LAYER)?.setProperties(PropertyFactory.lineColor(altColor.substringAfter('|')))
        lastAppliedAlternates = alternates
        lastAppliedAltColor = altColor
    }

    // Only rebuild + re-set the marker/ambient GeoJSON when the DATA actually changed. applyData runs
    // on every recomposition (a nav mySpeed tick, a mute/theme toggle, etc.), and setGeoJson forces a
    // full symbol-layer re-tessellation — redundant when the pins/POIs are identical. Structural
    // equality on the data classes is enough. The style-reload path resets these holders (the fresh
    // source is empty) so the layers always repopulate. (Big drag-smoothness win on the Pixel 5a.)
    if (markers != lastAppliedMarkers) {
        val markersFc = FeatureCollection.fromFeatures(
            markers.mapIndexedNotNull { i, m ->
                if (!m.drawn) return@mapIndexedNotNull null // framed and tappable by index, drawn elsewhere
                // Results arrive in relevance order, so the index IS the collision rank (lower
                // sort key places first = wins the slot). Rated food places get the rating
                // bubble, everything else the red category pin; bitmaps are generated on demand
                // per style (they're theme-dependent), see PoiIcons.ensureResultIcon.
                val iconKey = PoiIcons.resultIconKey(m.name, m.category, m.rating, m.fuelPrice)
                PoiIcons.ensureResultIcon(context, style, iconKey, dark, PoiIcons.resultBubbleLabel(m.name, m.category, m.rating, m.fuelPrice))
                Feature.fromGeometry(Point.fromLngLat(m.location.lng, m.location.lat)).apply {
                    addStringProperty("name", m.name)
                    addStringProperty("icon", iconKey)
                    addNumberProperty("rank", i)
                    addNumberProperty(MARKER_INDEX_PROP, i)
                }
            },
        )
        style.getSourceAs<GeoJsonSource>(MARKERS_SRC)?.setGeoJson(markersFc)
        lastAppliedMarkers = markers
    }

    // Ambient Google POIs → category-dot features (icon = map-poi-<group>, label = name, prominence).
    // Deferred while a camera flight is in the air (AUDIT FIX 6, see flightDepth) - the gate
    // stays stale so the first recomposition after landing uploads the full set.
    if (ambientPois != lastAppliedAmbient && flightDepth[0] == 0) {
        fun uploadAmbient() {
            // Every Google place goes up as-is: in Both mode Google's copy wins a twin, so there is
            // nothing to drop here. Hiding the OPEN twins is a separate, debounced pass
            // (hideOpenTwins below) - running the map queries inline made every streamed partial
            // result pay for them on the main thread (up to 119 ms, a dozen times per settle in
            // downtown Davis, 2026-09-16). The index property stays the list index, so a tap
            // still opens the right place.
            val ambientFc = FeatureCollection.fromFeatures(
                ambientPois.mapIndexedNotNull { i, m ->
                    Feature.fromGeometry(Point.fromLngLat(m.location.lng, m.location.lat)).apply {
                        val group = PoiIcons.groupFor(m.name, m.category)
                        addStringProperty("name", m.name)
                        addStringProperty("icon", "map-poi-$group")
                        m.houseNumber?.let { addStringProperty("hn", it) } // the fuel-lot rule's tie-break
                        addStringProperty("dotColor", PoiIcons.colorFor(group)) // mini-dot tier tint
                        addNumberProperty(AMBIENT_INDEX_PROP, i)
                        // Collision priority must be STABLE across the streamed partial paints: it used
                        // to be the list index, and the pool RE-RANKS as search terms land, so the same
                        // place's priority changed on every upload and the whole layer's placement
                        // reshuffled - icons visibly consolidated and popped into each other on a cold
                        // load (user 2026-07-14). Prominence is a property of the PLACE (identical in
                        // every upload), so priorities hold still while the set grows; the index only
                        // breaks ties between equally prominent places. Lower sort key places first.
                        addNumberProperty("sort", (10.0 - m.prominence) * 1000.0 + i)
                        // Prominence drives data-driven icon/text size on the layer (anchors read bigger).
                        addNumberProperty("prominence", m.prominence)
                    }
                },
            )
            style.getSourceAs<GeoJsonSource>(AMBIENT_SRC)?.setGeoJson(ambientFc)
        }
        uploadAmbient()
        lastAppliedAmbient = ambientPois
        // Both mode, second pass: Google's answer can land while the open places tiles for the
        // new zoom are still loading (a search fly-in, a fast zoom), and then both the drawn and
        // the loaded queries above come back empty, nothing is dropped, and every open pin gets
        // a Google twin (the strip mall test, 2026-09-15). Re-run the same dedupe once the tiles
        // have had two seconds, on the same list; a newer list cancels it. setGeoJson on an
        // identical collection is cheap next to the fan-out that produced it.
        ambientRedo[0]?.let { ambientRedoHandler.removeCallbacks(it) }
        ambientRedo2[0]?.let { ambientRedoHandler.removeCallbacks(it) }
        if (style.sources.any { it.id.startsWith("map-places-src-") }) {
            val pois = ambientPois
            fun pass() {
                if (lastAppliedAmbient === pois && style.isFullyLoaded && flightDepth[0] == 0) hideOpenTwins(map, style, pois, ambientClosedNow) { id -> openPlaceClosedCb(id) }
            }

            // Still moving: try again once the map has settled (a newer list cancels this).
            fun stillOrLater(slot: Array<Runnable?>, self: Runnable): Boolean {
                val sinceMove = android.os.SystemClock.uptimeMillis() - lastCameraMoveMs[0]
                if (sinceMove >= TWIN_PASS_STILL_MS) return true
                slot[0] = self
                ambientRedoHandler.postDelayed(self, TWIN_PASS_STILL_MS - sinceMove)
                return false
            }
            lateinit var early: Runnable
            lateinit var late: Runnable
            early = Runnable { ambientRedo[0] = null; if (stillOrLater(ambientRedo, early)) pass() }
            late = Runnable { ambientRedo2[0] = null; if (stillOrLater(ambientRedo2, late)) pass() }
            ambientRedo[0] = early; ambientRedo2[0] = late
            ambientRedoHandler.postDelayed(early, 400) // after the streamed partials settle
            ambientRedoHandler.postDelayed(late, 2000) // open icons that rendered late
        }
    }

    // Google-first: hide the OSM *business* POIs (poi_r1/r7/r20) while EITHER the ambient Google
    // dots are up (the layers would duplicate) OR a search's result set is on the map — during
    // search only the results should read as places (Google declutters the same way). A single
    // selected place (markers.size == 1) keeps the basemap POIs: its neighbors are context, not
    // clutter. Its OWN identity gate (not the ambient one): results can appear/clear while the
    // ambient list stays empty, and the old placement inside the ambient gate would strand the
    // visibility stale. OSM transit + the rest of the basemap always stay.
    // BLEND, don't blanket-hide (user 2026-07-10): the OSM basemap POIs hide only while the
    // viewport truly sits inside the ambient fetch's covered area — pan or zoom past it and the
    // OSM icons return immediately (the ambient dots still draw where they exist, so the covered
    // core keeps Google's data and the outskirts keep OSM's, merging as fresh fetches land).
    // Master POI switch (user 2026-07-15): off hides the OSM fallback business POIs too, so the
    // basemap is genuinely clean; searched results/pins are unaffected.
    // During NAV the basemap POIs stay up but narrow to GAS STATIONS ONLY (user 2026-07-17,
    // refining 2026-07-16's "keep gas stations in nav": everything else is clutter over the
    // route); only the master switch hides them outright. The ambient-dots and many-results
    // suppressors apply to the browse map alone.
    // The open places layer covering the view does NOT hide them any more (2026-09-15): the two
    // sources draw the same businesses (a bank showed twice before), but blanket-hiding also lost
    // every business Overture lacks. osmFillIn drops the doubles by name on camera idle instead.
    // Route preview (chooser open, not navigating): the route is the subject, so the OSM business
    // tiers step aside and the open places layer keeps landmarks only (Google's route overview).
    val previewing = !navMode && route.size >= 2
    if (previewing != placesPreviewHidden) {
        placesPreviewHidden = previewing
        applyOpenPlacesHidden(style)
    }
    val osmPoiVis = if (!poisEnabled || previewing || osmOneSet || (!navMode && (ambientCoversView || markers.size > 1))) Property.NONE else Property.VISIBLE
    if (osmPoiVis != lastOsmPoiVis) {
        listOf("poi_r1", "poi_r7", "poi_r20").forEach { id ->
            style.getLayer(id)?.setProperties(PropertyFactory.visibility(osmPoiVis))
        }
        lastOsmPoiVis = osmPoiVis
    }
    // Route preview hides the transit icons with the rest (basemap stations and the stop badges).
    // Never touched while navigating: the nav declutter effect owns both layers then.
    if (!navMode && previewing != lastPreviewTransitHidden) {
        val v = if (previewing) Property.NONE else Property.VISIBLE
        style.getLayer("poi_transit")?.setProperties(PropertyFactory.visibility(v))
        style.getLayer(TRANSIT_STOPS_LAYER)?.setProperties(PropertyFactory.visibility(v))
        lastPreviewTransitHidden = previewing
    }
    val fuelOnly = navMode
    if (fuelOnly != lastPoiFuelOnly) {
        applyPoiTierFilters(style, fuelOnly = fuelOnly)
        lastPoiFuelOnly = fuelOnly
    }
    // Stop signs + traffic lights step aside during a search too (results are the subject; the
    // junction furniture reads as clutter behind them) — but UNLIKE the basemap POIs they stay
    // up alongside the ambient dots on the browse map, so this keys on the result set alone.
    val controlsVis = if (markers.size > 1) Property.NONE else Property.VISIBLE
    if (controlsVis != lastControlsVis) {
        listOf(CONTROLS_LAYER, CONTROLS_CLAIM_LAYER).forEach { id ->
            style.getLayer(id)?.setProperties(PropertyFactory.visibility(controlsVis))
        }
        lastControlsVis = controlsVis
    }

    // Traffic controls (lights + stop signs) → icon features. Identity-gated like markers/ambient so a
    // nav speedo tick doesn't re-tessellate them. Empty list clears the source (e.g. zoomed back out).
    if (trafficControls != lastAppliedControls) {
        // A level crossing or a hump right at a light or a stop sign (a road meeting the tracks at a
        // signal) drew its badge on the light: those get CONTROL_NUDGE_PROP, a screen offset down
        // and to the left (the cameras' nudge goes up and right), user 2026-10-03.
        val posts = trafficControls.filter {
            it.kind == com.lampp.nmaxconnect.feature.map.core.data.TrafficControl.Kind.SIGNAL || it.kind == com.lampp.nmaxconnect.feature.map.core.data.TrafficControl.Kind.STOP
        }
        val controlsFc = FeatureCollection.fromFeatures(
            trafficControls.map { ctl ->
                Feature.fromGeometry(Point.fromLngLat(ctl.loc.lng, ctl.loc.lat)).apply {
                    if ((ctl.kind == com.lampp.nmaxconnect.feature.map.core.data.TrafficControl.Kind.RAIL_CROSSING || ctl.kind == com.lampp.nmaxconnect.feature.map.core.data.TrafficControl.Kind.SPEED_HUMP) &&
                        posts.any { it.loc.distanceTo(ctl.loc) < CONTROL_NUDGE_M }
                    ) addBooleanProperty(CONTROL_NUDGE_PROP, true)
                    addStringProperty(
                        "icon",
                        when (ctl.kind) {
                            com.lampp.nmaxconnect.feature.map.core.data.TrafficControl.Kind.STOP -> STOP_IMG
                            com.lampp.nmaxconnect.feature.map.core.data.TrafficControl.Kind.SIGNAL -> SIGNAL_IMG
                            com.lampp.nmaxconnect.feature.map.core.data.TrafficControl.Kind.RAIL_CROSSING -> RAILX_IMG
                            com.lampp.nmaxconnect.feature.map.core.data.TrafficControl.Kind.SPEED_HUMP -> HUMP_IMG
                        },
                    )
                }
            },
        )
        style.getSourceAs<GeoJsonSource>(CONTROLS_SRC)?.setGeoJson(controlsFc)
        lastAppliedControls = trafficControls
    }

    // Declutter when browsing zoomed out: the cameras use iconAllowOverlap(true), so a dense metro
    // draws EVERY icon (no collision culling) - a wall of badges plus the symbol cost. They're a
    // proximity feature, so hide them below z13 while just browsing, but keep the low floor when a
    // route is active so route-overview zoom (z11-12) still shows its cameras (issue #131 dead-band).
    // The browse/route floor applies to the CLUSTERED flock layer (the low-zoom face of that
    // feature; detail layers stay pinned at FLOCK_DETAIL_ZOOM) and to the speed-camera layer.
    // Canonical GTFS stops (Transitous). Feature index -> the VM's stop list for the tap handler.
    if (transitStops != lastAppliedTransitStops) {
        val stopsFc = FeatureCollection.fromFeatures(
            transitStops.mapIndexed { i, st ->
                Feature.fromGeometry(Point.fromLngLat(st.lon, st.lat)).apply {
                    addNumberProperty(TRANSIT_STOP_INDEX_PROP, i)
                    addStringProperty("name", st.name)
                }
            },
        )
        style.getSourceAs<GeoJsonSource>(TRANSIT_STOPS_SRC)?.setGeoJson(stopsFc)
        lastAppliedTransitStops = transitStops
    }
    // While the canonical layer has coverage here, hide the basemap's own OSM bus icons (class
    // "bus" in poi_transit) so the same stop can't draw twice at slightly different corners;
    // rail/airport stay basemap. Original filter captured once per style load and restored when
    // coverage goes (offline in an uncached area).
    val hideOsmBus = transitStops.isNotEmpty()
    if (hideOsmBus != lastTransitBusHidden) {
        runCatching {
            (style.getLayer("poi_transit") as? SymbolLayer)?.let { poi ->
                if (origPoiTransitFilter == null) origPoiTransitFilter = poi.filter
                val orig = origPoiTransitFilter
                val noBus = Expression.neq(Expression.get("class"), Expression.literal("bus"))
                poi.setFilter(
                    when {
                        hideOsmBus && orig != null -> Expression.all(orig, noBus)
                        hideOsmBus -> noBus
                        else -> orig ?: Expression.literal(true)
                    },
                )
            }
        }
        lastTransitBusHidden = hideOsmBus
    }

    // The location source: in browse mode applyData owns it (set it from the fix here);
    // in NAV the per-frame motion-model ticker owns it (smooth glide), so don't fight it —
    // except to CLEAR it when there's no fix.
    if (!navMode || me == null) {
        // AUDIT FIX 3b (2026-07-15): value-gated - a recomposition that didn't move the dot
        // (a sheet drag, a settings flip) re-uploaded the point for nothing. When the browse
        // ticker owns the source it feeds the SAME eased values through here, so an unchanged
        // pair is genuinely a no-op; a nav→browse transition always differs and repaints.
        val meBrg = bearing ?: 0f
        if (me != lastAppliedMe || meBrg != lastAppliedMeBearing) {
            val meFc = if (me != null) {
                FeatureCollection.fromFeature(
                    Feature.fromGeometry(Point.fromLngLat(me.lng, me.lat)).apply {
                        addNumberProperty("bearing", meBrg)
                    },
                )
            } else {
                FeatureCollection.fromFeatures(emptyList<Feature>())
            }
            style.getSourceAs<GeoJsonSource>(ME_SRC)?.setGeoJson(meFc)
            lastAppliedMe = me
            lastAppliedMeBearing = meBrg
        }
    }

    // Two modes, Google-style. NAV: the puck IS the position — a solid blue arrow — so
    // hide the dot and swap the heading layer's icon to the arrow. BROWSE: the blue dot
    // (gray when the fix is stale) + a faint heading cone. The cone/puck both hide while
    // stale (old bearing).
    val showPuck = navMode && me != null && bearing != null && !meStale
    // Key-gated (AUDIT FIX 3b): four JNI property sets per recomposition for values that only
    // change on a mode/staleness flip.
    val meLayerKey = (if (navMode) 1 else 0) or (if (meStale) 2 else 0) or
        (if (showPuck) 4 else 0) or (if (me != null && bearing != null) 8 else 0)
    if (meLayerKey != lastMeLayerKey) {
        lastMeLayerKey = meLayerKey
        style.getLayer(ME_LAYER)?.setProperties(
            PropertyFactory.circleColor(if (meStale) "#9AA0A6" else "#4285F4"),
            PropertyFactory.visibility(if (showPuck) Property.NONE else Property.VISIBLE),
        )
        style.getLayer(ME_ARROW_LAYER)?.setProperties(
            PropertyFactory.iconImage(if (navMode) NAV_PUCK_IMG else ME_ARROW_IMG),
            PropertyFactory.visibility(if (me != null && bearing != null && !meStale && !puckOverlayOwnsArrow) Property.VISIBLE else Property.NONE),
        )
    }

    // AUDIT FIX 3c (2026-07-15): the preview pin only changes when a step is (de)selected -
    // value-gated, with the null-transitions still uploading (previewApplied distinguishes
    // "never applied" from "applied null" so a fresh style repopulates).
    if (!previewApplied || preview != lastAppliedPreview) {
        val previewFc = if (preview != null) {
            FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(preview.lng, preview.lat)))
        } else {
            FeatureCollection.fromFeatures(emptyList<Feature>())
        }
        style.getSourceAs<GeoJsonSource>(PREVIEW_SRC)?.setGeoJson(previewFc)
        lastAppliedPreview = preview
        previewApplied = true
    }
}

/** The route's dark outline (2026-10-03, Google's: a navy edge round its route line, day and night,
 *  which is what keeps the line legible where it crosses other roads and passes under bridges).
 *  One outline layer sits under the whole route group per piece ([ROUTE_OUTLINE_SUFFIX]), so an
 *  outline never crosses a fill. */
internal const val ROUTE_OUTLINE_SUFFIX = "-ol"
private const val ROUTE_OUTLINE_LIGHT = "#0e326a"
private const val ROUTE_OUTLINE_DARK = "#061a45"

/** Each side of the outline, dp. */
private const val ROUTE_OUTLINE_DP = 1.25
internal fun routeOutlineWidth(): Expression = realWidthCurve(ROUTE_BASE_STOPS, ROUTE_REAL_M, ROUTE_CAP_DP) { z ->
    -2.0 * ROUTE_OUTLINE_DP * ((z - 9.0) / 5.0).coerceIn(0.4, 1.0)
}

/** Transparent before [p] (the driven part), the outline color after it. */
internal fun routeOutlineGradient(p: Float, dark: Boolean): Expression =
    if (p >= 1f) Expression.step(
        Expression.lineProgress(), Expression.color(android.graphics.Color.TRANSPARENT),
        Expression.stop(0.9999f, Expression.color(android.graphics.Color.TRANSPARENT))
    )
    else routeGradient(
        p, android.graphics.Color.parseColor(if (dark) ROUTE_OUTLINE_DARK else ROUTE_OUTLINE_LIGHT), emptyList(),
        android.graphics.Color.TRANSPARENT
    )

/** Sets [props] on a route piece and keeps its outline in step: visibility and opacity are copied,
 *  the gradient is [outline] (the fill's own gradient is not an outline's). */
internal fun Style.routeSet(id: String, vararg props: org.maplibre.android.style.layers.PropertyValue<*>, outline: Expression? = null) {
    getLayer(id)?.setProperties(*props)
    val ol = getLayer(id + ROUTE_OUTLINE_SUFFIX) ?: return
    val copy = props.filter { it.name == "visibility" || it.name == "line-opacity" }.toMutableList()
    if (outline != null) copy += PropertyFactory.lineGradient(outline)
    if (copy.isNotEmpty()) ol.setProperties(*copy.toTypedArray())
}

/** Empties and hides the second copies of the route pieces (see ROUTE_CUT_SRC_B). */
private fun hideRouteCopiesB(style: Style) {
    for ((src, id) in arrayOf(
        ROUTE_CUT_SRC_B to ROUTE_CUT_LAYER_B, ROUTE_AHEAD_SRC_B to ROUTE_AHEAD_LAYER_B, ROUTE_TAIL_SRC_B to ROUTE_TAIL_LAYER_B,
    )) {
        style.getSourceAs<GeoJsonSource>(src)?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
        style.routeSet(id, PropertyFactory.visibility(Property.NONE))
    }
}
