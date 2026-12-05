package com.lampp.nmaxconnect.feature.map.ui.map

import android.graphics.Paint
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng as MLLatLng
import org.maplibre.android.geometry.LatLngBounds as MLLatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * MapLibre wrapped for Compose. Three camera behaviors:
 *  - [navMode]: heading-up, tilted, close follow (drives like a nav app);
 *  - a fresh route preview: fit the whole route to the screen once;
 *  - otherwise: gentle north-up follow of the camera target.
 * The location dot also shows a heading arrow when a GPS bearing is available.
 */
@Composable
fun MapCanvas(
    styleUri: String,
    myLocation: LatLng?,
    myBearing: Float?,
    myAccuracyM: Float? = null,
    mySpeed: Float? = null,
    myFixRaw: LatLng? = null, // last accepted raw fix (pre low-pass), for the free-drive follow estimator
    mySpeedRaw: Float? = null, // THIS fix's own measurement (null = fix had none) — Kalman feed
    compassHeading: Float? = null, // device facing (sensor); points the browse cone when stopped
    locationStale: Boolean = false,
    cameraTarget: LatLng?,
    cameraTargetZoom: Double? = null, // deep-link z= override for the target fly (null = default framing)
    openZoom: Double? = null, // the map is created on cameraTarget at this zoom (the start view): nothing to fly to
    recenterTick: Int = 0, // bumped on each recenter tap → force a move even if already "centered"
    cameraBottomInsetPx: Int = 0,
    // Landscape side-panel width (the place/results sheets as a left column): the optical center
    // shifts RIGHT instead of up, so a focused pin lands in the map strip beside the panel.
    cameraLeftInsetPx: Int = 0,
    cameraTopInsetPx: Int = 0, // measured top chrome (the endpoints card) - the route fit clears it
    holdRouteFit: Boolean = false, // the camera is the user's: the chrome around the route changing must not re-frame it
    routePolyline: List<LatLng>,
    routeColor: String,
    // Per-segment live traffic as (startFraction, endFraction, level) along the route
    // — colors the route line like Google (free-flow elsewhere). Empty = no live data.
    routeTrafficSpans: List<Triple<Float, Float, Int>> = emptyList(),
    alternates: List<Pair<Int, List<LatLng>>> = emptyList(),
    altColor: String = "#9AA0A6",
    onSelectAlternate: (Int) -> Unit = {},
    routeBubbles: List<RouteBubble> = emptyList(), // Google-style chooser experiment: time bubbles on the routes
    markers: List<MapMarker>,
    holdViewMinHits: Int = HOLD_VIEW_HITS_KIND, // results that must be in a close view for a search to keep it
    // Intermediate trip stops in VISIT ORDER - drawn as numbered teal pins (1, 2, ...) while a
    // trip is planned or driven; reordering the stops re-numbers the pins (list identity keys it).
    stopPins: List<LatLng> = emptyList(),
    destinationPin: LatLng? = null, // the trip's END, drawn as a flag beside the numbered stops
    // Drive nav, tap-to-stop: the place the card is offering, drawn as a red "+" teardrop so the
    // driver can see WHERE the offer is before the button changes the drive.
    candidatePin: LatLng? = null,
    frameMarkers: Boolean,
    // True while a PLACE SHEET owns the camera (a result is open): the marker-cluster fit is
    // remembered, not forgotten, so closing the sheet returns to the results WITHOUT re-framing
    // the whole cluster (the "zooms me out when I exit the POI" report, user 2026-07-18). The
    // forget still happens when the sheet closes with no place open (a pan away + reopening the
    // list deliberately re-frames).
    holdMarkerFit: Boolean = false,
    navMode: Boolean,
    navLabelExclude: List<String> = emptyList(), // roads already DRIVEN: never bubble-label the road you're ON
    navUpcomingRoads: List<String> = emptyList(), // the next turns' target roads: always bubble-labeled
    // Foreign-name romanizing (issue #184): as nav road tiles load, report each road's local name ->
    // its basemap name:latin, so guidance can SAY/SHOW the real romanized name instead of the ICU
    // consonant skeleton. Accumulates across the drive; called only when the map grows.
    onNavRoadLatin: (Map<String, String>) -> Unit = {},
    navFollowing: Boolean = true,
    navNorthUp: Boolean = false,
    // Free-drive follow (no route open): when true the camera tracks the live fix north-up and
    // the heading beam is smoothed per frame, the way the puck is during nav. The caller drops it
    // to false on a user pan and raises it again on the locate tap.
    driveFollowing: Boolean = false,
    onNavPanned: () -> Unit = {},
    ambientCoversView: Boolean = false, // viewport inside the ambient-Google fetch area → OSM POIs yield
    onUserPan: () -> Unit = {},
    onMapTap: () -> Unit = {}, // ANY map tap, before POI/marker resolution - dismiss-transients hook
    onScaleChanged: (metersPerPixel: Double) -> Unit = {},
    // Debug badge feed: reports the fill-buildings overlay state on each settle - "none" (no overlay
    // in this region), "hidden" (auto-suppressed because OSM is dense here) or "drawing" (visible).
    // Only wired when the Building-overlay-debug developer toggle is on; a no-op otherwise.
    onOverlayState: (String) -> Unit = {},
    darkTheme: Boolean,
    amoled: Boolean = false,
    trafficOn: Boolean,
    transitOn: Boolean = false, // highlight rail (train + subway/tram) lines from the basemap tiles
    transitMetro: Boolean = true, // ...subway, tram and light rail among them
    transitTrains: Boolean = true, // ...and trains
    transitLines: List<com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapLine> = emptyList(), // track in each line's own color, drawn over the plain highlight
    satelliteOn: Boolean = false, // Esri World Imagery raster under the symbol layers (map button)
    satDeep: Int = 0, // deep imagery for this area (issue #244): 0 none, 20..22 Esri native level, -1 Google fallback
    topographyOn: Boolean = false, // terrain-relief hillshade; OFF by default (Google-style)
    previewTarget: LatLng?,
    navOverviewTick: Int = 0, // bumped by the in-nav Overview button — fly the camera out to the whole route
    navRecenterTick: Int = 0, // bumped by the nav Re-center button — drop the pinch zoom/tilt overrides back to auto
    // Reports whether a manual pinch/shove override is active during nav (true on set, false on
    // clear) so the screen can show Re-center for a zoomed-but-still-following camera (issue #238).
    onNavZoomOverride: (Boolean) -> Unit = {},
    /** The drawn puck's position in SCREEN px while navigating, so the caller can hang the
     *  current-road label off it (issue #288). Reported only when it actually moves. */
    onPuckScreen: (Float, Float) -> Unit = { _, _ -> },
    onPoiTap: (name: String, location: LatLng, poiKind: String?) -> Unit,
    onMarkerTap: (index: Int) -> Unit,
    parkingSpot: LatLng? = null, // saved "parked here" pin; tap → onParkingTap
    savedPins: List<SavedPin> = emptyList(), // saved/list places while browsing (issue #171)
    shapes: List<com.lampp.nmaxconnect.feature.map.core.model.MapShape> = emptyList(), // custom-map lines and areas (issue #669)
    onShapeTap: (index: Int, at: LatLng) -> Unit = { _, _ -> },
    fitLeadCount: Int = Int.MAX_VALUE, // frame only this many leading results (a search); a list frames all
    onSavedPinTap: (index: Int) -> Unit = {},
    onParkingTap: () -> Unit = {},
    ambientPois: List<MapMarker> = emptyList(),
    onAmbientTap: (index: Int) -> Unit = {},
    onTransitStopTap: (com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapStop) -> Unit = {},
    buildingOverlays: List<String> = emptyList(), // full pmtiles:// source URIs (file:// downloaded / https:// streamed)
    addressOverlays: List<String> = emptyList(), // pmtiles:// URIs for house-number labels (streamed, OpenAddresses)
    hiddenOpenPlaceIds: Set<String> = emptySet(), // Overture ids whose Google listing said permanently closed: never drawn
    ambientClosed: List<MapMarker> = emptyList(), // permanently closed places in Google's last nearby answer (Both mode purge)
    onOpenPlaceClosed: (id: String) -> Unit = {}, // an open place matched one of [ambientClosed]: hide it for good
    placesPending: Boolean = false, // the open places source is on but its lookup has not answered yet
    placesOneSet: Boolean = false, // the covering places archive carries OSM's landmarks: hide the basemap's point layers
    osmBusinesses: Boolean = false, // draw OSM's businesses under the open places layer too (deduped by name)
    hideCivic: Boolean = false, // "Parks, schools and civic places" off: the open layer drops those groups
    navExitCallout: Pair<LatLng, String>? = null, // the exit you are taking: green bubble with its number
    navTurnCallout: Pair<LatLng, String>? = null, // the street the next turn enters: blue bubble at the corner
    navShields: List<com.lampp.nmaxconnect.feature.map.core.nav.RouteShields.Shield> = emptyList(), // the driven road's number, on the route line
    inNavOverview: Boolean = false, // the view model's word on whether the route overview is up
    navTapPlaces: Boolean = false, // drive nav: show the divert-worthy places and let a tap offer one as a stop
    placesOverlays: List<String> = emptyList(), // pmtiles:// URIs of the open-data places layer (Overture), file:// or streamed
    basemapArchive: String? = null, // pmtiles://file:// of an installed offline basemap covering the view; swaps the style's tile source
    onOpenPlaceTap: (com.lampp.nmaxconnect.feature.map.core.model.Place) -> Unit = {
    }, // a tapped open-places feature, seeded from its tile attributes
    trafficControls: List<com.lampp.nmaxconnect.feature.map.core.data.TrafficControl> = emptyList(), // OSM lights + stop signs drawn at high zoom
    transitStops: List<com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapStop> = emptyList(), // canonical GTFS stops at street zoom
    navBannerBottomPx: Int = 0, // measured screen-Y of the maneuver banner's bottom edge; drops the compass below it during nav
    navBarTopPx: Float = 0f, // the nav bar's top edge in window px (0 = unknown); passed street bubbles fade out above it
    // Compass tap: return true to CONSUME (nav uses it to toggle heading-up/north-up); false runs
    // the default reorient-to-north animation.
    onCompassTap: () -> Boolean = { false },
    poisEnabled: Boolean = true, // master "Show places on the map" - also hides the OSM fallback POIs
    poiIconScale: Float = 1f, // Settings icon-size multiplier (low-density car screens want < 1)
    // LABELS do not take the low-density correction. That correction exists because an icon is a
    // fixed-pixel BITMAP, which a 120 dpi head unit draws physically huge; text is rendered from
    // SDF glyphs at a size that already accounts for the pixel ratio, so shrinking it by the same
    // factor just made it unreadable in a car (user 2026-09-19, "text next to POIs is way too
    // small" with the icons finally right). This is the Settings multiplier alone.
    poiLabelScale: Float = 1f,
    onCameraIdle: (center: LatLng) -> Unit,
    onMapLongPress: (location: LatLng) -> Unit,
    onAddressLabelTap: (number: String, location: LatLng, tileStreet: String?) -> Unit = { _, _, _ -> },
    onViewport: (south: Double, west: Double, north: Double, east: Double, zoom: Double) -> Unit = { _, _, _, _, _ -> },
    dpadController: MapDpadController? = null, // key-driven pan/zoom/select for D-pad-only devices (docs/dpad.md)
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    // Push MapLibre's compass below the status bar (it defaults to the top-right corner, which sits
    // *under* the status bar). During NAV the full-width maneuver banner also sits at the top and painted
    // OVER the compass — so while navigating, drop it below the banner. The banner's height VARIES (lane
    // guidance + a "then" row make it much taller), so a fixed guess couldn't clear it; MapScreen measures
    // the banner's actual bottom edge ([navBannerBottomPx]) and we sit the compass 8 dp under that. Fall back
    // to a generous fixed offset until the first measurement lands (or if it's somehow 0).
    val statusBarTopPx = WindowInsets.statusBars.getTop(density)
    val gap8Px = with(density) { 8.dp.roundToPx() }
    val landscapeNow = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    val compassTopPx = when {
        // LANDSCAPE NAV: the banner is a left COLUMN (issue #297), so it does not cover the
        // top-right at all and there is nothing to drop below - sitting the compass under the
        // banner's measured bottom just floated it down the middle of the right edge, into the
        // FAB stack. Straight under the status bar instead; the stack is cleared sideways below.
        // NAV: the compass is the first button of the column on the right (Google's place for it),
        // the column's own size, once the column has been measured.
        navMode && navFabTopPx.intValue > 0 -> (
            navFabTopPx.intValue - with(density) {
                (56.dp + 10.dp).roundToPx()
            }
            ).coerceAtLeast(statusBarTopPx + gap8Px)
        navMode && landscapeNow -> statusBarTopPx + gap8Px
        navMode && navBannerBottomPx > 0 -> navBannerBottomPx + gap8Px
        navMode -> statusBarTopPx + with(density) { 176.dp.roundToPx() }
        // Browse: below the floating search bar AND the category-chip row - 8dp under the
        // status bar put the compass exactly behind the bar (a half-hidden circle peeking
        // out its right end, clearly visible in light mode). The LAYERS button owns the
        // statusBar+128dp slot in the same corner (42dp circle + its 48dp IconButton touch
        // overflow reaches ~190dp), which sat exactly on the compass (user 2026-07-15) - with
        // the button enabled the compass drops below its touch target, not just the circle.
        // LANDSCAPE: the bare-map chrome is ONE line (chips beside the bar, MapScreen's
        // landscapeChrome) and the layers button rises to statusBar+74dp, so both compass
        // slots rise a row too - the stacked offsets pushed the compass down into the
        // parking/locate FABs on a ~390dp-tall landscape phone (user 2026-07-15).
        else -> statusBarTopPx + with(density) {
            val landscape = landscapeNow
            (if (landscape) 140.dp else 200.dp).roundToPx() // below the layers button
        }
    }
    // The nav FAB stack (overview, mute, search, and re-center when detached) grows UP the right
    // edge from the bottom bar. Portrait it never gets near the compass; a landscape phone is only
    // ~390 dp tall, so four 56 dp buttons reach the status bar and sat right on it (user
    // 2026-09-19). Step the compass in by the column's width so the two cannot meet, whatever the
    // stack currently holds.
    // The drive compass under the drive's column: a 48 dp view whose center is on the buttons' line.
    val compassRightPx =
        with(density) {
            (if (navMode && navFabTopPx.intValue > 0) MAP_BUTTON_CENTER_DP - 24.dp else if (navMode && landscapeNow) 8.dp + NAV_FAB_COLUMN_DP else 8.dp).roundToPx()
        }
    val startFramed = remember { openZoom != null && cameraTarget != null }
    val cutScope = androidx.compose.runtime.rememberCoroutineScope()
    val s = remember { MapCanvasState(startFramed, cameraTarget, recenterTick, cutScope) }
    val leftInsetHolder = rememberUpdatedState(cameraLeftInsetPx)
    val compassStock = s.compassStock
    val compassIsNav = s.compassIsNav
    val poiTap = rememberUpdatedState(onPoiTap)
    val openPlaceTap = rememberUpdatedState(onOpenPlaceTap)
    val mapTap = rememberUpdatedState(onMapTap)
    val markerTap = rememberUpdatedState(onMarkerTap)
    val savedPinTap = rememberUpdatedState(onSavedPinTap)
    val ambientTap = rememberUpdatedState(onAmbientTap)
    val transitStopTap = rememberUpdatedState(onTransitStopTap)
    val transitStopsNow = rememberUpdatedState(transitStops)
    val parkingTap = rememberUpdatedState(onParkingTap)
    val cameraIdle = rememberUpdatedState(onCameraIdle)
    val longPress = rememberUpdatedState(onMapLongPress)
    val shapeTap = rememberUpdatedState(onShapeTap)
    // Custom map marker icons: fetch what the pins name, redraw when one lands.
    LaunchedEffect(savedPins) { MyMapIcons.load(context, savedPins.mapNotNull { it.iconUrl }) }
    val addrLabelTap = rememberUpdatedState(onAddressLabelTap)
    val navPanned = rememberUpdatedState(onNavPanned)
    val zoomOverride = rememberUpdatedState(onNavZoomOverride)
    val puckScreenCb = rememberUpdatedState(onPuckScreen)
    // Last reported puck screen position, so the label is not re-laid-out 60x a second: the
    // follow camera holds the puck at essentially ONE screen spot, so this fires a handful of
    // times per drive instead of per frame.
    val lastPuckScreen = s.lastPuckScreen
    val userPan = rememberUpdatedState(onUserPan)
    val scaleChanged = rememberUpdatedState(onScaleChanged)
    val overlayState = rememberUpdatedState(onOverlayState)
    // MS-overlay gate state, COMPOSABLE-scoped on purpose: getMapAsync can run more than once
    // (the AndroidView update block re-enters before the async callback lands), so listener-local
    // state meant every registration kept its own probe floor - the Davis logs showed interleaved
    // ~500ms evaluations from two registrations, each individually honoring the 1.2s floor.
    // Shared holders make a duplicate registration harmless: the second fire hits the floor.
    val ovlGateKey = s.ovlGateKey
    val ovlDirty = s.ovlDirty
    val ovlLastEval = s.ovlLastEval
    val ovlRenderSettled = s.ovlRenderSettled
    val selectAlt = rememberUpdatedState(onSelectAlternate)
    val navModeHolder = rememberUpdatedState(navMode)
    val ovlGateHook = s.ovlGateHook
    val ovlProbeRun = s.ovlProbeRun
    val tilted3d = s.tilted3d
    val b3dStyle = s.b3dStyle
    val b3dRaised = s.b3dRaised
    val houseNumberBox = s.houseNumberBox
    val navFollowingHolder = rememberUpdatedState(navFollowing)
    val navNorthUpOn = navNorthUp
    val navNorthUpHolder = rememberUpdatedState(navNorthUpOn)
    val navTiltEase = s.navTiltEase
    val navTiltCeiling = s.navTiltCeiling
    // The drive's first camera move is a CUT to the car, flat, and the tilt then eases in over
    // NAV_START_TILT_TAU_S (SPEC 4.7a). navStartCutMs = when it happened, 0 = not yet.
    val navStartCutMs = s.navStartCutMs
    val navStartTilting = s.navStartTilting
    val preEngageAnimUntil = s.preEngageAnimUntil
    // CAMERA CUTS (SPEC 4.7a): the drive start, the overview and the way back to the car jump
    // instead of flying across zoom levels, and a veil in the map's land color fades off over the
    // new view so its tiles arriving read as a fade, not a pop (user 2026-09-30, P9: "laggy").
    val cutFade = s.cutFade
    val navPadEase = s.navPadEase
    val wasNavRef = s.wasNavRef
    val onCompassTapHolder = rememberUpdatedState(onCompassTap)
    // A two-finger drag is not yet a pan: the tilt (shove) detector needs 20 dp of travel before it
    // claims the gesture, and until then the fingers also move the map. [0] = the move in flight
    // began with two fingers and is undecided, [1] = its travel so far in px.
    val twoFingerMove = s.twoFingerMove
    val shoving = s.shoving
    // Two fingers are on the map. A pinch is only recognized after some travel, and until then the
    // fingers still slide and turn the map a little while the follow loops put it back every frame:
    // the grab at the start of a pinch out during a drive (2026-10-07). The loops step aside from
    // the second finger down, as they do for a recognized pinch.
    val twoDown = s.twoDown
    val navUserTilt = s.navUserTilt
    val browseUserTilt = s.browseUserTilt
    val browseZoomGoal = s.browseZoomGoal
    val browseFlying = s.browseFlying
    // Has this follow SESSION already engaged? The cold-engage fly-to-street-zoom below must run
    // once per session, not on every re-seed: a pinch releases the camera (browseCam -> NaN) and
    // the next frame re-seeds, so pinching out past z14 while still following flew you straight
    // back in, over and over, until you panned (which drops follow). User report 2026-09-16.
    val browseEngaged = s.browseEngaged
    val myBearingHolder = rememberUpdatedState(myBearing) // vehicle course for the accel projection
    val myLocationHolder = rememberUpdatedState(myLocation) // live fix, for the free-drive follow ticker
    val mySpeedHolder = rememberUpdatedState(mySpeed) // live speed, for the free-drive dead reckon
    val myFixRawHolder = rememberUpdatedState(myFixRaw) // raw fix, for the free-drive follow estimator
    val browseEst = s.browseEst
    val compassHeadingHolder = rememberUpdatedState(compassHeading) // device facing, for the beam
    val browseCam = s.browseCam
    val browseBeam = s.browseBeam
    val browseAtt = s.browseAtt
    // Free-drive dead reckon: the last fix + its speed/course, so the follow target GLIDES between
    // the ~1 Hz fixes instead of jumping and sitting (the per-second surge-and-stall jitter).
    val browseFix = s.browseFix
    val browseFixRef = s.browseFixRef
    // Free-drive DRIVING mode (user 2026-07-15): [0] smoothed speed m/s, [1] engaged flag (latches
    // on at driving speed, released only by the follow ending - a red light must HOLD the heading,
    // not level the camera out), [2] the course the camera is easing toward, [3] eased forward
    // lookahead meters (the padding-free puck-low).
    val browseDrive = s.browseDrive
    val lastBrowse = s.lastBrowse
    val viewport = rememberUpdatedState(onViewport)
    val dpadHolder = rememberUpdatedState(dpadController)
    val gestureMove = s.gestureMove
    val navZoomSpeed = s.navZoomSpeed
    val scaling = s.scaling
    val navUserZoom = s.navUserZoom
    val camState = s.camState
    val routeColorHolder = rememberUpdatedState(routeColor)
    val routeSpansHolder = rememberUpdatedState(routeTrafficSpans)
    val darkHolder = rememberUpdatedState(darkTheme)
    val amoledHolder = rememberUpdatedState(amoled)
    val lastGradM = s.lastGradM
    val splitReset = s.splitReset
    // Paint-only changes (trail, color, traffic) repaint the pieces where they are. They used to set
    // splitReset, which re-uploaded the cut piece and the ahead window from new anchors: the new
    // gradients applied at once, the new geometry a few frames later (GeoJSON is parsed off the
    // main thread), so the new fractions painted the OLD, longer pieces and a strip of blue or
    // slate showed behind the arrow on every pause and resume (user 2026-09-25).
    val paintReset = s.paintReset
    // The driven part of the route disappears behind the rider. The first paint resets the pieces.
    LaunchedEffect(Unit) { paintReset[0] = true; lastGradM[0] = -1e9 } // -1e9 so the block runs even while stopped
    // A route COLOR change (pause turns the line lavender, resume turns it back) repaints too: the
    // ahead line's gradient is only re-uploaded when the cut piece slides, so without this only
    // the 400 m around the arrow changed color and the rest stayed blue (4a, 2026-09-21).
    LaunchedEffect(routeColor) { paintReset[0] = true; lastGradM[0] = -1e9 }
    // New traffic on the SAME line (the recheck's upgrade) repaints the same way, without the
    // clear-and-reseed a real route swap gets (user 2026-09-23: that reseed was the flicker).
    LaunchedEffect(routeTrafficSpans) { paintReset[0] = true; lastGradM[0] = -1e9 }
    val mPerPxHolder = s.mPerPxHolder
    // sizes the split-update throttle to sub-pixel
    val lastScaleReport = s.lastScaleReport
    // A manual pinch sets a zoom override (navUserZoom) that we keep following at; it's cleared
    // when you PAN (in the move listener, so a pan→Re-center returns to auto-zoom) and when nav
    // ends. Keyed on navMode, NOT navFollowing — navFollowing flips while panning and would
    // otherwise nuke a just-set pinch zoom, snapping it back to auto a beat later.
    LaunchedEffect(navMode) {
        if (!navMode) {
            navUserZoom[0] = Double.NaN
            zoomOverride.value(false)
        }
    }
    // Re-center during nav also returns a pinch-zoomed/tilted camera to auto (issue #238: the
    // override kept following, so navCameraDetached stayed false and no Re-center path existed).
    val overviewLive = s.overviewLive
    val overviewTickSeen = s.overviewTickSeen
    LaunchedEffect(navRecenterTick) {
        if (navRecenterTick > 0) {
            overviewLive[0] = false
            navUserZoom[0] = Double.NaN
            navUserTilt[0] = Double.NaN
            zoomOverride.value(false)
        }
    }
    // The overview also ends without a Re-center tick: a return to the app re-attaches the
    // camera, and a drive can end with the overview up. The loop reads this flag to stop.
    LaunchedEffect(inNavOverview, navMode) { if (!inNavOverview || !navMode) overviewLive[0] = false }
    remember { MapLibre.getInstance(context).also { com.lampp.nmaxconnect.feature.map.offline.LocalBasemapTiles.installIntoMapLibre() } }
    // D-pad-only operation (docs/dpad.md): MapLibre's MapView calls requestFocus() on
    // itself and overrides onKeyDown to handle hardware D-pad keys (DPAD_CENTER = zoom in,
    // arrows = scroll). On a keypad phone it therefore SWALLOWS every D-pad key before
    // Compose focus ever sees it — the "literally nothing happens with the D-pad" bug.
    // We drive the map through MapDpadController instead, so make the MapView (and its
    // surface child) non-focusable, unconditionally: touch gestures don't need view focus,
    // so nothing is lost, and key events now flow to the Compose focus system.
    val mapView = remember {
        // GPU-driver crash fallback (issue #95): some budget tablets' GL drivers (Samsung's
        // Android 14 update on Unisoc/Mali chips) kill the process the instant the map's GL
        // surface initializes - before the user can reach any setting. Sentinel: mark
        // "initializing" here, clear it on the first finished render (the didBecomeIdle
        // listener). Two consecutive launches dying mid-init flip the map to TEXTUREVIEW
        // rendering (`texture_render`) - a different EGL path that dodges most of these driver
        // bugs at a small perf cost - and the flag sticks until the Developer toggle clears it.
        // A healthy device clears the sentinel every launch and never accumulates a count.
        val prefs = context.getSharedPreferences("map_settings", android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean("map_init_inflight", false)) {
            // Only a death the OS recorded as a NATIVE crash counts (that is what a GL driver
            // fault is). Anything else that ends a process before its first render used to count
            // too - a force-stop, a swipe from Recents, a low-memory kill, `adb` during testing,
            // a Java crash elsewhere in the app - and two of those flipped a healthy Pixel 4a into
            // TextureView for good, unnoticed: the renderer ran at 89% CPU and the resulting
            // judder was chased as puck jitter for weeks (2026-09-03).
            if (lastExitWasNativeCrash(context)) {
                val n = prefs.getInt("map_init_crashes", 0) + 1
                if (n >= 2) {
                    prefs.edit().putBoolean("texture_render", true).putInt("map_init_crashes", 0)
                        .putLong("texture_render_auto_ms", System.currentTimeMillis()).apply()
                } else {
                    prefs.edit().putInt("map_init_crashes", n).apply()
                }
            } else {
                prefs.edit().putInt("map_init_crashes", 0).apply()
            }
        }
        prefs.edit().putBoolean("map_init_inflight", true).apply()
        val opts = org.maplibre.android.maps.MapLibreMapOptions.createFromAttributes(context)
            .textureMode(prefs.getBoolean("texture_render", fragileGpuDefault()))
        // Open where the app already thinks it is (last known fix or the simulated point), at
        // street zoom: from MapLibre's world default the first follow flew in through every zoom.
        // A start view (Settings > Map, "Where the map opens") comes with its own zoom.
        (cameraTarget ?: myLocation)?.let { p ->
            val zoom = openZoom?.takeIf { cameraTarget != null } ?: 15.5
            opts.camera(org.maplibre.android.camera.CameraPosition.Builder().target(MLLatLng(p.lat, p.lng)).zoom(zoom).build())
        }
        MapView(context, opts).apply {
            onCreate(null)
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
    }

    var mapRef by s::mapRef
    var mapInitRequested by s::mapInitRequested
    // A pinch may also turn the map (see the gesture settings at map start), except while a drive
    // follows the car: the bearing is the camera's there, and a turn would only swing back.
    LaunchedEffect(navMode, navFollowing, mapRef) { mapRef?.uiSettings?.isDisableRotateWhenScaling = navMode && navFollowing }
    // DRAWING: a finger that comes down on a drawn point owns the gesture. Dragging moves the
    // point, a plain tap removes it; anything else falls through to the map (pan, zoom, and the
    // tap that adds a point). The listener sees the touch before the map's own gestures.
    DisposableEffect(mapView, mapRef) {
        val map = mapRef
        if (map == null) onDispose { } else {
            mapView.setOnTouchListener { _, ev ->
                twoDown[0] = when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_POINTER_DOWN, android.view.MotionEvent.ACTION_MOVE -> ev.pointerCount >= 2
                    android.view.MotionEvent.ACTION_POINTER_UP -> ev.pointerCount - 1 >= 2
                    else -> false // down, up, cancel: one finger or none
                }
                false
            }
            onDispose { mapView.setOnTouchListener(null) }
        }
    }
    // Ending nav returns the camera to Google's flat north-up browse view — the follow camera's
    // last bearing/tilt used to linger, which also left the compass pinned on the map (it only
    // hides facing north; user 2026-07-10). Below mapRef so the handle is in scope.
    LaunchedEffect(navMode, mapRef) {
        if (navMode) return@LaunchedEffect
        val m = mapRef ?: return@LaunchedEffect
        val cam = m.cameraPosition
        if (kotlin.math.abs(cam.bearing) > 0.5 || cam.tilt > 0.5) {
            m.animateCamera(
                org.maplibre.android.camera.CameraUpdateFactory.newCameraPosition(
                    org.maplibre.android.camera.CameraPosition.Builder(cam).bearing(0.0).tilt(0.0).build(),
                ),
                600,
            )
        }
    }
    var styleRef by s::styleRef
    val navPuck = s.navPuck
    val turnDeclutter = s.turnDeclutter
    // The cross-street bubbles this map hid because the camera left the car (ids, to put back).
    val detachedBubblesHidden = s.detachedBubblesHidden
    // The follow-mode puck OVERLAY (see the ticker): screen position + transform, written per
    // frame by the ticker and read in the DRAW phase (graphicsLayer lambdas), so a frame costs
    // one layer redraw and no recomposition.
    val puckOverlayOn = s.puckOverlayOn
    val puckOverlayX = s.puckOverlayX
    val puckOverlayY = s.puckOverlayY
    val puckOverlayRot = s.puckOverlayRot
    val puckOverlaySquash = s.puckOverlaySquash
    val puckOverlayHidLayer = s.puckOverlayHidLayer
    var appliedStyleKey by s::appliedStyleKey
    // A map created on its start view (openZoom) is already framed where it should be. Three
    // things otherwise move the camera in the first second of every launch, each to the fix or
    // to the default zoom: the camera pass's first run of the recenter branch and of the target
    // fly below, and the launch-center effect. All three start as already done.
    var lastCameraTarget by s::lastCameraTarget
    var lastInsetPx by s::lastInsetPx
    var lastFittedRouteKey by s::lastFittedRouteKey
    var lastRecenterTick by s::lastRecenterTick
    var lastFittedMarkersKey by s::lastFittedMarkersKey
    var lastPreviewTarget by s::lastPreviewTarget
    // The last fix we actually re-pointed the nav camera at, so we can skip the
    // redundant re-animations that make the follow shimmer/lag (see the nav branch).
    var lastNavTarget by s::lastNavTarget
    var lastNavBearing by s::lastNavBearing
    // Re-arm the pre-engage nav camera whenever follow is REGAINED (the re-center tap): its
    // moved-4m/turned-2deg gate compares against the last fix it used, so a stationary driver
    // who panned away and tapped re-center matched "nothing changed" and the camera never came
    // back (user 2026-07-14). Nulling the baselines makes the next pass move unconditionally.
    LaunchedEffect(navFollowing) {
        if (navFollowing) { lastNavTarget = null; lastNavBearing = null }
    }
    val routeCum = remember(routePolyline) { cumLengths(routePolyline) }
    // The ARROW SITS ON THE DRAWN LINE and takes its HEADING from a smoothed copy of it
    // (2026-10-07). The copy has short jogs around a median or an island straightened
    // (2026-10-03), so the arrow and the camera do not turn into a jog and back out of it. The
    // arrow rode that copy too, which put it up to 12 m off the line wherever one was straightened:
    // the line stays on the carriageway, because straightened it sat on the median. `puckAt` maps
    // a distance on the drawn line to the same place on the copy.
    val puckLine = remember(routePolyline) { com.lampp.nmaxconnect.feature.map.core.nav.RouteSmoothing.straightenJogs(routePolyline) }
    val puckCum = remember(puckLine) { cumLengths(puckLine) }
    val puckAt = remember(puckLine) { com.lampp.nmaxconnect.feature.map.core.nav.RouteSmoothing.alongOriginal(routePolyline, puckLine) }

    val navBarTopHolder = rememberUpdatedState(navBarTopPx)
    s.NavLabelEffects(
        navLabelExclude = navLabelExclude,
        trafficControls = trafficControls,
        navUpcomingRoads = navUpcomingRoads,
        onNavRoadLatin = onNavRoadLatin,
        navMode = navMode,
        routePolyline = routePolyline,
        routeCum = routeCum,
        context = context,
        mapView = mapView,
        navBarTopHolder = navBarTopHolder,
    )
    val worldAccel = s.worldAccel
    val warmHandler = s.warmHandler
    val warmPending = s.warmPending
    val warmSnapshotter = s.warmSnapshotter
    val warmDoneBuckets = s.warmDoneBuckets
    val warmCtx = rememberUpdatedState(Pair(buildingOverlays, navMode))
    s.SensorWarmEffects(
        context = context,
        navMode = navMode,
        topographyOn = topographyOn,
        navTapPlaces = navTapPlaces,
        satelliteOn = satelliteOn,
        satDeep = satDeep,
    )

    s.OverlayEffects(
        buildingOverlays = buildingOverlays,
        darkTheme = darkTheme,
        routeBubbles = routeBubbles,
        context = context,
        osmBusinesses = osmBusinesses,
        navExitCallout = navExitCallout,
        navMode = navMode,
        navTurnCallout = navTurnCallout,
        navShields = navShields,
        hideCivic = hideCivic,
        placesOneSet = placesOneSet,
        placesPending = placesPending,
        placesOverlays = placesOverlays,
        ambientClosed = ambientClosed,
        onOpenPlaceClosed = onOpenPlaceClosed,
        hiddenOpenPlaceIds = hiddenOpenPlaceIds,
    )
    s.PlacesTierEffect(
        placesOverlays = placesOverlays,
        darkTheme = darkTheme,
        poiIconScale = poiIconScale,
        poiLabelScale = poiLabelScale,
        hiddenOpenPlaceIds = hiddenOpenPlaceIds,
        placesPending = placesPending,
        osmBusinesses = osmBusinesses,
    )

    // The plain two-color highlight steps aside for a kind once that kind has colored lines in
    // view (two drawings of one track, a few meters apart, read as a smear).
    val accentMetro = transitMetro && transitLines.none { it.kind == com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.Kind.METRO }
    val accentTrains = transitTrains && transitLines.none {
        it.kind == com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.Kind.TRAIN
    }
    s.LayerEffects(
        stopPins = stopPins,
        destinationPin = destinationPin,
        candidatePin = candidatePin,
        context = context,
        navMode = navMode,
        transitLines = transitLines,
        transitOn = transitOn,
        transitMetro = transitMetro,
        transitTrains = transitTrains,
        darkTheme = darkTheme,
        accentMetro = accentMetro,
        accentTrains = accentTrains,
        shapes = shapes,
        addressOverlays = addressOverlays,
        satelliteOn = satelliteOn,
        poiIconScale = poiIconScale,
        poiLabelScale = poiLabelScale,
    )

    s.FollowEffects(
        navMode = navMode,
        driveFollowing = driveFollowing,
        myLocationHolder = myLocationHolder,
        myBearingHolder = myBearingHolder,
        compassHeadingHolder = compassHeadingHolder,
        mySpeedHolder = mySpeedHolder,
        myFixRawHolder = myFixRawHolder,
        navOverviewTick = navOverviewTick,
        routePolyline = routePolyline,
        routeCum = routeCum,
        context = context,
        leftInsetHolder = leftInsetHolder,
        navModeHolder = navModeHolder,
        myLocation = myLocation,
        markers = markers,
        darkTheme = darkTheme,
    )

    s.NavFollowLoop(
        navMode = navMode,
        routePolyline = routePolyline,
        myBearingHolder = myBearingHolder,
        navFollowingHolder = navFollowingHolder,
        puckAt = puckAt,
        puckCum = puckCum,
        routeCum = routeCum,
        puckLine = puckLine,
        context = context,
        navBarTopHolder = navBarTopHolder,
        navNorthUpHolder = navNorthUpHolder,
        leftInsetHolder = leftInsetHolder,
        puckScreenCb = puckScreenCb,
        routeColorHolder = routeColorHolder,
        routeSpansHolder = routeSpansHolder,
        darkHolder = darkHolder,
        amoledHolder = amoledHolder,
    )

    // Not in the effect below: the owner changes while this view lives (re-tapping the host's tab
    // swaps the nav entry), and destroying it there killed the style the frame loops still draw on.
    // Declared first so it disposes last, after onStop.
    DisposableEffect(mapView) { onDispose { mapView.onDestroy() } }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        mapView.onStart()
        mapView.onResume()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        // MapLibre keeps its tile, glyph and sprite caches in NATIVE memory, and the only way to ask
        // it to shrink them is onLowMemory(). Nothing called it before (ported from map-dpad,
        // 2026-07-23), so the map held its full cache through every trim the OS sent. Registered in
        // the map's own DisposableEffect so the listener can never outlive the MapView it points at.
        val trim = com.lampp.nmaxconnect.feature.map.ui.MemoryPressure.register { level ->
            if (com.lampp.nmaxconnect.feature.map.ui.MemoryPressure.isSevere(level)) {
                runCatching { mapView.onLowMemory() }
            }
        }
        onDispose {
            trim.close()
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onPause()
            mapView.onStop()
        }
    }

    androidx.compose.foundation.layout.Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.matchParentSize()) { mv ->
            // Re-assert non-focusability each pass — MapLibre re-enables it on surface
            // (re)creation, which would let it eat D-pad keys again (docs/dpad.md).
            if (mv.isFocusable) {
                mv.isFocusable = false
                mv.isFocusableInTouchMode = false
                mv.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
            if (!mapInitRequested && mapRef == null) {
                mapInitRequested = true
                mv.getMapAsync { map ->
                    s.onMapReady(
                        map = map,
                        context = context,
                        mapTap = mapTap,
                        density = density,
                        parkingTap = parkingTap,
                        markerTap = markerTap,
                        savedPinTap = savedPinTap,
                        selectAlt = selectAlt,
                        transitStopsNow = transitStopsNow,
                        transitStopTap = transitStopTap,
                        ambientTap = ambientTap,
                        openPlaceTap = openPlaceTap,
                        poiTap = poiTap,
                        addrLabelTap = addrLabelTap,
                        longPress = longPress,
                        shapeTap = shapeTap,
                        userPan = userPan,
                        navModeHolder = navModeHolder,
                        navPanned = navPanned,
                        zoomOverride = zoomOverride,
                        overlayState = overlayState,
                        mv = mv,
                        navFollowingHolder = navFollowingHolder,
                        cameraIdle = cameraIdle,
                        mySpeedHolder = mySpeedHolder,
                        viewport = viewport,
                        warmCtx = warmCtx,
                        scaleChanged = scaleChanged,
                        dpadHolder = dpadHolder,
                        mapView = mapView,
                        onCompassTapHolder = onCompassTapHolder,
                    )
                }
            }
            val map = mapRef ?: return@AndroidView
            s.updateMapView(
                mapView = mapView,
                map = map,
                density = density,
                compassTopPx = compassTopPx,
                navMode = navMode,
                compassRightPx = compassRightPx,
                context = context,
                routePolyline = routePolyline,
                routeCum = routeCum,
                myLocation = myLocation,
                myBearing = myBearing,
                compassHeading = compassHeading,
                driveFollowing = driveFollowing,
                myAccuracyM = myAccuracyM,
                mySpeedRaw = mySpeedRaw,
                styleUri = styleUri,
                darkTheme = darkTheme,
                amoled = amoled,
                satelliteOn = satelliteOn,
                basemapArchive = basemapArchive,
                ambientCoversView = ambientCoversView,
                routeColor = routeColor,
                routeTrafficSpans = routeTrafficSpans,
                alternates = alternates,
                altColor = altColor,
                markers = markers,
                ambientPois = ambientPois,
                trafficControls = trafficControls,
                transitStops = transitStops,
                locationStale = locationStale,
                previewTarget = previewTarget,
                parkingSpot = parkingSpot,
                savedPins = savedPins,
                poisEnabled = poisEnabled,
                navLabelExclude = navLabelExclude,
                trafficOn = trafficOn,
                transitOn = transitOn,
                accentMetro = accentMetro,
                accentTrains = accentTrains,
                topographyOn = topographyOn,
                cameraBottomInsetPx = cameraBottomInsetPx,
                cameraLeftInsetPx = cameraLeftInsetPx,
                frameMarkers = frameMarkers,
                holdMarkerFit = holdMarkerFit,
                recenterTick = recenterTick,
                cameraTarget = cameraTarget,
                navFollowing = navFollowing,
                mySpeed = mySpeed,
                navNorthUpOn = navNorthUpOn,
                holdRouteFit = holdRouteFit,
                cameraTopInsetPx = cameraTopInsetPx,
                holdViewMinHits = holdViewMinHits,
                fitLeadCount = fitLeadCount,
                cameraTargetZoom = cameraTargetZoom,
            )
        }
        androidx.compose.foundation.layout.Box(
            // drawRect with an alpha, not graphicsLayer alpha: a layer alpha under 1 renders into an
            // offscreen buffer, a full-screen one during the cut's own tile burst.
            Modifier.matchParentSize().drawBehind {
                val a = cutFade.value
                // The land color of the palette in use, so the veil reads as the map dimming and not
                // as a flash of another color: black on AMOLED and over imagery, slate on classic dark.
                val classic = com.lampp.nmaxconnect.feature.map.ui.MapColors.classic()
                val land = when {
                    amoled || satelliteOn -> 0xFF000000
                    darkTheme -> if (classic) 0xFF2B2F36 else if (com.lampp.nmaxconnect.feature.map.ui.MapColors.contrast()) 0xFF293A4C else 0xFF162640
                    else -> if (classic) 0xFFF2F1EE else 0xFFF8F7F7
                }
                if (a > 0f) drawRect(androidx.compose.ui.graphics.Color(land), alpha = a)
            },
        )
        if (puckOverlayOn.value) {
            val puckImg = remember { navPuckBitmap().asImageBitmap() }
            val sizePx = puckImg.width
            androidx.compose.foundation.Image(
                bitmap = puckImg,
                contentDescription = null,
                modifier = Modifier
                    // Outer layer: place the center at the projected point and squash by the tilt
                    // (in SCREEN space, after the rotation below - hence two layers).
                    .graphicsLayer {
                        translationX = puckOverlayX.floatValue - sizePx / 2f
                        translationY = puckOverlayY.floatValue - sizePx / 2f
                        scaleY = puckOverlaySquash.floatValue
                    }
                    // Inner layer: the heading, relative to the camera (the map rotates under it).
                    .graphicsLayer { rotationZ = puckOverlayRot.floatValue }
                    .size(with(density) { sizePx.toDp() }),
            )
        }
    }
}

/** The basemap's romanized alias for a road [name] (issue #184): its name:en (a real English name),
 *  else name:latin (which OpenMapTiles fills from name:en where OSM has one, otherwise a
 *  transliteration). Returned only when it is a genuinely Latin-script string that differs from the
 *  local name, so we never store another non-Latin alias as if it were romanized. */
internal fun latinAliasOf(f: org.maplibre.geojson.Feature, name: String): String? {
    for (key in arrayOf("name:en", "name:latin")) {
        val v = runCatching { f.getStringProperty(key) }.getOrNull()
        if (v.isNullOrBlank() || v == name) continue
        val hasLatinLetter = v.any { it in 'a'..'z' || it in 'A'..'Z' }
        val noForeignLetter = v.none {
            Character.isLetter(it) && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN
        }
        if (hasLatinLetter && noForeignLetter) return v
    }
    return null
}

// UI languages whose own script is NOT Latin - a user reading in one of these keeps map labels in the
// local script (a Hebrew UI shows Hebrew street names); everyone else gets the romanized name (issue
// #184: an English user in Israel wants "Sderot ..." on the map bubbles, not Hebrew). Mirrors the
// voice/banner rule (SpokenScript).
private val NON_LATIN_UI_LANGS =
    setOf("he", "iw", "ar", "fa", "ur", "ru", "uk", "bg", "sr", "mk", "el", "zh", "ja", "ko", "th", "hi")

internal fun uiWantsLatinLabels(): Boolean =
    com.lampp.nmaxconnect.feature.map.ui.AppLocale.effective().language.lowercase() !in NON_LATIN_UI_LANGS

/**
 * Recolor the OpenFreeMap (OpenMapTiles) style for a cleaner look and a proper
 * dark theme that follows the system. We reload the style when the theme flips
 * (see styleKey), so each pass starts from Liberty's defaults — no need to undo.
 * No-ops on non-OpenMapTiles styles (e.g. the MapLibre demo basemap). Keyless.
 */

/** The bottom-most symbol layer on the style (the basemap's first label layer): anything added
 *  below it draws under every label and icon. */

/** A low-ranked office or small practice past this rank in its ~400 m cell is not drawn. */
internal const val GENERIC_HIDE_RANK = 120.0

/** From here the hidden ones draw as dots again (about the 30 ft scale), and from the second
 *  zoom every generic place in the block budget gets its pin and name. */
internal const val GENERIC_REVEAL_ZOOM = 19.5f
internal const val GENERIC_ICON_ZOOM = 20.3f

/** Whether this process's PREVIOUS life ended in a native crash, per the OS's own exit record
 *  (`ApplicationExitInfo`): the only kind of death the GPU-driver sentinel is for. Android 11+
 *  keeps that record; older devices report true (the old any-death behavior) because the
 *  fragile-driver class the sentinel exists for is Android 14. */
internal fun lastExitWasNativeCrash(context: android.content.Context): Boolean {
    if (android.os.Build.VERSION.SDK_INT < 30) return true
    val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        ?: return true
    val last = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull() }
        .getOrNull() ?: return true
    return last.reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE
}

/** How far the center of every map button sits from the screen's end: a 56 dp button at 16 dp. */
internal val MAP_BUTTON_CENTER_DP = 44.dp
