package com.lampp.nmaxconnect.feature.map.ui.map

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLngBounds as MLLatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Point

internal const val ROUTE_SRC = "map-route-src"

// A search from a view this tall (meters, north to south) keeps its camera when enough results
// land in the visible strip, instead of flying out to frame every hit. How many is enough
// depends on what was searched (the caller says, `holdViewMinHits`): a NAME ("Safeway") needs
// one, since the place asked for is on screen; a KIND of place ("food") needs three, since one
// cafe in view is no reason to hide the ten just outside it.
internal const val HOLD_VIEW_SPAN_M = 2_500.0
internal const val HOLD_VIEW_HITS_NAME = 1
internal const val HOLD_VIEW_HITS_KIND = 3
internal const val ROUTE_LAYER = "map-route"

// The active route stripe's zoom curve (and the alt routes a step thinner): 6 px was constant at
// every zoom and read THIN at nav zooms next to Google's fat stripe (user 2026-07-15). Values are
// Google-eyeballed: browse ~unchanged, street-level noticeably wider. Widened again at street zoom
// with the roads (2026-10-03): at the old 11-17 px it sat inside a real-width street like a pencil line.
internal fun routeWidth(): Expression = realWidthCurve(ROUTE_BASE_STOPS, ROUTE_REAL_M, ROUTE_CAP_DP)
internal val ROUTE_BASE_STOPS = floatArrayOf(10f, 7f, 14f, 11.2f, 15f, 11.5f, 16f, 11f, 17.5f, 17f, 18.5f, 20.4f)

// The stripe in meters from street zoom in (2026-10-03, "the blue line is thinner than the road"):
// at the old pixel curve it was half a real-width arterial at nav zoom. 8.5 m (10 m until the owner
// asked for 15% narrower, same day) sits inside a two-lane street or one carriageway of a divided
// road with a little road showing each side, as Google's does. From z16 up every stop is 0.85 of the
// old one; up to z14 (where the route picker shows a whole trip) the old widths stand, since the
// line is pixels there, not meters, and narrowing it only made the picker's lines read thin.
internal const val ROUTE_REAL_M = 8.5
internal const val ROUTE_CAP_DP = 32.0

// Alternates draw nearly as wide as the selected route (2026-10-01, discussion #639): at the old
// 4 to 8 px they were no wider than the streets under them at city zooms and read as roads.
internal fun altRouteWidth(): Expression = realWidthCurve(ALT_BASE_STOPS, ALT_REAL_M, ALT_CAP_DP)
internal val ALT_BASE_STOPS = floatArrayOf(10f, 6.3f, 14f, 9.8f, 15f, 10.2f, 16f, 10.2f, 17.5f, 15.3f, 18.5f, 18.7f)
internal const val ALT_REAL_M = 7.65
internal const val ALT_CAP_DP = 30.0

// The alternate's outline sits INSIDE its width (the gap is the width less both edges), so an
// alternate with its outline is never wider than the selected route (discussion #639).
internal val ALT_ROUTE_EDGE_WIDTH = Expression.interpolate(
    Expression.linear(), Expression.zoom(),
    Expression.stop(10, 1f), Expression.stop(14, 1.5f), Expression.stop(16, 2f),
)
internal fun altRouteEdgeGap(): Expression = realWidthCurve(ALT_BASE_STOPS, ALT_REAL_M, ALT_CAP_DP) { z ->
    // the edge's own width each side: 1 dp at z10, 1.5 at z14, 2 from z16 (ALT_ROUTE_EDGE_WIDTH)
    2 * when { z <= 10 -> 1.0; z <= 14 -> 1.0 + (z - 10) / 8; z <= 16 -> 1.5 + (z - 14) / 4; else -> 2.0 }
}

// The AHEAD half of the nav route. During nav the driven/ahead cut is a GEOMETRY split, not a
// gradient stop: MapLibre rasterizes line-gradient into a 256×1 LINEAR-filtered texture, so a
// "hard" step() cut renders as a gray→blue fade of routeLength/256 meters (~39 m on a 10 km
// route — the "gradient appears if we zoom in" bug) with the center quantized to the nearest
// texel. Geometry is pixel-exact at any zoom/length: ROUTE_LAYER shows the full line in
// traversed gray underneath; this layer draws the REMAINING suffix from the puck forward
// (frame-ticker-updated, traffic spans remapped onto the suffix).
internal const val ROUTE_AHEAD_SRC = "map-route-ahead-src"
internal const val ROUTE_AHEAD_LAYER = "map-route-ahead"

// AUDIT FIX 9 (2026-07-15): the ahead line is split again into a short leading WINDOW (re-uploaded
// every ~150 ms as the puck moves) and a far TAIL (uploaded once per few km) - re-tessellating the
// whole remaining route each tick burned frame budget for the entire drive, even during the
// overview flight. Same paint on both layers; the seam point is computed identically on each side.
internal const val ROUTE_TAIL_SRC = "map-route-tail-src"
internal const val ROUTE_TAIL_LAYER = "map-route-tail"
internal const val NAV_WINDOW_M = 3000.0 // leading window length
internal const val NAV_WINDOW_SLACK_M = 500.0 // re-anchor when the puck gets this close to the seam

// The CUT piece (see the nav ticker): a short overlay on top of the ahead line whose line-gradient
// paints traversed-gray up to the arrow and route color past it. Its geometry moves every
// NAV_CUT_M - NAV_CUT_SLACK_M meters; only its PAINT changes per frame.
internal const val ROUTE_CUT_SRC = "map-route-cut-src"
internal const val ROUTE_CUT_LAYER = "map-route-cut"

// Each moving route piece (cut, ahead window, far tail) has a SECOND copy. A source's new geometry
// reaches the screen a frame or more after setGeoJson (worker tiling), while a paint change lands on
// the next frame, so re-anchoring one layer in place painted the new gradient over the OLD geometry
// for a frame or two: the driven route flashed back in and the traffic colors jumped along the line
// (user 2026-10-02). A re-anchor now uploads into the hidden copy with its own gradient and swaps
// opacities once the copy's tiles hold the new geometry (`ROUTE_GEN_PROP` tags each upload).
internal const val ROUTE_CUT_SRC_B = "map-route-cut-b-src"
internal const val ROUTE_CUT_LAYER_B = "map-route-cut-b"
internal const val ROUTE_AHEAD_SRC_B = "map-route-ahead-b-src"
internal const val ROUTE_AHEAD_LAYER_B = "map-route-ahead-b"
internal const val ROUTE_TAIL_SRC_B = "map-route-tail-b-src"
internal const val ROUTE_TAIL_LAYER_B = "map-route-tail-b"
internal const val ROUTE_GEN_PROP = "g"

// The route preview draws each traffic stretch as its own line over the route: the line-gradient
// is baked into 256 texels over the WHOLE route, about 120 m each on a 30 km trip, so a short jam
// at the start got one or two texels and was easy to miss on the overview (user 2026-10-02).
internal const val ROUTE_TRAFFIC_SRC = "map-route-traffic-src"
internal const val ROUTE_TRAFFIC_LAYER = "map-route-traffic"

// A pending copy is drawn at this opacity: at 0 MapLibre skips the layer and never tiles its source.
internal const val ROUTE_PENDING_OPACITY = 0.004f
internal const val ROUTE_PENDING_MAX_PASSES = 40

// A pending cut piece shorter than this on screen (dp) is shown without waiting for its tiles.
// The tiler drops a line under 0.375 px of its tile (0.75 dp at most on screen), so the tiles of
// a piece that small never report, and a few dp under the arrow cannot be seen to flash.
internal const val ROUTE_PENDING_MIN_DP = 4.0

// Camera-idle work while the camera keeps moving: at most once a second, plus once this long
// after the last idle event (see the idle listener).
// The 3D puck overlay waits this long after a gesture's last camera move before it replaces the
// map's own symbol (see the detached branch of the nav ticker).
internal const val PUCK_GESTURE_SETTLE_MS = 180L

/** Two fingers moving together count as a pan past this much travel with no tilt or pinch begun. */
internal const val TWO_FINGER_PAN_DP = 44f

/** A two-finger tilt on the browse map that ends below this is dropped, not kept. */
internal const val BROWSE_TILT_KEEP_MIN_DEG = 8.0

/** A turn of the browse map that ends within this of north is dropped the same way. */
internal const val BROWSE_TURN_KEEP_MIN_DEG = 12.0

/** Twist before a two-finger turn begins: MapLibre's own value, and the one while a pinch that
 *  started first is under way. A hand's pinch twists some, and at 3 that turned the map. */
internal const val TURN_START_DEG = 3f
internal const val TURN_START_PINCHING_DEG = 15f

/**
 * The steepest tilt the drive camera takes at a zoom the user pinched to: all of [full] from
 * [NAV_TILT_FULL_ZOOM] in, flat from [NAV_TILT_FLAT_ZOOM] out, a straight line between. A view
 * tilted 55 degrees at city-wide zoom reaches to the horizon and loads the tiles for all of it:
 * on a Pixel 4a in San Francisco, eight zoom sweeps between z16.7 and z10.6 in a drive drew
 * 4,195 frames tilted (16 stalls over 250 ms, the longest 943 ms) and 5,728 flat (2 stalls).
 * Without "Zoom to the next turn" the camera's own zoom never goes below 15.5
 * (NavFraming.ZOOM_FLOOR), so only a pinch meets this; with it, the zoom to a far turn meets it
 * too (NavFraming.tiltAt).
 */
internal fun navTiltCap(zoom: Double, full: Double = 55.0): Double =
    full * ((zoom - NAV_TILT_FLAT_ZOOM) / (NAV_TILT_FULL_ZOOM - NAV_TILT_FLAT_ZOOM)).coerceIn(0.0, 1.0)
internal const val NAV_TILT_FULL_ZOOM = 15.0
internal const val NAV_TILT_FLAT_ZOOM = 12.5
internal const val TILE_LOD_PITCH_DEG = 30.0
internal const val TILE_LOD_RADIUS = 1.0
internal const val TILE_LOD_SCALE = 6.0
internal const val IDLE_WORK_GAP_MS = 1000L

/** In a drive the house-number box only moves below this speed (10 mph). */
internal const val HOUSE_NUMBER_NAV_MAX_MPS = 4.5f
internal const val IDLE_WORK_TRAIL_MS = 250L
internal const val NAV_CUT_M = 400.0 // cut piece length: 256 gradient texels over 400 m = 1.6 m each
internal const val NAV_CUT_SLACK_M = 100.0 // slide the piece forward when the arrow gets this close to its end
internal const val NAV_CUT_BACK_M = 20.0 // the piece starts this far behind the arrow when it slides

// Traversed-route gray, per theme — dimmer than and distinct from the alternates' #9AA0A6 so
// the driven tail doesn't read as another tappable route.
internal const val TRAVERSED_LIGHT = "#B9BDC2"
internal const val TRAVERSED_DARK = "#54585C"
internal const val TRAVERSED_AMOLED = "#26282B"
internal const val ALT_ROUTE_SRC = "map-alt-route-src"
internal const val ALT_ROUTE_LAYER = "map-alt-route"
internal const val ALT_ROUTE_EDGE_LAYER = "map-alt-route-edge" // a darker outline on both sides of an alternate

internal const val ALT_INDEX_PROP = "map-alt-index"
internal const val ROUTE_BUBBLE_SRC = "map-route-bubble-src"
internal const val ROUTE_BUBBLE_LAYER = "map-route-bubbles"
internal const val ROUTE_BUBBLE_SEL_IMG = "map-rb-sel"
internal const val ROUTE_BUBBLE_ALT_IMG = "map-rb-alt"

/** A route's travel-time bubble on the map (the Google-style chooser experiment): [index] is the
 *  route's position in the chooser list, [at] a point on that route where it runs apart from the
 *  others, [selected] draws it filled in the route color. Tapping one selects that route. */
data class RouteBubble(
    val index: Int,
    val at: LatLng,
    val label: String,
    val selected: Boolean,
)
internal const val MARKERS_SRC = "map-markers-src"
internal const val MARKERS_LAYER = "map-markers"

// Collapsed search results: the same source drawn as small red dots UNDER the pins. The pin layer
// collides (best rank wins the slot); a result whose pin is culled still shows as its dot, which
// "expands" into the pin as you zoom in - Google's dense-results behavior.
internal const val MARKERS_DOTS_LAYER = "map-markers-dots"

// The saved parking spot: one teal "P" pin, tappable (opens the parked-car sheet).
internal const val PARKING_SRC = "map-parking-src"
internal const val PARKING_LAYER = "map-parking"
internal const val SAVED_SRC = "map-saved-src"
internal const val SAVED_LAYER = "map-saved"
internal const val SAVED_INDEX_PROP = "savedIdx"
internal const val SAVED_ICON_PROP = "savedIcon"
internal const val SAVED_PIN_SCALE = 1.35f

/** Saved pins draw at every zoom (issue #791): the full pin from this zoom, under half of it by
 *  the far zoom, so a far-out map still says where you have places. */
internal const val SAVED_PIN_FULL_ZOOM = 8f

/** The place's name draws under its saved pin from this zoom (issue #823). */
internal const val SAVED_LABEL_ZOOM = 14f
internal const val SAVED_PIN_FAR_ZOOM = 3f
internal const val SAVED_PIN_FAR_SCALE = 0.45f

/** The saved pin's size by zoom, [sc] the UI scale. */
internal fun savedPinSize(sc: Float): Expression = Expression.interpolate(
    Expression.linear(), Expression.zoom(),
    Expression.stop(SAVED_PIN_FAR_ZOOM, SAVED_PIN_SCALE * SAVED_PIN_FAR_SCALE * sc),
    Expression.stop(SAVED_PIN_FULL_ZOOM, SAVED_PIN_SCALE * sc),
)
internal const val MARKER_INDEX_PROP = "map-marker-index"

// Ambient Google POIs — small category dots (reusing PoiIcons' `map-poi-<group>` images), the
// "Google for the businesses" layer that replaces the OSM business POIs on the bare browse map.
internal const val AMBIENT_SRC = "map-ambient-src"
internal const val LOCAL_BASEMAP_SRC = "map-basemap" // the installed offline basemap archive, see withLocalBasemap

/** The id of the basemap vector source on [style]: OpenFreeMap's "openmaptiles" online, the local
 *  archive's id when an installed region drives the map. Every helper that reads or extends the
 *  basemap (theme, hillshade, house numbers, contrast layers, satellite roads, the road-name
 *  dictionary) goes through this, so the offline map gets the same dressing as the online one. */
internal fun basemapSrc(style: StyleLayers): String? = when {
    style.getSource("openmaptiles") != null -> "openmaptiles"
    style.getSource(LOCAL_BASEMAP_SRC) != null -> LOCAL_BASEMAP_SRC
    else -> null
}
internal fun basemapSrc(style: Style): String? = basemapSrc(StyleHost(style))

internal val localBasemapLayerIds = HashSet<String>() // the JSON layers re-pointed at it, re-attached after load
internal const val AMBIENT_LAYER = "map-ambient"
internal const val AMBIENT_DOT_LAYER = "map-ambient-dots"

// Fraction of viewport grid-sample points that must sit on an OSM building for the (redundant) MS
// footprint overlay to be HIDDEN. We measure AREA coverage, not feature COUNT: OSM building tiles are
// generalized, so a dense block (Manhattan) merges into 2-3 giant polygons - a feature count read that
// as "sparse" (<4) and drew MS right over downtown NYC at 500ft (user 2026-07-17). A merged block-blob
// still covers every sample point under it, so coverage is robust to generalization. Low bar because
// the gate is global (all-or-nothing): if OSM covers even a chunk of the view, hide the overlay rather
// than let its footprints peek through the redundant MS ones. A true gap reads ~0 and keeps its fill.
internal const val OSM_COVER_FRAC = 0.18f

// Hard floor between overlay-gate probe runs. The gate's queryRenderedFeatures probes are
// synchronous render-thread round trips and its trigger events can fire per frame - the floor is
// what makes the cost bounded regardless of event chatter (the vc2909 P4a freeze).
internal const val OVL_GATE_MIN_GAP_MS = 1200L

// 3D buildings rise once the map is tilted past ON and drop below OFF (degrees), fading over FADE.
internal const val B3D_TILT_ON = 20.0
internal const val B3D_TILT_OFF = 12.0
internal const val B3D_FADE_MS = 350L
internal const val NAV_OVL_FIRST_MS = 2500L // the first verdict of a drive, after the start cut has drawn
internal const val NAV_OVL_TICK_MS = 4000L // then how often the drive asks (a no-op inside one cell)

internal const val CONTROLS_SRC = "map-controls-src" // OSM traffic lights + stop signs drawn at high zoom
internal const val CONTROLS_LAYER = "map-controls"
internal const val CONTROLS_CLAIM_LAYER = "map-controls-claim" // invisible collision box over the labels
internal const val SIGNAL_IMG = "map-signal"
internal const val STOP_IMG = "map-stop"
internal const val RAILX_IMG = "map-railx" // railway level crossing (static OSM road aid, 2026-08-08)
internal const val HUMP_IMG = "map-hump" // speed hump/bump/table/cushion (same aid family)

// Below street zoom the per-head nodes of one install merge to a single badge (Flock corners
// typically mount 2-4 single-direction heads); the raw per-camera layer + cones take over at
// FLOCK_DETAIL_ZOOM where the facing data is actually legible.
// A plate camera is usually mounted on a signal mast, so its badge sat squarely on the stoplight
// icon (user 2026-09-23). Badges with a drawn control this close are nudged up and to the right in
// SCREEN pixels, which keeps the two apart at every zoom; the cones stay on the real point.
internal const val CONTROL_NUDGE_PROP = "cnudge"

/** Browse map: lights, stop signs, crossings and humps from here (scale bar ~50 ft on a 4a). */
internal const val CONTROLS_BROWSE_SHOW_ZOOM = 19.0f
internal const val TRANSIT_STOPS_SRC = "map-transit-stops-src" // canonical GTFS stops (Transitous)
internal const val TRANSIT_STOPS_LAYER = "map-transit-stops"
internal const val TRANSIT_STOP_INDEX_PROP = "map_transit_stop_index"
internal const val AMBIENT_INDEX_PROP = "map-ambient-index"
internal const val ACCURACY_SRC = "map-me-accuracy-src"

// Only a genuinely vague fix earns the halo: coarse-permission and network fixes report hundreds to
// thousands of meters; normal GPS (3-30 m) stays a plain dot.
internal const val ACCURACY_HALO_MIN_M = 100f
internal const val ME_SRC = "map-me-src"
internal const val ME_LAYER = "map-me"
internal const val ME_ARROW_LAYER = "map-me-arrow"
internal const val ME_ARROW_IMG = "map-arrow"
internal const val NAV_PUCK_IMG = "map-nav-puck"
internal const val PREVIEW_SRC = "map-preview-src"

/** Camera-bearing damping (issue #251). Heavy while the camera is essentially tracking a straight
 *  road, so digitization wiggle does not rotate the map; quick once the error is turn-sized. */
internal const val NAV_IDLE_TICK_MS = 120L

// Standing still (under 0.5 m/s), the free-drive camera ignores target moves smaller than this.
internal const val FOLLOW_STILL_DEADBAND_M = 2.0
internal const val BROWSE_IDLE_FRAMES = 30 // settled frames before the free-drive follow loop slows down
internal const val BROWSE_IDLE_TICK_MS = 200L // its pace while settled // the nav loop's pace while parked and settled (issue #605)

// SPEC 4.7a: the opening tilt after the start cut. 3 s held the 4a's worst second at 29-36 fps
// (0.55 s: one 5-9 fps second as the horizon's tiles all arrived together).
internal const val NAV_START_TILT_TAU_S = 3.0

/** How often the live route overview refits to the road still ahead. */
internal const val OVERVIEW_REFIT_MS = 4_000

// Layers hidden while the nav overview shows (by id prefix): places, minor road and path names,
// house numbers, one-way arrows, controls, cameras, transit stops, nav callouts, 3D buildings.
internal val OVERVIEW_HIDE_PREFIXES = listOf(
    "map-places", "map-ambient", "poi_", "map-addr-", "map-housenumber",
    "highway-name-minor", "highway-name-path", "road_one_way_arrow", "label_other", "label_village",
    "map-controls", "map-transit-stops", "map-nav-",
    "building-3d", "map-ovl-",
)

// The veil over a camera cut: how opaque it starts and how long it takes to fade off.
internal const val CUT_VEIL_ALPHA = 0.85f
internal const val CUT_FADE_MS = 320

// Re-attaching the follow camera from more than this many zoom levels out cuts instead of flying.
internal const val CUT_BACK_ZOOM_GAP = 1.5
internal const val CAM_BRG_TAU_STILL = 1.6

// A detached nav camera counts as moving for this long after its last change (the turn declutter).
internal const val DETACHED_MOVING_MS = 250L
internal const val CAM_BRG_TAU_TURN = 0.35

/** Error at which the damping is fully in "this is a real turn" mode. Well above the few degrees
 *  of geometry noise, well below a junction turn. */
internal const val CAM_BRG_TURN_DEG = 25.0
/**
 * The zoom house numbers start appearing at, shared by the basemap `map-housenumber` layer and the
 * streamed `map-addr-*` overlay so the two can never disagree (they draw the same addresses from
 * different sources; a mismatch shows one set of numbers arriving before the other).
 *
 * Was a hard 19 (the ~50 ft scale-bar view). Issue #257: people zoomed in on a residential street,
 * saw street names but no numbers, and reasonably concluded Map had no house numbers at all - the
 * feature was one zoom step past where they stopped. 18.3 is close enough that a block does not
 * carpet itself (17.5 did exactly that, user 2026-07-13) while being reachable by an ordinary
 * zoom-in, and [houseNumberFade] brings them in over the last stretch instead of popping them on.
 */

/** The house-number zoom gate: half a level out from the closest zoom (issue #329). */
internal fun houseNumberMinZoom(): Float = 17.8f

/**
 * A vector source for an overlay archive. A downloaded file (`pmtiles://file://`) goes to MapLibre
 * as it is; a streamed one (`pmtiles://https://`) is served tile by tile through Map's own reader
 * (`StreamedPmtiles`), since MapLibre 13's PMTiles path fails a streamed archive's metadata and the
 * source then draws nothing. Null when the archive's header could not be read.
 */
internal fun overlaySource(srcId: String, uri: String): VectorSource? =
    if (com.lampp.nmaxconnect.feature.map.offline.StreamedPmtiles.serves(uri)) com.lampp.nmaxconnect.feature.map.offline.StreamedPmtiles.tileSet(uri)?.let {
        VectorSource(srcId, it)
    }
    else VectorSource(srcId, uri)

/** Reads the headers of the streamed archives among [uris] off the main thread, so [overlaySource] answers from memory. */
internal suspend fun prefetchStreamed(uris: List<String>) {
    val streamed = uris.filter { com.lampp.nmaxconnect.feature.map.offline.StreamedPmtiles.serves(it) }
    if (streamed.isEmpty()) return
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        streamed.forEach { runCatching { com.lampp.nmaxconnect.feature.map.offline.StreamedPmtiles.tileSet(it) } }
    }
}

/**
 * House numbers only AROUND THE SCREEN (issue #655, 2026-10-04). The basemap's tiles stop at z14,
 * so past that one tile holds a whole neighborhood's numbers and every one of them is drawn each
 * frame, on screen or not: in a dense residential part of Montreal at z19 the 4a panned at 33 fps,
 * 60 with the layer hidden (skipping collision made no difference; it is the drawing). The layer's
 * filter is a box one screen wider than the view on every side, moved when the settled view comes
 * within a quarter screen of its edge or has shrunk to under a fifth of it. A filter change re-lays
 * the layer on a worker, so this runs from the throttled idle work, never per frame.
 *
 * Not while the layer is hidden (an address overlay draws the numbers instead, the nav overview, a
 * turn): MapLibre re-lays out every basemap tile for a filter change on a hidden layer too. Whoever
 * shows the layer again calls this in the same frame, or the next idle work does.
 */
internal fun restrictHouseNumbers(map: MapLibreMap, view: MLLatLngBounds, applied: Array<Any?>) {
    val style = map.style ?: return
    val layer = style.getLayer("map-housenumber") as? SymbolLayer ?: return
    if (layer.visibility.value == Property.NONE) return
    if (map.cameraPosition.zoom < houseNumberMinZoom() - 0.7) return
    val h = view.latitudeNorth - view.latitudeSouth
    val w = view.longitudeEast - view.longitudeWest
    if (h <= 0 || w <= 0) return
    val have = (applied[1] as? DoubleArray).takeIf { applied[0] === style } // [s, w, n, e]
    if (have != null) {
        val inside = view.latitudeSouth - h * 0.25 >= have[0] && view.longitudeWest - w * 0.25 >= have[1] &&
            view.latitudeNorth + h * 0.25 <= have[2] && view.longitudeEast + w * 0.25 <= have[3]
        if (inside && (have[2] - have[0]) <= h * 15) return
    }
    val box = doubleArrayOf(view.latitudeSouth - h, view.longitudeWest - w, view.latitudeNorth + h, view.longitudeEast + w)
    val ring = listOf(
        Point.fromLngLat(box[1], box[0]), Point.fromLngLat(box[3], box[0]), Point.fromLngLat(box[3], box[2]),
        Point.fromLngLat(box[1], box[2]), Point.fromLngLat(box[1], box[0]),
    )
    runCatching { layer.setFilter(Expression.within(org.maplibre.geojson.Polygon.fromLngLats(listOf(ring)))) }
        .onSuccess { applied[0] = style; applied[1] = box }
}

/** Numbers fade in across [houseNumberMinZoom()]..+0.6, so they arrive as you zoom rather than
 *  appearing all at once - the density change at street zoom is abrupt enough without a pop. */
internal fun houseNumberFade(): Expression = Expression.interpolate(
    Expression.linear(), Expression.zoom(),
    Expression.stop(houseNumberMinZoom(), 0f),
    Expression.stop(houseNumberMinZoom() + 0.6f, 1f),
)

internal const val STOPNUM_SRC = "map-stopnums-src"
internal const val STOPNUM_LAYER = "map-stopnums"

/** A tappable search-result pin on the map. [prominence] (0 = unknown/low) drives the ambient dot's
 *  size + keep-distance so anchor stores read bigger and show from farther, Google-style. */
data class MapMarker(
    val name: String, val location: LatLng, val category: String? = null, val prominence: Double = 0.0, val rating: Double? = null,
    val fuelPrice: String? = null, val houseNumber: String? = null, val drawn: Boolean = true,
    /** An area result's own framing zoom (`Place.areaZoom`, issue #752); null for a place. */
    val areaZoom: Double? = null,
)

/** What the results fit keys on: the markers without their fuel prices, which can land after
 *  the results do (UK prices, SPEC 5.8) and must not frame the cluster again. */
internal fun markerFitKey(markers: List<MapMarker>): Int =
    markers.fold(markers.size) { h, m -> 31 * h + m.copy(fuelPrice = null).hashCode() }

/** One saved place drawn on the browse map (issue #171): its list's icon key + color. */

/** [big]: Home/Work, drawn at a prominent Google POI's size (77 px disc vs 65, see SAVED_PIN_SCALE). */
data class SavedPin(val lat: Double, val lng: Double, val icon: String, val color: Long, val iconUrl: String? = null, val name: String = "", val big: Boolean = false)
internal val lastRouteProgress = floatArrayOf(0f) // held so a momentary gap never redraws the line un-driven
internal var lastProgressKey: String? = null

// which line that held fraction belongs to

/** True while the follow-mode Compose overlay draws the puck: applyData must then keep the symbol
 *  puck hidden whatever its own key says, or a pinch/re-center that spans no fix brought BOTH pucks
 *  back for the rest of the drive (review 2026-09-06). Set by the ticker, cleared by dropPuckOverlay. */
@Volatile internal var puckOverlayOwnsArrow = false
internal val lastEnsureKey = intArrayOf(-1)

// AUDIT FIX 6 (2026-07-15): discrete animateCamera FLIGHTS (locate, route fit, overview,
// marker fit - never the per-frame follow tickers, which would starve paints for whole drives)
// bump this depth counter via flightCb. While it's up, the ambient upload in applyData defers:
// a whole-layer symbol re-placement landing mid-flight is the "dots pop in during the locate
// flight" stutter. The data isn't lost - lastAppliedAmbient stays stale, so the next
// recomposition after landing (a 1 Hz fix, a compass tick - always <=1 s away) uploads it at
// camera-idle, where placement is invisible.
internal val flightDepth = intArrayOf(0)

// Uptime of the last camera-move frame. The Both-mode twin pass is a full-screen rendered query
// plus a filter change on every places layer, 80 to 190 ms on a 4a in Manhattan; run mid-pan it
// was the hitch (measured 2026-09-16: ten stalls per scrub in Both, none in either single mode).
// It now waits until the map has been still for TWIN_PASS_STILL_MS.
internal val lastCameraMoveMs = longArrayOf(0L)

/** Free-drive look-ahead (speed x 5 m) time constant: slow on purpose, see the free-drive ticker. */
internal const val FOLLOW_JUMP_M = 1000.0
internal const val FREE_LOOKAHEAD_TAU_S = 2.5f

internal fun flightCb() = object : org.maplibre.android.maps.MapLibreMap.CancelableCallback {
    override fun onFinish() { if (flightDepth[0] > 0) flightDepth[0]-- }
    override fun onCancel() { if (flightDepth[0] > 0) flightDepth[0]-- }
}

// The painted-roads test dial's own client (Overpass or `debug.map.paintUrl`, never Google). One
// per process, built on the first fetch: a client per style load sets up TLS on the main thread at
// every theme flip, for a dial that is off outside a developer's phone.
internal val paintedRoadsHttp by lazy { okhttp3.OkHttpClient() }
