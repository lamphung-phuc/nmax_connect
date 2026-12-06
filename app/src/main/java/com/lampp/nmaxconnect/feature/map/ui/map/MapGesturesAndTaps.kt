package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import android.graphics.RectF
import androidx.compose.runtime.State
import androidx.compose.ui.unit.Density
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng as MLLatLng
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.gestures.ShoveGestureDetector
import org.maplibre.android.gestures.StandardScaleGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

internal fun MapCanvasState.onMapReady(
    map: MapLibreMap,
    context: Context,
    mapTap: State<() -> Unit>,
    density: Density,
    parkingTap: State<() -> Unit>,
    markerTap: State<(Int) -> Unit>,
    savedPinTap: State<(Int) -> Unit>,
    selectAlt: State<(Int) -> Unit>,
    transitStopsNow: State<List<com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapStop>>,
    transitStopTap: State<(com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapStop) -> Unit>,
    ambientTap: State<(Int) -> Unit>,
    openPlaceTap: State<(com.lampp.nmaxconnect.feature.map.core.model.Place) -> Unit>,
    poiTap: State<(String, LatLng, String?) -> Unit>,
    addrLabelTap: State<(String, LatLng, String?) -> Unit>,
    longPress: State<(LatLng) -> Unit>,
    shapeTap: State<(Int, LatLng) -> Unit>,
    userPan: State<() -> Unit>,
    navModeHolder: State<Boolean>,
    navPanned: State<() -> Unit>,
    zoomOverride: State<(Boolean) -> Unit>,
    overlayState: State<(String) -> Unit>,
    mv: MapView,
    navFollowingHolder: State<Boolean>,
    cameraIdle: State<(LatLng) -> Unit>,
    mySpeedHolder: State<Float?>,
    viewport: State<(Double, Double, Double, Double, Double) -> Unit>,
    warmCtx: State<Pair<List<String>, Boolean>>,
    scaleChanged: State<(Double) -> Unit>,
    dpadHolder: State<MapDpadController?>,
    mapView: MapView,
    onCompassTapHolder: State<() -> Boolean>,
) {
    map.uiSettings.isLogoEnabled = false
    // Hide the bottom-left attribution "ⓘ" — open-tile attribution lives
    // in Settings → About instead, so the map stays clean (Google-style).
    map.uiSettings.isAttributionEnabled = false
    // Two-finger vertical drag tilts the map (3D ↔ flat), like Google. Enable it
    // explicitly so it can't be off, and lift the default ~60° cap to 70° so a
    // satisfying near-horizon 3D is reachable; browse-camera moves use
    // newLatLngZoom (which preserves pitch), so a tilt the user sets sticks.
    map.uiSettings.isTiltGesturesEnabled = true
    map.uiSettings.isRotateGesturesEnabled = true
    // Zoom and turn in one gesture, as on Google's map. MapLibre's defaults make each
    // shut the other out: a pinch recognized first disables rotation until the fingers
    // lift, and a rotation recognized first interrupts the pinch until its span has
    // changed by 75 dp. A pinch that came first asks more twist before the map turns
    // (TURN_START_PINCHING_DEG, the scale listener below), so a plain one stays put.
    map.uiSettings.isDisableRotateWhenScaling = false
    map.uiSettings.isIncreaseScaleThresholdWhenRotating = false
    // Two-finger tilt was nearly impossible to trigger (user 2026-07-11): stock
    // shove detection wants the fingers within 20 degrees of level. Widen the
    // accepted angle so a casual two-finger drag tilts. The START threshold stays
    // near stock (20 dp of vertical travel of the fingers' midpoint; stock is 16):
    // at 8 px, the wobble of a pinch's fingers settling started a tilt before the
    // pinch's 7 dp zoom threshold, and MapLibre makes tilt and zoom mutually
    // exclusive, so the pinch tilted instead of zooming (issue #627).
    runCatching {
        map.gesturesManager.shoveGestureDetector.maxShoveAngle = 55f
        map.gesturesManager.shoveGestureDetector.pixelDeltaThreshold = 20f * context.resources.displayMetrics.density
    }
    map.setMaxPitchPreference(70.0)
    // TILE LEVEL OF DETAIL on a tilted view (MapLibre 11.10+). Past the pitch threshold
    // the engine loads the far part of the view at lower zoom instead of every tile to
    // the horizon at full zoom. Its own threshold is 60 degrees and a drive runs at 55,
    // so the defaults never engage; 45 degrees with a one-tile full-detail radius and a
    // scale of 3 does. 4a, zoom strokes over a drive in San Francisco: 52 fps and 189
    // map requests with it off, 55 fps and 95 requests with it on, the near field the
    // same in screenshots. A zoom shift of -1 goes further (55 fps, 66 requests) but
    // drops the whole view a level: no buildings near the car. Dials: lodPitch
    // (degrees; 90 turns it off), lodRadius, lodScale, lodShift.
    runCatching {
        map.setTileLodPitchThreshold(Math.toRadians(com.lampp.nmaxconnect.feature.map.ui.AppTune.value("lodPitch", TILE_LOD_PITCH_DEG)))
        map.setTileLodMinRadius(com.lampp.nmaxconnect.feature.map.ui.AppTune.value("lodRadius", TILE_LOD_RADIUS))
        map.setTileLodScale(com.lampp.nmaxconnect.feature.map.ui.AppTune.value("lodScale", TILE_LOD_SCALE))
        map.setTileLodZoomShift(com.lampp.nmaxconnect.feature.map.ui.AppTune.value("lodShift", 0.0))
    }
    // Tap a labeled POI on the map to open it. (Named so the D-pad
    // controller's OK-at-crosshair runs the EXACT same resolution path;
    // docs/dpad.md.)
    val handleTap = handleTap@{ tapped: MLLatLng ->
        mapTap.value()
        val p = map.projection.toScreenLocation(tapped)
        // Generous hit radius (~16dp) so taps near a POI icon register —
        // a tight box made the bigger markers feel un-tappable.
        val r = density.density * 24f
        val feats = map.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r))

        // NEAREST-TO-FINGER, in screen pixels. queryRenderedFeatures returns render-stack
        // order, and every pick here used to take firstOrNull - so with the generous 48dp
        // hit box swallowing several icons at street zoom, "whichever the renderer listed
        // first" won, not the icon under the finger (user 2026-07-14, dense strip mall:
        // taps kept opening a neighbor even dead-on the right icon).
        fun screenDist2(f: Feature): Double {
            val pt = f.geometry() as? Point ?: return Double.MAX_VALUE
            val sp = map.projection.toScreenLocation(MLLatLng(pt.latitude(), pt.longitude()))
            val dx = (sp.x - p.x).toDouble()
            val dy = (sp.y - p.y).toDouble()
            return dx * dx + dy * dy
        }
        // The parking pin outranks everything — it's a single deliberate object.
        if (map.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r), PARKING_LAYER).isNotEmpty()) {
            parkingTap.value()
            return@handleTap true
        }
        // Our own search-result pins take priority over basemap POI labels.
        val pin = feats.filter { it.hasProperty(MARKER_INDEX_PROP) }.minByOrNull(::screenDist2)
        if (pin != null) {
            markerTap.value(pin.getNumberProperty(MARKER_INDEX_PROP).toInt())
            return@handleTap true
        }
        // A saved-place pin (issue #171): a deliberate user object, opens its place.
        val savedHit = map.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r), SAVED_LAYER)
            .filter { it.hasProperty(SAVED_INDEX_PROP) }.minByOrNull(::screenDist2)
        if (savedHit != null) {
            savedPinTap.value(savedHit.getNumberProperty(SAVED_INDEX_PROP).toInt())
            return@handleTap true
        }
        // A canonical GTFS stop icon (Transitous layer): opens the stop's board directly
        // by stop id, no name resolution at all. It COMPETES BY DISTANCE with the
        // businesses below rather than outranking them (user 2026-09-18): a stop icon
        // anywhere in the 48dp box used to win outright, so a fuel station on a corner
        // with a stop beside it opened the departures board however dead-on the tap was.
        // The same lesson the ambient dots taught, applied to the third layer.
        val gtfsStop = feats.filter { it.hasProperty(TRANSIT_STOP_INDEX_PROP) }.minByOrNull(::screenDist2)
        // Ambient Google POIs and NAMED basemap POIs are the same kind of thing at street
        // zoom - two interleaved layers of businesses - so they compete by DISTANCE, not by
        // class: the old absolute priority let an ambient DOT (a few px wide, all but
        // invisible) anywhere in the box steal a tap landed dead on a basemap icon. The
        // nearest candidate across both wins; ambient still carries its richer data when
        // it IS the nearest. (Handled below, after the alternate-route check, so a route
        // pick keeps its priority.)
        // WHAT YOU TOUCHED WINS (user 2026-09-18: tapping a supermarket kept opening a
        // coin machine, a coffee counter inside it, or the brand's fuel station). Two
        // things were wrong with ranking the box's contents by distance to the feature's
        // POINT. A place icon is a teardrop anchored at its TIP, so the blob you aim at
        // sits ~40 px above the point the distance is measured to, while a tenant DOT is
        // drawn on its own point - so a dot meters away routinely measured nearer to the
        // finger than the icon under it. And a 4 px dot had the same claim as a 60 px
        // labeled pin. A rendered query at the finger's own pixel asks MapLibre what is
        // actually DRAWN there, icons only; when something is, nothing else can win.
        val tapStyle = map.style
        val bizIconLayers = if (tapStyle == null) emptyList() else (
            listOf(AMBIENT_LAYER) +
                tapStyle.layers.map { l -> l.id }.filter { id -> id.startsWith("map-places-") && !id.startsWith("map-places-dots-") } +
                OSM_POI_LAYERS
            ).filter { id -> tapStyle.getLayer(id) != null }
        val underFinger = if (bizIconLayers.isEmpty()) emptyList() else
            runCatching { map.queryRenderedFeatures(p, *bizIconLayers.toTypedArray()) }.getOrNull().orEmpty()
        // Dots stay tappable, and so does a tap a hair off an icon: the pixel answer is
        // used only when it actually holds a named place, otherwise the old box rules run.
        val bizPool = underFinger.takeIf { u ->
            u.any { f ->
                f.geometry() is Point &&
                    sequenceOf("name", "name:latin", "name:en").any { k ->
                        f.hasProperty(k) && !f.getStringProperty(k).isNullOrBlank()
                    }
            }
        } ?: feats
        val amb = bizPool.filter { it.hasProperty(AMBIENT_INDEX_PROP) }.minByOrNull(::screenDist2)
        // Tap a grayed alternate route line to switch to it (Google-style).
        val altHit = map.queryRenderedFeatures(
            RectF(p.x - r, p.y - r, p.x + r, p.y + r), ROUTE_BUBBLE_LAYER, ALT_ROUTE_LAYER,
        ).firstOrNull { it.hasProperty(ALT_INDEX_PROP) }
        if (altHit != null) {
            selectAlt.value(altHit.getNumberProperty(ALT_INDEX_PROP).toInt())
            return@handleTap true
        }
        // POIs are named Points; some only carry name:latin/name:en, so
        // try those too — more icons become directly tappable that way.
        fun nameOf(f: Feature): String? = sequenceOf("name", "name:latin", "name:en")
            .firstOrNull { f.hasProperty(it) && !f.getStringProperty(it).isNullOrBlank() }
            ?.let { f.getStringProperty(it) }
        val hit = bizPool
            .filter {
                it.geometry() is Point && nameOf(it) != null &&
                    !it.hasProperty(AMBIENT_INDEX_PROP) && !it.hasProperty(MARKER_INDEX_PROP) &&
                    !it.hasProperty(TRANSIT_STOP_INDEX_PROP)
            }
            .minByOrNull(::screenDist2)
        // The stop wins only when it really is the icon under the finger.
        val business = listOfNotNull(amb, hit).minByOrNull(::screenDist2)
        if (gtfsStop != null && (business == null || screenDist2(gtfsStop) < screenDist2(business))) {
            transitStopsNow.value.getOrNull(gtfsStop.getNumberProperty(TRANSIT_STOP_INDEX_PROP).toInt())
                ?.let { st -> transitStopTap.value(st); return@handleTap true }
        }
        // The BUSINESS pick: ambient vs basemap POI by distance to the finger (see above).
        if (amb != null && (hit == null || screenDist2(amb) <= screenDist2(hit))) {
            ambientTap.value(amb.getNumberProperty(AMBIENT_INDEX_PROP).toInt())
            return@handleTap true
        }
        if (hit != null && hit.hasProperty("src") && hit.getStringProperty("src") == "overture") {
            // An open-places feature: seed the sheet from the tile's own attributes so it
            // reads offline, then let the VM correlate it to Google's listing.
            val pt = hit.geometry() as Point
            fun prop(k: String) = if (hit.hasProperty(k)) hit.getStringProperty(k)?.takeIf { it.isNotBlank() && it != "null" } else null
            val place = com.lampp.nmaxconnect.feature.map.core.model.Place(
                id = "overture:" + (prop("id") ?: nameOf(hit)!!.hashCode().toString()),
                // The baked English name for a Latin-script UI (what the label showed);
                // it is also what Google answers with under hl=en, so the lookup agrees.
                name = (if (uiWantsLatinLabels()) prop("name_en") else null) ?: nameOf(hit)!!,
                location = LatLng(pt.latitude(), pt.longitude()),
                category = prop("class"),
                // The street line plus the tile's `loc` (city, region, postcode), baked
                // apart because the bake joins on the street line (2026-09-22).
                address = listOfNotNull(prop("addr"), prop("loc")).joinToString(", ").ifBlank { null },
                phone = prop("phone"),
                website = prop("website"),
                // `hours` (OSM opening_hours syntax, baked from AllThePlaces for chain
                // rows) as Google-style day lines so the sheet shows them and computes
                // open/closed offline; the raw string when the syntax is exotic.
                hours = com.lampp.nmaxconnect.feature.map.core.util.OsmHours.lines(prop("hours")),
            )
            openPlaceTap.value(place)
            return@handleTap true
        }
        if (hit != null) {
            val pt = hit.geometry() as Point
            // The POI's kind (OMT subclass, e.g. "bus_stop"/"station", else class) tells
            // onPoiTap whether it's a transit stop, so it can resolve to the STOP rather than
            // the road junction its intersection-name would otherwise search to (issue #71).
            val kind = hit.getStringProperty("subclass") ?: hit.getStringProperty("class")
            poiTap.value(nameOf(hit)!!, LatLng(pt.latitude(), pt.longitude()), kind)
            return@handleTap true
        }
        val box = RectF(p.x - r, p.y - r, p.x + r, p.y + r)
        // A tapped HOUSE-NUMBER label — the basemap `map-housenumber` (OSM addr:housenumber)
        // or the streamed address overlay (`map-addr-*`). Snap the pin to that LABEL'S OWN
        // point, not the finger, so tapping "5611" resolves to 5611's address instead of a
        // fuzzy reverse-geocode of wherever the tap landed. The reverse-geocode at that exact
        // point returns the house (offline: nearest mapped house ≤60 m == this one).
        val addrLayers = (
            sequenceOf("map-housenumber") +
                (
                    map.style?.layers?.asSequence()?.map { it.id }?.filter { it.startsWith("map-addr-") }
                        ?: emptySequence()
                    )
            ).toList().toTypedArray()
        val addrHit = if (addrLayers.isNotEmpty()) {
            // Nearest number to the finger, not render order — two house numbers can share
            // the 48dp box on adjacent townhomes.
            map.queryRenderedFeatures(box, *addrLayers).filter { it.geometry() is Point }
                .minByOrNull(::screenDist2)
        } else null
        if (addrHit != null) {
            val pt = addrHit.geometry() as Point
            val num = when {
                addrHit.hasProperty("housenumber") -> addrHit.getStringProperty("housenumber")
                addrHit.hasProperty("number") -> addrHit.getStringProperty("number")
                else -> null
            }
            if (!num.isNullOrBlank()) {
                // The map's OWN street at this label (issue #231): Google's reverse
                // geocode snaps to the nearest ADDRESSABLE point, which around corners
                // is routinely the wrong road - the tapped number then got composed
                // onto a street the point isn't on. Hand the VM the nearest tile
                // street so it can veto a mismatched geocode street.
                val street = nearestStreetName(map, pt.latitude(), pt.longitude())
                addrLabelTap.value(num, LatLng(pt.latitude(), pt.longitude()), street)
            } else {
                longPress.value(LatLng(pt.latitude(), pt.longitude()))
            }
            return@handleTap true
        }
        // An unnamed POI icon (has a class but no name — an apartment
        // gym, an unnamed park/playground, …) used to be a dead tap.
        // Reverse-geocode the spot to a pin + address, like a long-press.
        if (feats.any { it.geometry() is Point && it.hasProperty("class") }) {
            longPress.value(LatLng(tapped.latitude, tapped.longitude))
            return@handleTap true
        }
        // A tapped BUILDING footprint — OSM basemap fill (`building`/`building-3d`) or the
        // streamed footprint overlay (`map-ovl-*`). Makes a plain house/business building
        // tappable, not only long-pressable: the finger is inside the polygon so reverse-
        // geocoding the tapped point returns that building's address. Empty land has no
        // footprint here, so it falls through to `false` and only a long-press drops a raw
        // coordinate pin there (as before).
        // A custom map's line or area (issue #669): its own sheet. After every place and
        // pin above, before the building under it. A line wins over the area it crosses.
        if (map.style?.getLayer(SHAPES_LINE) != null) {
            val hit = map.queryRenderedFeatures(box, SHAPES_LINE).firstOrNull { it.geometry() is LineString }
                ?: map.queryRenderedFeatures(p, SHAPES_FILL).firstOrNull()
            val idx = hit?.getNumberProperty("idx")?.toInt()
            if (idx != null) {
                shapeTap.value(idx, LatLng(tapped.latitude, tapped.longitude))
                return@handleTap true
            }
        }
        val bldgLayers = (
            sequenceOf("building", "building-3d") +
                (
                    map.style?.layers?.asSequence()?.map { it.id }?.filter { it.startsWith("map-ovl-") }
                        ?: emptySequence()
                    )
            ).toList().toTypedArray()
        if (map.queryRenderedFeatures(box, *bldgLayers).isNotEmpty()) {
            longPress.value(LatLng(tapped.latitude, tapped.longitude))
            return@handleTap true
        }
        false
    }
    map.addOnMapClickListener { handleTap(it) }
    // Only flag camera settling when the user dragged the map (not
    // our own programmatic framing) → drives "Search this area".
    map.addOnCameraMoveStartedListener { reason ->
        gestureMove[0] = reason ==
            MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE
        if (gestureMove[0]) MapPerf.gesture()
        // The user grabbing the map is a signal in its own right — MapScreen uses it
        // to drop the results sheet down out of the way (Google's behavior).
        // A PINCH (or two-finger tilt) is NOT that signal: zooming while the free-drive
        // follow is tracking you must keep tracking, just at the new zoom (user
        // 2026-07-17 — same pan-vs-pinch split nav's onMove listener makes). By the
        // time the camera first moves, onScaleBegin/onShoveBegin has set the flag —
        // the ordering the nav listener already relies on. gestureMove stays set
        // either way so "Search this area" still keys off a zoom change.
        if (gestureMove[0] && !scaling[0] && !shoving[0] && twoFingerMove[0] == 0f) userPan.value()
    }
    // Tell a PAN from a PINCH during nav (the move-started reason can't): a pan
    // detaches the follow-camera so you can look around (the Re-center button
    // reattaches it), but a PINCH keeps following — it just changes the zoom you're
    // followed at. While actively pinching, `scaling` suppresses the follow animation
    // so it can't fight your fingers; on release we adopt your zoom as the override.
    map.addOnMoveListener(object : MapLibreMap.OnMoveListener {
        override fun onMoveBegin(detector: MoveGestureDetector) {
            twoFingerMove[0] = if (detector.pointersCount >= 2) 1f else 0f
            twoFingerMove[1] = 0f
        }

        // Detach on a genuine PAN — decided in onMove, NOT onMoveBegin: by the time
        // onMove fires, onScaleBegin has already set `scaling` for a pinch, so a pinch's
        // incidental translation isn't mistaken for a pan (that misread is what made the
        // camera detach + stop tracking the instant you zoomed). A pan drops the pinch
        // zoom too, so a later Re-center returns to auto-zoom. navPanned is idempotent.
        override fun onMove(detector: MoveGestureDetector) {
            // A shove's incidental translation must not read as a pan either (same
            // misread the scaling guard fixes for pinch) - it detached the camera the
            // moment a two-finger tilt started.
            // Two fingers: a pan only once they have gone farther than a tilt needs to
            // begin without one beginning. Since the tilt threshold went to 20 dp
            // (#627) the move started first, and every tilt dropped the follow.
            if (twoFingerMove[0] != 0f) {
                if (scaling[0] || shoving[0]) return
                twoFingerMove[1] += kotlin.math.hypot(detector.lastDistanceX, detector.lastDistanceY)
                if (twoFingerMove[1] < TWO_FINGER_PAN_DP * context.resources.displayMetrics.density) return
                twoFingerMove[0] = 0f
                if (!navModeHolder.value) userPan.value()
            }
            if (navModeHolder.value && !scaling[0] && !shoving[0]) {
                overviewLive[0] = false
                navPanned.value()
                navUserZoom[0] = Double.NaN
                zoomOverride.value(false)
            }
        }
        override fun onMoveEnd(detector: MoveGestureDetector) { twoFingerMove[0] = 0f }
    })
    // Turning the map by hand is taking the camera: the browse follow lets go (it would
    // ease the bearing straight back). The two-finger wait above no longer does it.
    val turnEnded = booleanArrayOf(false)
    map.addOnRotateListener(object : MapLibreMap.OnRotateListener {
        override fun onRotateBegin(detector: org.maplibre.android.gestures.RotateGestureDetector) {
            if (!navModeHolder.value) userPan.value()
        }
        override fun onRotate(detector: org.maplibre.android.gestures.RotateGestureDetector) {}

        // Checked once the camera rests (the idle listener below), because the
        // turn's fling runs on after this call.
        override fun onRotateEnd(detector: org.maplibre.android.gestures.RotateGestureDetector) {
            turnEnded[0] = !navModeHolder.value
        }
    })
    map.addOnScaleListener(object : MapLibreMap.OnScaleListener {
        override fun onScaleBegin(detector: StandardScaleGestureDetector) {
            scaling[0] = true
            overviewLive[0] = false
            browseZoomGoal[0] = Double.NaN // fingers beat a pending locate-tap zoom
            val turn = map.gesturesManager.rotateGestureDetector
            if (!turn.isInProgress) turn.angleThreshold = TURN_START_PINCHING_DEG
        }

        // Capture the zoom CONTINUOUSLY (not only on end) so the override is set even
        // if the end callback is missed; we keep FOLLOWING at it and never detach.
        override fun onScale(detector: StandardScaleGestureDetector) {
            if (navModeHolder.value) {
                val cp = map.cameraPosition
                navUserZoom[0] = cp.zoom
                zoomOverride.value(true)
                // Flatten as the pinch zooms out, while it is happening: the ticker
                // stands aside during a gesture, and a tilted view of a whole city is
                // what stalls (navTiltCap).
                val cap = navTiltCap(cp.zoom)
                if (cp.tilt > cap + 0.5) runCatching {
                    map.moveCamera(CameraUpdateFactory.tiltTo(cap))
                    navTiltEase[0] = cap
                }
            }
        }
        override fun onScaleEnd(detector: StandardScaleGestureDetector) {
            if (navModeHolder.value) {
                navUserZoom[0] = map.cameraPosition.zoom
                zoomOverride.value(true)
            }
            scaling[0] = false
            map.gesturesManager.rotateGestureDetector.angleThreshold = TURN_START_DEG
        }
    })
    // Two-finger TILT (shove). Without this the nav ticker kept writing its own tilt
    // every frame and the gesture jittered and lost (user 2026-07-15). The shove flag
    // makes the ticker step aside like a pinch, and the resulting tilt sticks as an
    // override the same way a pinch zoom does. Cleared when nav ends.
    map.addOnShoveListener(object : MapLibreMap.OnShoveListener {
        override fun onShoveBegin(detector: ShoveGestureDetector) {
            shoving[0] = true
            if (!navModeHolder.value) {
                // The compass is the way back to flat, so it shows while a tilt is held.
                map.uiSettings.setCompassFadeFacingNorth(false)
                browseZoomGoal[0] = Double.NaN
                // Cancel an owned locate flight before handing the camera to the fingers.
                map.cancelTransitions()
                browseUserTilt[0] = map.cameraPosition.tilt
            }
        }
        override fun onShove(detector: ShoveGestureDetector) {
            if (navModeHolder.value) {
                navUserTilt[0] = map.cameraPosition.tilt
                zoomOverride.value(true)
            } else {
                browseUserTilt[0] = map.cameraPosition.tilt
            }
        }
        override fun onShoveEnd(detector: ShoveGestureDetector) {
            if (navModeHolder.value) {
                navUserTilt[0] = map.cameraPosition.tilt
                zoomOverride.value(true)
            } else {
                // A few degrees is a pinch's wobble, not a chosen angle: back to automatic.
                val t = map.cameraPosition.tilt
                browseUserTilt[0] = if (t < BROWSE_TILT_KEEP_MIN_DEG) Double.NaN else t
                if (browseUserTilt[0].isNaN()) map.uiSettings.setCompassFadeFacingNorth(true)
            }
            shoving[0] = false
        }
    })
    // Coarse (pos+zoom) key of the last overlay-gate decision, so a settle that didn't move
    // the view meaningfully doesn't re-run the full-screen queryRenderedFeatures. The idle
    // listener can fire many times a second when something nudges the camera.
    // The MS building-footprint overlay gate. Layers are born HIDDEN; this decides when
    // they may show: grid-sample OSM building coverage and reveal MS only where OSM is
    // genuinely sparse (the overlay's whole point), keep it hidden where OSM covers the
    // view (it would be occluded overdraw + offset outlines peeking through).
    // Runs from TWO triggers sharing ovlGateKey (composable-scoped so the layer-creation
    // effect can invalidate it):
    //  1. camera idle - the view moved; coarse pos/zoom key skips no-op settles.
    //  2. map DID-BECOME-IDLE (all tiles finished rendering) - key force-cleared first.
    //     The verdict depends on OSM tiles that stream in AFTER the camera stops; judging
    //     early and caching that judgment was the "MS paints first, gets pulled away
    //     later" bug (user 2026-07-17): the idle-time query saw zero OSM coverage, chose
    //     VISIBLE, and the key-skip then blocked the correction once tiles arrived.
    // HARD LESSON (vc2909, "1 fps in a mapped suburb", user 2026-07-17): this map's idle events
    // fire ~every 16ms (the puck/render loop keeps nudging it - measured via logcat),
    // and queryRenderedFeatures is a SYNCHRONOUS main-thread→render-thread round trip
    // (audit fix 11). Wiring "re-query on every rendered-idle" therefore ran dozens of
    // blocking IPCs per frame and froze weak phones. The gate must be EVENT-MARKED but
    // TIME-BOUND: events only set a dirty flag; the probing itself runs at most once
    // per OVL_GATE_MIN_GAP_MS no matter how chatty the events are.
    // Self-reference holder so the floor-blocked path can schedule a deferred retry of
    // the gate itself (a val lambda can't name itself).
    val idleEvents = intArrayOf(0) // camera-idle callbacks, counted for the MapFps line
    val idleWork = arrayOfNulls<() -> Unit>(1)
    val idleTrail = arrayOfNulls<Runnable>(1)
    val idleWorkAt = longArrayOf(0L)
    val ovlGateRef = arrayOfNulls<() -> Unit>(1)
    val ovlRetryPending = booleanArrayOf(false)
    val runOvlGate = {
        runCatching {
            val zoomNow = map.cameraPosition.zoom
            val style = map.style
            // Buildings + the overlay only draw at z16+ (Google-like close zoom). Below
            // that the query can't change anything - bail before any probing. While
            // NAVIGATING it probes once per cell the car enters (the follow camera moves
            // every frame, and probing on every render event stalled the drive every 1.2 s).
            val navNow = navModeHolder.value
            if (style == null || zoomNow < 16.0) {
                if (ovlGateKey[0] != "off") { overlayState.value("none"); ovlGateKey[0] = "off" }
                return@runCatching
            }
            // Ids, not the layer objects: the probe below runs over the next dozen
            // frames, and a style swap in between leaves objects of a style that is gone.
            val ovl = style.layers.filter { it.id.startsWith("map-ovl-") }.map { it.id }
            if (ovl.isEmpty()) {
                if (ovlGateKey[0] != "none") { overlayState.value("none"); ovlGateKey[0] = "none" }
                return@runCatching
            }
            // Re-probe only when the view moved meaningfully (~500 m / a zoom level) OR
            // a render finished since the last verdict (tiles that arrived after the
            // camera stopped can change it) - and NEVER more often than the time floor.
            // The floor holds while navigating too (2026-10-03): the nav branch used to
            // skip it, and a user panning around in a drive crossed a new cell on nearly
            // every drag, so every pan end ran the probes (4a: one 70-160 ms run per
            // drag, 57 in a minute of panning).
            val now = android.os.SystemClock.elapsedRealtime()
            if (ovlProbeRun[0] != null) return@runCatching // a sequence is in flight
            if (now - ovlLastEval[0] < OVL_GATE_MIN_GAP_MS) {
                // Don't just drop a floor-blocked call: on a fully idle map (no puck
                // animation nudging renders) there may be NO later event to retry it,
                // and an uncommitted verdict then sticks forever - Elwood's reveal
                // never ran and the fill never appeared. One deferred retry at floor
                // expiry keeps the bound AND guarantees eventual evaluation.
                if (!ovlRetryPending[0]) {
                    ovlRetryPending[0] = true
                    mv.postDelayed({
                        ovlRetryPending[0] = false
                        ovlGateRef[0]?.invoke()
                    }, OVL_GATE_MIN_GAP_MS - (now - ovlLastEval[0]) + 50)
                }
                return@runCatching
            }
            // In a drive, only while the camera follows the car: a detached camera is
            // the user's pan, and hiding is always safe at once; the drive's timer
            // probes again once the camera is back on the car.
            if (navNow && !navFollowingHolder.value) return@runCatching
            val c = map.cameraPosition.target
            val key = if (c == null) "?" else "${(c.latitude * 200).toInt()}/${(c.longitude * 200).toInt()}/${if (navNow) "nav" else zoomNow.toInt().toString()}"
            // While navigating the verdict is taken once per ~550 m cell (the key),
            // whatever has rendered since: the camera never rests, so "dirty" is always true.
            if (key == ovlGateKey[0] && (navNow || !ovlDirty[0])) return@runCatching
            ovlGateKey[0] = key
            ovlDirty[0] = false
            ovlLastEval[0] = now
            // Grid-sample OSM building COVERAGE (area), not feature count: OSM tiles
            // merge dense blocks into a few giant polygons (Manhattan read as "2
            // features = sparse"), but a merged blob still covers every probe point
            // beneath it. 12 points is plenty for a hide/show verdict, and each probe is
            // a blocking IPC, so fewer is a feature. The flat `building` fill renders
            // z16-24 and is toggle-independent (building-3d can be switched off by the
            // 3D setting / nav / satellite), so it carries the signal.
            // ONE POINT PER FRAME (2026-10-03): the 12 probes used to run back to back,
            // and every run was the single largest main-thread stall of a drive (4a:
            // 45-193 ms, each followed by a 50-150 ms frame). Spread over 12 animation
            // frames each probe is one short wait (a few ms) and the verdict lands
            // 200 ms later, which nothing waits for.
            val dm = context.resources.displayMetrics
            val w = dm.widthPixels.toFloat(); val h = dm.heightPixels.toFloat()
            val cols = 3; val rows = 4; val r = 6f
            val points = ArrayList<FloatArray>(cols * rows)
            for (ix in 1..cols) for (iy in 1..rows) points += floatArrayOf(w * ix / (cols + 1), h * iy / (rows + 1))
            val hits = intArrayOf(0); val idx = intArrayOf(0)
            val step = object : Runnable {
                override fun run() {
                    val ok = runCatching {
                        if (map.style?.isFullyLoaded != true) return@runCatching false
                        val px = points[idx[0]][0]; val py = points[idx[0]][1]
                        if (map.queryRenderedFeatures(RectF(px - r, py - r, px + r, py + r), "building", "building-3d").isNotEmpty()) hits[0]++
                        idx[0]++
                        true
                    }.getOrDefault(false)
                    if (!ok) { ovlProbeRun[0] = null; ovlGateKey[0] = ""; return } // style gone: re-evaluate later
                    if (idx[0] < points.size) { mv.postOnAnimation(this); return }
                    ovlProbeRun[0] = null
                    val cover = hits[0].toFloat() / points.size
                    val osmDense = cover >= com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore.latest.tune("overlayCoverFrac", OSM_COVER_FRAC.toDouble()).toFloat()
                    val want = if (osmDense) Property.NONE else Property.VISIBLE
                    if (want == Property.VISIBLE && !ovlRenderSettled[0] && !navNow) {
                        // Never REVEAL off a possibly-empty render: a "sparse" verdict before the
                        // OSM tiles finish is indistinguishable from a real gap, and acting on it
                        // is the NYC arrival flash (MS paints for ~3s, then gets yanked). Hiding
                        // is always safe immediately; revealing waits for a finished render.
                        // Un-commit the verdict so the next eligible tick re-evaluates.
                        ovlGateKey[0] = ""
                        ovlDirty[0] = true
                    } else {
                        val now = map.style
                        if (now == null || now !== style || !now.isFullyLoaded) { ovlGateKey[0] = ""; return } // another style: ask again on it
                        runCatching {
                            ovl.forEach { id -> now.getLayer(id)?.let { if (it.visibility.value != want) it.setProperties(PropertyFactory.visibility(want)) } }
                        }
                        overlayState.value(if (osmDense) "hidden" else "drawing")
                    }
                    android.util.Log.d("MapOverlay", "osmCover=${"%.2f".format(cover)} (${hits[0]}/${points.size}) dense=$osmDense settled=${ovlRenderSettled[0]} z=${"%.1f".format(zoomNow)}")
                }
            }
            ovlProbeRun[0] = step
            mv.postOnAnimation(step)
        }
        Unit
    }
    ovlGateRef[0] = runOvlGate
    ovlGateHook[0] = runOvlGate
    map.addOnCameraIdleListener {
        idleEvents[0]++
        // A turn that comes to rest within a few degrees of north was a pinch's wobble:
        // back to north, as a slight tilt is dropped. A pinch can turn the map, and
        // without this a sloppy one left it 5 degrees off for good.
        if (turnEnded[0]) {
            turnEnded[0] = false
            val b = map.cameraPosition.bearing.mod(360.0)
            val off = minOf(b, 360.0 - b)
            if (!navModeHolder.value && off > 0.05 && off <= BROWSE_TURN_KEEP_MIN_DEG) {
                runCatching { map.animateCamera(CameraUpdateFactory.bearingTo(0.0), 180) }
            }
        }
        if (gestureMove[0]) {
            gestureMove[0] = false
            map.cameraPosition.target?.let { t ->
                cameraIdle.value(LatLng(t.latitude, t.longitude))
            }
        }
        // MapLibre reports idle after EVERY moveCamera, so while a ticker follows the
        // car this listener runs every frame (MapFps idle=60, 4a 2026-10-02). The work
        // below (the view model's viewport pass reads region files on the main thread,
        // the overlay gate lists every layer) runs at most once per IDLE_WORK_GAP_MS
        // while the camera keeps moving, and once IDLE_WORK_TRAIL_MS after it stops.
        idleTrail[0]?.let { mv.removeCallbacks(it) }
        val sinceWork = android.os.SystemClock.elapsedRealtime() - idleWorkAt[0]
        if (sinceWork < IDLE_WORK_GAP_MS) {
            val trail = Runnable { idleTrail[0] = null; idleWork[0]?.invoke() }
            idleTrail[0] = trail
            mv.postDelayed(trail, IDLE_WORK_TRAIL_MS)
            return@addOnCameraIdleListener
        }
        idleWork[0]?.invoke()
    }
    idleWork[0] = {
        idleWorkAt[0] = android.os.SystemClock.elapsedRealtime()
        // Keep the VM's "area you're viewing" current so the offline
        // download can be triggered from Settings, not a map FAB.
        val b = map.projection.visibleRegion.latLngBounds
        // A filter change re-lays out every basemap tile, and in a drive the view
        // reaches the box's edge every few hundred meters. The box waits for the car
        // to be slow: nobody reads house numbers at speed, and the relayout is a
        // dropped frame under a moving map.
        if (!(navModeHolder.value && (mySpeedHolder.value ?: 0f) > HOUSE_NUMBER_NAV_MAX_MPS)) restrictHouseNumbers(map, b, houseNumberBox)
        viewport.value(
            b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast,
            map.cameraPosition.zoom,
        )
        // The point at the middle of the screen, for "Where the map opens". The box
        // above is off-center on a tilted map and the camera target under a sheet.
        runCatching { map.projection.fromScreenLocation(android.graphics.PointF(map.width / 2f, map.height / 2f)) }.getOrNull()?.let { c ->
            com.lampp.nmaxconnect.feature.map.ui.StartCamera.of(c.latitude, c.longitude, map.cameraPosition.zoom)?.let {
                com.lampp.nmaxconnect.feature.map.ui.StartView.live = it
            }
        }
        runOvlGate()
        // Idle building warm-up: schedule after a beat of stillness; any camera move
        // cancels it (the move-started listener below).
        warmPending[0]?.let { warmHandler.removeCallbacks(it) }
        val warmRun = Runnable {
            val (overlays, naving) = warmCtx.value
            val z = map.cameraPosition.zoom
            val t = map.cameraPosition.target
            if (naving || overlays.isEmpty() || t == null || z < 13.5 || z >= 15.9) return@Runnable
            // One warm per ~2 km bucket so sitting still doesn't re-render, and a
            // revisit later in the session is already cached anyway.
            val bucket = (Math.round(t.latitude / 0.02) shl 20) xor Math.round(t.longitude / 0.02)
            if (!warmDoneBuckets.add(bucket)) return@Runnable
            val sources = ArrayList<String>()
            val layers = ArrayList<String>()
            overlays.forEachIndexed { i, uri ->
                // A streamed archive through Map's reader, as on the map (overlaySource); one whose
                // header is not in memory yet is left out of this warm-up.
                val src = if (com.lampp.nmaxconnect.feature.map.offline.StreamedPmtiles.serves(uri)) com.lampp.nmaxconnect.feature.map.offline.StreamedPmtiles.sourceJson(uri) ?: return@forEachIndexed
                else "{\"type\":\"vector\",\"url\":\"$uri\"}"
                sources += "\"warm$i\":$src"
                layers += "{\"id\":\"warm$i\",\"type\":\"fill\",\"source\":\"warm$i\",\"source-layer\":\"building\",\"paint\":{\"fill-color\":\"#000000\"}}"
            }
            if (sources.isEmpty()) return@Runnable
            val styleJson = "{\"version\":8,\"sources\":{${sources.joinToString(",")}},\"layers\":[${layers.joinToString(",")}]}"
            runCatching {
                warmSnapshotter[0]?.cancel()
                val snap = org.maplibre.android.snapshotter.MapSnapshotter(
                    context,
                    org.maplibre.android.snapshotter.MapSnapshotter.Options(768, 768)
                        .withStyleJson(styleJson)
                        .withCameraPosition(
                            org.maplibre.android.camera.CameraPosition.Builder()
                                .target(t).zoom(16.2).build(),
                        ),
                )
                warmSnapshotter[0] = snap
                android.util.Log.d("MapWarm", "warming buildings z16 at bucket=$bucket overlays=${overlays.size}")
                snap.start(
                    { warmSnapshotter[0] = null; android.util.Log.d("MapWarm", "warm done") },
                    { warmSnapshotter[0] = null; android.util.Log.d("MapWarm", "warm failed: $it") },
                )
            }
        }
        warmPending[0] = warmRun
        warmHandler.postDelayed(warmRun, 2500)
        Unit
    }
    // A finished render means tiles may have arrived after the camera stopped - the
    // verdict could be stale. ONLY mark dirty here (never probe): this event can fire
    // per frame, and probing from it is what froze the P4a. The next camera-idle tick
    // (also ~constant) runs the gate once the time floor allows. renderSettled arms the
    // gate's REVEAL path - before the first finished render a "sparse" verdict is just
    // unloaded tiles, and revealing on it is the arrival flash.
    // FRAME PROBE (2026-09-18). gfxinfo counts the Compose chrome and is blind to the
    // map, which draws on its own GL thread in a SurfaceView, so a pan that stutters
    // visibly can report zero janky frames. MapLibre's own end-of-frame callback is the
    // real signal. Off unless asked for, and asked for WITHOUT touching the user's
    // settings: `adb shell setprop debug.map.fps true` (same escape hatch as
    // debug.map.lowram), then read logcat MapFps.
    val fpsProbeOn = runCatching {
        @Suppress("PrivateApi")
        val m = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
        (m.invoke(null, "debug.map.fps") as? String).orEmpty()
    }.getOrDefault("") == "true"
    // Always on, a counter per frame: the trip recorder's map frame rate (MapPerf).
    mv.addOnDidFinishRenderingFrameListener { fully, _, _ -> MapPerf.mapFrame(fully) }
    if (fpsProbeOn) {
        var frames = 0
        var since = android.os.SystemClock.elapsedRealtime()
        var zLo = 99.0; var zHi = 0.0; var b0 = Double.NaN; var b1 = Double.NaN
        // A count per second hides what the eye sees: 55 frames with three 100 ms holes
        // reads "55 fps" and looks like stutter. So the gaps are logged too.
        var lastFrame = 0L; var worst = 0L; var over33 = 0; var over50 = 0
        mv.addOnDidFinishRenderingFrameListener { _, _, _ ->
            frames++
            android.os.SystemClock.elapsedRealtime().let { t ->
                if (lastFrame != 0L) { val g = t - lastFrame; if (g > worst) worst = g; if (g > 33) over33++; if (g > 50) over50++ }
                lastFrame = t
            }
            mapRef?.cameraPosition?.let { cp ->
                zLo = minOf(zLo, cp.zoom); zHi = maxOf(zHi, cp.zoom)
                if (b0.isNaN()) b0 = cp.bearing
                b1 = cp.bearing
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - since >= 1000) {
                // Zoom range and bearing change in the second: a dip that lines up with a
                // whole-level zoom crossing or a turn reads straight off the log.
                android.util.Log.d("MapFps", "${frames * 1000L / (now - since)} fps ($frames frames) z=%.2f-%.2f brg %.0f>%.0f idle=%d worst=%dms slow33=%d slow50=%d".format(zLo, zHi, b0, b1, idleEvents[0], worst, over33, over50))
                worst = 0; over33 = 0; over50 = 0
                idleEvents[0] = 0
                frames = 0
                since = now
                zLo = 99.0; zHi = 0.0; b0 = Double.NaN
            }
        }
        // LAYER BISECT (2026-09-23), same opt-in as the probe: `adb shell setprop
        // debug.map.hide "<tokens>"` hides every layer whose id starts with a token, or
        // whose TYPE is named as `type:symbol` / `type:fill-extrusion` / `type:line` ...;
        // an empty value restores them. Polled every 2 s; restores on change.
        val bisectHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val hidden = mutableListOf<String>()
        var lastSpec = ""
        var lastCam = ""
        val spinRate = doubleArrayOf(0.0)
        val poll = object : Runnable {
            override fun run() {
                val spec = runCatching {
                    @Suppress("PrivateApi")
                    val m = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                    (m.invoke(null, "debug.map.hide") as? String).orEmpty().trim()
                }.getOrDefault("")
                // `debug.map.cam "<tilt>,<zoom>"` eases the camera there once per change:
                // adb has no two-finger gesture, and tilt-dependent drawing needs checking.
                val cam = runCatching {
                    @Suppress("PrivateApi")
                    val m = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                    (m.invoke(null, "debug.map.cam") as? String).orEmpty().trim()
                }.getOrDefault("")
                // `debug.map.spin <degrees per second>` turns the map steadily, the way a
                // finger does: rotation is what re-places every label, and adb cannot do it.
                val spin = runCatching {
                    @Suppress("PrivateApi")
                    val m = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                    (m.invoke(null, "debug.map.spin") as? String).orEmpty().trim()
                }.getOrNull().orEmpty()
                // "w70" is a hand's pattern, timed here so every run is the same: a one
                // second stroke at 70 degrees a second, a 1.5 s rest, the other way, a rest.
                // Toggling a plain rate from adb put the strokes wherever the shell landed
                // them, and identical settings then measured 50 and 55 fps.
                val strokes = spin.startsWith("w")
                val spinDeg = spin.removePrefix("w").toDoubleOrNull() ?: 0.0
                val spinKey = if (strokes) -spinDeg - 100_000.0 else spinDeg
                if (spinKey != spinRate[0]) {
                    spinRate[0] = spinKey
                    if (spinDeg != 0.0) bisectHandler.post(object : Runnable {
                        val began = android.os.SystemClock.elapsedRealtime()
                        var last = began
                        override fun run() {
                            if (spinRate[0] != spinKey) return
                            val now = android.os.SystemClock.elapsedRealtime()
                            val rate = if (!strokes) spinDeg else when (((now - began) % 5_000L)) {
                                in 0L until 1_000L -> spinDeg
                                in 2_500L until 3_500L -> -spinDeg
                                else -> 0.0
                            }
                            if (rate != 0.0) runCatching {
                                map.moveCamera(CameraUpdateFactory.bearingTo((map.cameraPosition.bearing + rate * (now - last) / 1000.0).mod(360.0)))
                            }
                            last = now
                            bisectHandler.postDelayed(this, 16)
                        }
                    })
                }
                if (cam != lastCam) {
                    lastCam = cam
                    val p = cam.split(',').mapNotNull { it.trim().toDoubleOrNull() }
                    if (p.isNotEmpty()) runCatching {
                        val cur = map.cameraPosition
                        map.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(cur).tilt(p[0]).zoom(p.getOrNull(1) ?: cur.zoom).build()), 1200)
                    }
                }
                val st = map.style
                // Re-scanned every poll while a spec is set, so layers added later (nav adds its
                // own at Start) are hidden too; a strip test must stay a strip.
                if ((spec != lastSpec || spec.isNotEmpty()) && st != null && st.isFullyLoaded) {
                    if (spec != lastSpec) {
                        hidden.forEach { id -> st.getLayer(id)?.setProperties(PropertyFactory.visibility(Property.VISIBLE)) }
                        hidden.clear()
                    }
                    val before = hidden.size
                    val tokens = spec.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
                    if (tokens.isNotEmpty()) for (layer in st.layers) {
                        val type = when (layer) {
                            is SymbolLayer -> "symbol"; is FillExtrusionLayer -> "fill-extrusion"; is FillLayer -> "fill"
                            is LineLayer -> "line"; is CircleLayer -> "circle"; is RasterLayer -> "raster"; else -> "other"
                        }
                        val hit = tokens.any { t -> if (t.startsWith("type:")) t.removePrefix("type:") == type else layer.id.startsWith(t) }
                        if (hit && layer.visibility.value != Property.NONE) {
                            layer.setProperties(PropertyFactory.visibility(Property.NONE)); hidden += layer.id
                        }
                    }
                    if (spec != lastSpec || hidden.size != before) android.util.Log.d("MapFps", "hide '$spec': ${hidden.size} layers")
                    lastSpec = spec
                }
                bisectHandler.postDelayed(this, if (spec.isNotEmpty()) 250 else 2000)
            }
        }
        bisectHandler.postDelayed(poll, 2000)
    }
    mv.addOnDidBecomeIdleListener {
        // First finished render = the GL surface survived init: clear the crash
        // sentinel and decay the counter (texture_render itself is untouched, so an
        // engaged fallback keeps carrying the device on future launches).
        val prefs = context.getSharedPreferences("map_settings", android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean("map_init_inflight", false)) {
            prefs.edit().putBoolean("map_init_inflight", false).putInt("map_init_crashes", 0).apply()
        }
        ovlRenderSettled[0] = true
        ovlDirty[0] = true
        runOvlGate()
        osmFillPending[0]?.let { osmFillHandler.removeCallbacks(it) }
        val fill = Runnable { osmFillPending[0] = null; map.getStyle()?.let { st -> if (st.isFullyLoaded) osmFillIn(map, st) } }
        osmFillPending[0] = fill
        osmFillHandler.postDelayed(fill, 500)
    }
    map.addOnCameraMoveListener {
        lastCameraMoveMs[0] = android.os.SystemClock.uptimeMillis()
        ovlRenderSettled[0] = false
        val tiltNow = map.cameraPosition.tilt
        if (!tilted3d.value && tiltNow >= B3D_TILT_ON) tilted3d.value = true
        else if (tilted3d.value && tiltNow < B3D_TILT_OFF) tilted3d.value = false
        warmPending[0]?.let { warmHandler.removeCallbacks(it); warmPending[0] = null }
        warmSnapshotter[0]?.cancel(); warmSnapshotter[0] = null
    }
    // Feed the on-screen scale bar: meters-per-pixel at the center
    // latitude (varies with zoom AND latitude on a Mercator map).
    val reportScale = {
        map.cameraPosition.target?.let { t ->
            val mpp = map.projection.getMetersPerPixelAtLatitude(t.latitude)
            mPerPxHolder[0] = mpp
            // This fires on EVERY camera-move frame. Only push to compose state when the
            // value moved enough to change the drawn bar (>1%): an unconditional write
            // recomposed the scale bar per pan frame for invisible sub-percent latitude
            // drift — wasted main-thread work right when a slow phone can least afford it.
            if (lastScaleReport[0] <= 0.0 ||
                kotlin.math.abs(mpp - lastScaleReport[0]) > lastScaleReport[0] * 0.01
            ) {
                lastScaleReport[0] = mpp
                scaleChanged.value(mpp)
            }
        }
        Unit
    }
    map.addOnCameraMoveListener { reportScale() }
    reportScale()
    // Press-and-hold anywhere → drop a pin and reverse-geocode it.
    map.addOnMapLongClickListener { p ->
        longPress.value(LatLng(p.latitude, p.longitude))
        true
    }
    // D-pad control seam (docs/dpad.md): key-driven pan/zoom/select reuses the
    // SAME tap resolution, long-press, gesture-flag and nav-zoom-override paths
    // the touch listeners use, so behavior is identical either way in.
    dpadHolder.value?.let { c ->
        c.mapView = mv
        c.map = map
        c.onTap = { handleTap(it) }
        c.onLongPress = { pt -> longPress.value(LatLng(pt.latitude, pt.longitude)) }
        c.markPan = {
            gestureMove[0] = true
            if (navModeHolder.value) {
                navPanned.value()
                navUserZoom[0] = Double.NaN
                zoomOverride.value(false)
            }
        }
        c.markZoom = { z ->
            if (navModeHolder.value) {
                navUserZoom[0] = z
                zoomOverride.value(true)
            } else gestureMove[0] = true
        }
    }
    // The built-in compass reorients to north on tap, which the nav follow overrides a
    // frame later - useless mid-drive. Route the tap through the app instead (nav
    // toggles heading-up/north-up with it, user 2026-07-15); unconsumed taps get the
    // stock reorient animation.
    runCatching {
        // An `is` TYPE check, never a class-NAME match: R8 renames MapLibre's
        // CompassView in release builds, so simpleName == "CompassView" silently
        // found nothing and the toggle was dead in every release APK (caught by
        // the 2026-07-15 simulated-drive smoke test).
        fun findCompass(v: android.view.View): android.view.View? {
            if (v is org.maplibre.android.maps.widgets.CompassView) return v
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) findCompass(v.getChildAt(i))?.let { return it }
            }
            return null
        }
        findCompass(mapView)?.setOnClickListener {
            if (!onCompassTapHolder.value()) {
                // North up and flat, and the kept tilt is let go (Google's compass does both).
                browseUserTilt[0] = Double.NaN
                map.uiSettings.setCompassFadeFacingNorth(true)
                map.animateCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(map.cameraPosition).bearing(0.0).tilt(0.0).build()), 300)
            }
        }
    }
    mapRef = map
}
