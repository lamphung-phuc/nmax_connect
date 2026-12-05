package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.pm.PackageManager
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.areaZoom
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.ui.Traffic

/** Route line color by congestion: blue when free-flowing, amber/red when the
 *  live traffic-aware time runs meaningfully over the typical time. Traffic-less
 *  routes stay the default blue. */
/** The ahead line while the drive is paused: a muted lavender, distinct from the live blue, the
 *  congestion amber and red and the driven gray, and visible on both themes (a slate gray was
 *  tried first and vanished into the dark map's road fill). */
private const val ROUTE_PAUSED_COLOR = "#9C8AD6"

/** Spans alone color the line: a trip-wide slowdown says nothing about the road under it. */
private const val ROUTE_COLOR = "#1F6FEB"

/** Per-segment live traffic as (startFraction, endFraction, level) along the route,
 *  converting Google's meter offsets to fractions of the route length — drives the
 *  route line's per-segment color (Google-style). Empty when there's no live data. */
private fun routeTrafficSpans(route: com.lampp.nmaxconnect.feature.map.core.model.Route?): List<Triple<Float, Float, Int>> {
    val dist = route?.distanceMeters ?: return emptyList()
    if (dist <= 0.0) return emptyList()
    return route.trafficSpans.map { sp ->
        val s = (sp.startMeters / dist).toFloat().coerceIn(0f, 1f)
        val e = ((sp.startMeters + sp.lengthMeters) / dist).toFloat().coerceIn(0f, 1f)
        Triple(s, e, sp.level)
    }
}

/** The places currently pinned on the map, in marker-index order (so a marker tap maps back to
 *  the right [Place]). Search results win; else the opened place; else the ambient Google POIs
 *  shown on the bare browse map. Dead POIs are dropped from the pins (Google-style). */
private fun displayedPlaces(state: MapUiState): List<Place> = when {
    state.results.isNotEmpty() -> state.results.filterNot { it.permanentlyClosed }
    state.selected != null -> listOf(state.selected)
    else -> emptyList() // ambient Google POIs render as category dots (their own layer), not pins
}

/** The ambient Google POIs actually shown: the bare browse map AND while a single place sheet
 *  is open. Wiping them on select emptied the whole ambient source, so tapping a POI made every
 *  icon around it vanish and closing the sheet re-placed the entire layer (the "POIs reload when
 *  I tap one then exit", user 2026-07-15) - Google keeps the area's icons up around an opened
 *  place. Only the opened place's own ambient copy is dropped, so its icon and label don't
 *  double-draw under the red selection pin. Still hidden while results / a route preview / nav /
 *  replay own the map. Used by BOTH the marker upload and the tap handler, so the
 *  AMBIENT_INDEX_PROP a tap reports always indexes THIS list. */
private fun ambientShownOf(state: MapUiState): List<Place> =
    if (state.results.isEmpty() && !state.navigating && state.activeRoute == null) {
        val sel = state.selected ?: return state.ambientPois
        state.ambientPois.filterNot {
            it.name.equals(sel.name, ignoreCase = true) && it.location.distanceTo(sel.location) < 150.0
        }
    } else {
        emptyList()
    }

// The layer's icon size and collision order read the prominence each place was PAINTED with, the
// same value the view model ranked and capped on (AmbientStability), so a refined pool cannot
// resize or reorder what is already on screen.
private fun ambientMarkersOf(state: MapUiState): List<MapMarker> =
    ambientShownOf(state).map {
        MapMarker(it.name, it.location, it.category, AmbientStability.prominenceOf(it), houseNumber = com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.houseNumber(it.address))
    }

private fun markersOf(state: MapUiState, filteredIds: Set<String>?): List<MapMarker> =
    displayedPlaces(state)
        // The results sheet's filters (Open now / rating / price) report the surviving ids up;
        // pins the LIST dropped must drop off the MAP too (user 2026-07-11). null = no filter on.
        .let { list -> if (filteredIds == null) list else list.filter { it.id in filteredIds } }
        // A custom map's markers draw as pins in their own icon and color (savedPinData); here they
        // only frame the view and keep the tap index, except the one that is selected.
        .map {
            MapMarker(it.name, it.location, it.category, rating = it.rating, fuelPrice = it.fuelPrice, drawn = !it.ownPin() || it.id == state.selected?.id, areaZoom = it.areaZoom())
        }

/** How many leading search results the map frames (the list holds the rest). */
private const val SEARCH_FIT_LEAD = 12

private fun Place.ownPin() = pinColor != null || pinIconUrl != null || id.startsWith(MapViewModel.ROUTE_ROW_ID)

/** The map itself. Split out of MapScreen on 2026-09-18 for the same reason as the blocks
 *  below it: the MapCanvas call ran ~220 lines of named arguments, several of them inline
 *  `when` / `run` / `remember` expressions, and all of that bytecode counted toward MapScreen's
 *  own method size (argument lists do; content lambdas do not). The four callbacks that write
 *  MapScreen's local state are hoisted as parameters; everything the map alone reads is built
 *  here. */
@Composable
internal fun MapSurface(
    state: MapUiState,
    vm: MapViewModel,
    hasLocation: () -> Boolean,
    driveFollowing: Boolean,
    filteredResultIds: Set<String>?,
    cameraBottomInset: Int,
    cameraLeftInset: Int,
    topCardBottomPx: Int,
    navBannerBottomPx: Int,
    navBarTopPx: Float,
    navOverviewTick: Int,
    navRecenterTick: Int,
    onNavRecenter: () -> Unit,
    metersPerPixelState: MutableState<Double>,
    puckScreen: PuckScreen,
    mapDpad: MapDpadController,
    onMapTap: () -> Unit,
    onUserPan: () -> Unit,
    onOverlayState: (String) -> Unit,
    onNavZoomOverride: (Boolean) -> Unit,
) {
    // The MAP can be lit apart from the chrome (Settings > Appearance > Map): the style, the route
    // colors and the map's own overlays take these; sheets, cards and bars keep the app theme.
    // Resolved HERE, not in MapScreen, whose method is at ART's verifier limit (PipNavOverlay).
    val mapDark = com.lampp.nmaxconnect.feature.map.ui.theme.isMapDark()
    val mapAmoled = com.lampp.nmaxconnect.feature.map.ui.theme.isMapAmoled()
    val context = LocalContext.current
    // The chosen look (Settings > Appearance > Map look), swapped for its cached
    // Roboto-glyph patch when MapFonts has it ready (reactive - flips once the first
    // refresh lands). Offline REGION DEFINITIONS deliberately keep the plain URL (see MapFonts).
    val mapStyleUri = MapFonts.effective(com.lampp.nmaxconnect.feature.map.ui.MapLook.style.value.uri)
    // Roads already DRIVEN (entered by maneuvers up to the current step) + ref variants: the nav
    // label bubbles must never call out the road being driven (Google labels only streets you
    // cross), but the exclusion is per-step ON PURPOSE - the first cut excluded the WHOLE route,
    // which hid exactly the label that matters most: the road you are about to turn onto ("the
    // name of it needs to be right there", user 2026-07-16). Ref variants cover the basemap's
    // bare-number `ref` prop ("5") and the OSRM spelling ("I 5").
    // The turn you are about to make gets its own BLUE bubble at the corner (navTurnCallout), so
    // its street is left out of the white ones here.
    val turnCalloutRoad = remember(state.activeRoute, state.navigating, state.nav.stepIndex) {
        if (!state.navigating) null else turnCalloutRoadOf(state.activeRoute?.maneuvers?.getOrNull(state.nav.stepIndex))
    }
    val navLabelExclude = remember(state.activeRoute, state.navigating, state.nav.stepIndex) {
        if (!state.navigating) emptyList() else (
            state.activeRoute?.maneuvers
                ?.take(state.nav.stepIndex.coerceAtLeast(0))
                ?.flatMap { m ->
                    val refDigits = m.ref?.filter { it.isDigit() }
                    listOfNotNull(m.road, m.ref, refDigits)
                }.orEmpty() + listOfNotNull(turnCalloutRoad)
            )
            .filter { it.isNotBlank() }.distinct()
    }
    // The next two maneuvers' target roads are force-INCLUDED in the label pass: a turn target
    // often meets the route at a shared junction vertex, which a proper-crossing test can miss.
    val navUpcomingRoads = remember(state.activeRoute, state.navigating, state.nav.stepIndex) {
        if (!state.navigating) emptyList() else state.activeRoute?.maneuvers
            ?.drop(state.nav.stepIndex)?.take(2)
            ?.mapNotNull { m -> m.road?.takeIf { it.isNotBlank() && it != turnCalloutRoad } }.orEmpty()
    }
    // Saved-place pins for the browse map (issue #171): each list place carries its list's
    // icon+color, quick-saves ride the default bookmark blue; deduped by place id (a place in
    // several lists draws once, newest list wins). Empty while a result set / nav / replay /
    // Street View owns the map.
    // Also off while the route chooser is up: only the trip's own pins draw there (2026-09-30).
    // Custom maps (issue #669): the previewed one and every saved list's shapes, less hidden layers.
    val mapShapes = remember(state.pendingImport, state.pendingHiddenLayers, state.lists, state.navigating) {
        // Not during a drive: the road and the route are what the map is for then.
        if (state.navigating) emptyList() else
            // A saved shape being changed is drawn once, as the drawing.
            state.pendingImport?.shapes.orEmpty().filter { it.layer == null || it.layer !in state.pendingHiddenLayers } +
                state.lists.flatMap { l -> l.shapes.filter { (it.layer == null || it.layer !in l.hiddenLayers) } }
    }
    val homeLabel = stringResource(R.string.shortcut_home)
    val workLabel = stringResource(R.string.shortcut_work)
    val savedPinData =
        remember(state.lists, state.saved, state.home, state.work, state.results, state.navigating, state.directionsOpen) {
            if (state.navigating || state.directionsOpen) emptyList()
            // A custom map on screen (opened from a link or from its saved list): its markers, as it drew them.
            else if (state.results.isNotEmpty()) state.results.filter { it.pinColor != null || it.pinIconUrl != null }
                .map { SavedPin(it.location.lat, it.location.lng, "place", it.pinColor ?: 0xFF1A73E8, it.pinIconUrl, name = it.name) to it }
            else buildList {
                val seen = HashSet<String>()
                // Home and Work first, as a house and a suitcase: the same place in a list or bookmarked draws once.
                listOf(state.home to ("home" to homeLabel), state.work to ("work" to workLabel)).forEach { (sp, kind) ->
                    if (sp != null && seen.add(sp.id)) {
                        add(
                            SavedPin(sp.lat, sp.lng, kind.first, 0xFF1A73E8, name = kind.second, big = true) to
                                com.lampp.nmaxconnect.feature.map.core.model.Place(id = sp.id, name = kind.second, location = sp.location, address = sp.address),
                        )
                    }
                }
                state.lists.forEach { l ->
                    l.places.forEach { lp ->
                        if (lp.layer != null && lp.layer in l.hiddenLayers) return@forEach // a custom map's hidden layer (#669)
                        if (seen.add(lp.id)) add(
                            SavedPin(
                                lp.lat, lp.lng, lp.icon ?: l.icon, lp.color ?: l.color,
                                lp.iconUrl.takeIf {
                                    lp.icon == null
                                },
                                name = lp.name
                            ) to lp.toPlace()
                        ) // its own icon first (#629), its own color (#669)
                    }
                }
                state.saved.forEach { sp ->
                    if (seen.add(sp.id)) {
                        add(
                            SavedPin(sp.lat, sp.lng, sp.icon ?: "bookmark", 0xFF1A73E8, name = sp.name) to
                                com.lampp.nmaxconnect.feature.map.core.model.Place(id = sp.id, name = sp.name, location = sp.location, address = sp.address),
                        )
                    }
                }
            }
        }
    val chooserUp = state.directionsOpen && !state.navigating
    val chooserDest = if (state.directionsReversed) state.directionsOrigin else state.selected
    // Transit lines (the plain highlight and the colored lines) are off while a route is on
    // screen, chooser or drive: in a big city they buried the route, and the colored lines'
    // orange and red read as traffic (user 2026-10-02).
    val routeUp = (state.directionsOpen || state.navigating) && state.activeRoute != null
    MapCanvas(
        styleUri = mapStyleUri,
        myLocation = state.myLocation,
        myBearing = state.myBearing,
        // Coarse-only permission always means a vague position, even before a fresh fix
        // reports its accuracy (Android hands coarse apps a fix only every few minutes): fall
        // back to the ~2 km grid Android fuzzes coarse locations to, so the halo shows at once.
        myAccuracyM = state.myAccuracyM ?: if (hasLocation() && androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.ACCESS_FINE_LOCATION,
            ) != PackageManager.PERMISSION_GRANTED
        ) 2000f else null,
        mySpeed = state.mySpeed,
        myFixRaw = state.myFixRaw,
        mySpeedRaw = state.mySpeedRaw,
        compassHeading = state.compassHeading,
        locationStale = state.myLocationStale,
        cameraTarget = state.center,
        cameraTargetZoom = state.centerZoom,
        openZoom = state.startZoom,
        recenterTick = state.recenterTick,
        cameraBottomInsetPx = cameraBottomInset,
        cameraLeftInsetPx = cameraLeftInset,
        // The DRAWN line has its short median jogs straightened (RouteSmoothing, user 2026-10-03);
        // the arrow rides the same line, guidance keeps the router's.
        routePolyline = state.activeRoute?.let {
            it.drawPolyline ?: it.polyline
        }.let { p ->
            remember(p) {
                if (p == null) emptyList() else com.lampp.nmaxconnect.feature.map.core.nav.RouteSmoothing.roundBends(com.lampp.nmaxconnect.feature.map.core.nav.RouteSmoothing.removeZigzags(com.lampp.nmaxconnect.feature.map.core.nav.RouteSmoothing.straightenCircles(p)))
            }
        },
        // A PAUSED drive draws its line in slate (user 2026-09-21): the map should say the
        // guidance is on hold without reading the bar. Traffic spans keep their colors.
        routeColor = if (state.navPaused) ROUTE_PAUSED_COLOR else ROUTE_COLOR,
        // Paused: one color end to end, no traffic colors over the lavender.
        // Remembered lists below: MapCanvas reruns on every fix, and a remembered list compares equal by identity.
        routeTrafficSpans = remember(state.navPaused, state.activeRoute) {
            if (state.navPaused) emptyList() else routeTrafficSpans(state.activeRoute)
        },
        // Grayed, tappable alternates (Google-style): the chooser's, or mid-drive the drive's own.
        alternates = remember(state.navigating, state.navAlternates, state.routes, state.activeRoute) {
            if (state.navigating) state.navAlternates.mapIndexed { i, a -> i to a.route.polyline } else run {
                val activeIdx = state.routes.indexOf(state.activeRoute)
                state.routes.mapIndexedNotNull { i, r ->
                    if (i != activeIdx && r.polyline.size >= 2) i to r.polyline else null
                }
            }
        },
        // Alternates are a faded version of the route blue with a darker outline (discussion
        // #639): the old gray read as one more road on a dense grid. "fill|edge".
        // Second pass the same day: the first fill (#A9C6F8) still read as near white on the
        // light map, so both are a clearer blue.
        // Third pass: on the DARK map (not AMOLED) a mid blue is the roads' own family and
        // still sank in (same reporter, who drives in dark). There the alternate is a pale fill
        // inside a route-blue outline, lighter than any road and edged in the one color nothing
        // else on the map uses. AMOLED and light keep the blue fill.
        altColor = when {
            mapDark && !mapAmoled -> "#DCE7FF|#2F7BF0"
            mapDark -> "#7C9FE0|#0E2247"
            else -> "#7FA9F0|#3566C4"
        },
        onSelectAlternate = { i -> if (state.navigating) vm.takeNavAlternate(i) else vm.selectRoute(i) },
        // Every route wears its time on the map, placed where it runs apart from the others;
        // tapping a bubble picks that route. Both choosers (the classic one since 2026-09-17).
        routeBubbles = if (state.navigating) navAlternateBubbles(state) else if (state.directionsOpen && state.routes.size > 1) {
            remember(state.routes, state.activeRoute) {
                routeBubblesFor(state.routes, state.routes.indexOf(state.activeRoute).coerceAtLeast(0))
            }
        } else emptyList(),
        // ROUTE CHOOSER: only the trip's own points draw. The rest of the search results are
        // noise once you are choosing a route, and they crowd the very pins that matter
        // (user 2026-09-17). The destination keeps its own place pin (2026-09-30: a flag over
        // it read as a second thing); no rating bubble, the pin says what it is.
        markers = remember(chooserUp, chooserDest, state.results, state.selected, filteredResultIds) {
            if (chooserUp) listOfNotNull(chooserDest?.let { MapMarker(it.name, it.location, it.category) }) else markersOf(state, filteredResultIds)
        },
        holdViewMinHits = if (state.resultsBranchesLoaded) Int.MAX_VALUE else if (com.lampp.nmaxconnect.feature.map.core.search.SearchKind.isName(
                state.query,
                state.results.map {
                    it.name
                }
            )
        ) HOLD_VIEW_HITS_NAME else HOLD_VIEW_HITS_KIND,
        // Stops on the way stay framed by the route they are on, not by the first few results.
        // Not mid-search: the pins up then are the previous search's, somewhere else.
        frameMarkers = state.results.isNotEmpty() && state.selected == null && !state.resultsCollapsed && state.alongRouteDest == null && !state.searching,
        holdMarkerFit = state.selected != null,
        // The endpoints card's measured bottom edge: the route fit frames start/end in the
        // strip between the card and the chooser instead of hiding either behind chrome.
        // The stops editor hides the card, so the fit gets its strip back.
        cameraTopInsetPx = if ((state.directionsOpen && !state.navigating && !state.editingStops) || state.alongRouteDest != null) topCardBottomPx else 0,
        // A pan folds the stop list, and that must not snap the map back to the whole route.
        holdRouteFit = state.alongRouteDest != null && state.resultsCollapsed,
        // Numbered stop pins while the trip UI is active (chooser, editor or the drive itself).
        stopPins = remember(state.directionsOpen, state.navigating, state.directionsWaypoints) {
            if (state.directionsOpen || state.navigating) state.directionsWaypoints.map { it.location } else emptyList()
        },
        candidatePin = state.navTapCandidate?.location?.takeIf { state.navigating },
        // The flag is left for a trip that ends at "your location", which has no place to draw.
        destinationPin = if (chooserUp && chooserDest == null) state.myLocation else null,
        navMode = state.navigating,
        navLabelExclude = navLabelExclude,
        navUpcomingRoads = navUpcomingRoads,
        onNavRoadLatin = { vm.onNavRoadLatin(it) },
        // Follow yields to a manual pan AND to step preview: the per-frame follow ticker used
        // to keep re-pointing the camera at the puck while a banner swipe was trying to fly to
        // the previewed turn - the two fought at 60 fps (user 2026-07-14). The puck itself
        // keeps updating either way; only the camera steps aside.
        navFollowing = !state.navCameraDetached && state.previewStepIndex == null,
        navNorthUp = state.navNorthUp,
        // The compass below the nav card is the heading-up/north-up toggle during a drive
        // (a reorient-to-north tap would be overridden by the follow a frame later anyway).
        // Detached (a pan, overview or step preview), the follow camera is not drawing, so a bare
        // toggle showed nothing: switch the mode and re-center so the change is visible.
        onCompassTap = {
            if (!state.navigating) false
            else {
                vm.toggleNavNorthUp()
                if (state.navCameraDetached || state.previewStepIndex != null) onNavRecenter()
                true
            }
        },
        poisEnabled = com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.showPois.value,
        // The POI bitmaps are fixed pixels, so below hdpi they render physically huge (a 240x320
        // phone at 120 dpi, issue #400, showed pins a fifth of the screen wide). Below 1.75x the
        // default shrinks with the density; the Settings multiplier still applies on top.
        poiIconScale = com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.iconScale.floatValue * lowDensityIconScale(LocalDensity.current.density),
        // No density correction on labels: see the parameter's note in MapCanvas.
        poiLabelScale = com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.iconScale.floatValue,
        onNavPanned = vm::onNavPanned,
        ambientCoversView = state.ambientCoversView,
        // Grabbing the map with a sheet up drops it down out of the way so the map is yours
        // to look at (Google does the same): the results sheet to its bar, the place sheet to
        // its minimized card. The bar / a drag brings them back.
        // A start view that is not the phone's position holds the map until the locate button.
        driveFollowing = driveFollowing && !state.startHold,
        onMapTap = onMapTap,
        onUserPan = onUserPan,
        onScaleChanged = { metersPerPixelState.value = it },
        onOverlayState = onOverlayState,
        darkTheme = mapDark,
        amoled = mapAmoled,
        // Off-nav: the whole-map raster when the user toggles it on. During nav we
        // DON'T wash the whole map — the user asked for traffic on "just the road
        // we're on, not all of it", so the route line itself is colored per-segment
        // from the directions traffic spans (MapCanvas.routeGradientStops /
        // DirectionsParser.parseTrafficSpans); the whole-map overlay stays off unless
        // the user explicitly enables it in Settings → Map.
        trafficOn = Traffic.on.value,
        transitOn = com.lampp.nmaxconnect.feature.map.ui.TransitLayer.on.value && !routeUp,
        transitMetro = com.lampp.nmaxconnect.feature.map.ui.TransitLayer.metro.value,
        transitTrains = com.lampp.nmaxconnect.feature.map.ui.TransitLayer.trains.value,
        // Off while a route is on screen (chooser or drive): in a big city the colored
        // rail lines buried the route, and their orange and red read as traffic (user 2026-10-02).
        transitLines = if (routeUp) emptyList() else state.transitLines,
        satelliteOn = com.lampp.nmaxconnect.feature.map.ui.SatelliteLayer.on.value,
        satDeep = state.satDeep,
        topographyOn = com.lampp.nmaxconnect.feature.map.ui.Topography.on.value,
        previewTarget = state.previewStepIndex?.let { state.activeRoute?.maneuvers?.getOrNull(it)?.location },
        navOverviewTick = navOverviewTick,
        navRecenterTick = navRecenterTick,
        onNavZoomOverride = onNavZoomOverride,
        onPuckScreen = { x, y -> puckScreen.set(Offset(x, y)) },
        onPoiTap = vm::onPoiTap,
        onMarkerTap = { i -> if (!chooserUp) displayedPlaces(state).getOrNull(i)?.let(vm::selectPlace) },
        parkingSpot = state.parkingSpot,
        onParkingTap = { vm.showParkedCar(context.getString(R.string.map_parked_car)) },
        // Saved places stick out while browsing (issue #171): every list place + quick-save
        // draws its list's icon/emoji in the list's color. Hidden while a result set owns the
        // map (a list's own results would double-draw) and during nav/replay (declutter).
        savedPins = remember(savedPinData) { savedPinData.map { it.first } },
        // Custom maps (issue #669): the previewed one and every saved list that carries shapes.
        shapes = mapShapes,
        onShapeTap = { i, at -> mapShapes.getOrNull(i)?.let { vm.openShape(it, at) } },
        fitLeadCount = if (state.openListId == null && state.pendingImport == null) SEARCH_FIT_LEAD else Int.MAX_VALUE,
        onSavedPinTap = { i -> savedPinData.getOrNull(i)?.second?.let(vm::selectPlace) },
        // No stale ambient dots mid-drive: the fetch pauses during nav, and the basemap POIs
        // (kept visible in nav now) cover the gas-station-on-the-way case without duplicates.
        ambientPois = remember(state.navigating, state.results, state.activeRoute, state.selected, state.ambientPois) {
            if (state.navigating) emptyList() else ambientMarkersOf(state)
        },
        buildingOverlays = state.buildingOverlays,
        addressOverlays = state.addressOverlays,
        placesOverlays = state.placesOverlays,
        hiddenOpenPlaceIds = state.hiddenOpenPlaceIds,
        ambientClosed = remember(state.navigating, state.ambientClosed) {
            if (state.navigating) emptyList() else state.ambientClosed.map { MapMarker(it.name, it.location, it.category) }
        },
        onOpenPlaceClosed = vm::onOpenPlaceClosed,
        placesPending = state.placesPending,
        placesOneSet = state.placesOneSet,
        osmBusinesses = com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.osmBusinesses.value,
        hideCivic = !com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.showCivic.value,
        // The exit you are taking, for the green callout on the map: only a numbered exit off
        // a ramp or a fork, and only while its own step is the one being guided.
        navTapPlaces = com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.navTapPlaces.value,
        navExitCallout = if (!state.navigating) null else remember(state.activeRoute, state.nav.stepIndex) {
            val m = state.activeRoute?.maneuvers?.getOrNull(state.nav.stepIndex)
            val ramp = m?.type in setOf(
                com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.RAMP_LEFT, com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.RAMP_RIGHT,
                com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.FORK_LEFT, com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.FORK_RIGHT,
                com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.KEEP_LEFT, com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.KEEP_RIGHT,
            )
            val label = if (m != null && ramp) com.lampp.nmaxconnect.feature.map.core.nav.ExitLabel.of(m.instruction) else null
            val poly = state.activeRoute?.polyline.orEmpty()
            when {
                m == null || label == null -> null
                poly.size < 2 -> m.location to label
                else -> {
                    // ON THE RAMP, not on the freeway beside it (user 2026-09-17): the maneuver
                    // point is where the ramp leaves, so walk a little way down the route past it.
                    val cum = com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.cumulative(poly)
                    val at = com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.alongMeters(poly, cum, m.location, 120.0)
                    val p = if (at == null) m.location else com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.pointAt(poly, cum, at + EXIT_CALLOUT_AHEAD_M)
                    p to label
                }
            }
        },
        // The street the next TURN enters, in a blue bubble with its tail on the corner: the name
        // right where you turn, the way Google labels it.
        navTurnCallout = if (turnCalloutRoad == null) null else remember(state.activeRoute, state.nav.stepIndex, state.roadNameLatin, state.trafficControls) {
            val m = state.activeRoute?.maneuvers?.getOrNull(state.nav.stepIndex)
            val poly = state.activeRoute?.polyline.orEmpty()
            val label = turnCalloutRoad.let { r ->
                if (state.roadNameLatin.isEmpty()) r
                else com.lampp.nmaxconnect.feature.map.core.voice.SpokenScript.forDisplay(r, com.lampp.nmaxconnect.feature.map.ui.AppLocale.effective().language, state.roadNameLatin)
            }
            when {
                m == null -> null
                poly.size < 2 -> m.location to label
                else -> {
                    val cum = com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.cumulative(poly)
                    val at = com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.alongMeters(poly, cum, m.location, 120.0)
                    // Farther along the new street while a drawn light, stop sign or camera is under
                    // the spot (2026-10-03): lights stand on the corner, and the callout never yields.
                    val furniture = state.trafficControls.map { it.loc }
                    val p = if (at == null) m.location else TURN_CALLOUT_STEPS_M.asSequence()
                        .map { com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.pointAt(poly, cum, at + TURN_CALLOUT_AHEAD_M + it) }
                        .firstOrNull { q -> furniture.none { it.distanceTo(q) < TURN_CALLOUT_CLEAR_M } }
                        ?: com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.pointAt(poly, cum, at + TURN_CALLOUT_AHEAD_M)
                    p to label
                }
            }
        },
        inNavOverview = state.inNavOverview,
        navShields = remember(state.activeRoute, state.navigating) {
            val r = state.activeRoute
            if (!state.navigating || r == null) emptyList()
            else com.lampp.nmaxconnect.feature.map.core.nav.RouteShields.points(r)
        },
        basemapArchive = state.basemapArchive,
        onOpenPlaceTap = vm::onOpenPlaceTap,

        trafficControls = state.trafficControls,
        // Hide the tapped stop's own badge while it is selected - the red selected-place pin
        // drops at the same coordinate and the two bus glyphs stacked read as a glitch
        // (user 2026-07-13). Structural list equality keeps the identity gate quiet.
        transitStops = state.transitStops.filter { st -> state.selected?.id != "gtfs:${st.stopId}" && com.lampp.nmaxconnect.feature.map.ui.TransitLayer.showsStop(st.modes) },
        onTransitStopTap = vm::onTransitStopTap,
        navBannerBottomPx = if (state.navigating) navBannerBottomPx else 0,
        navBarTopPx = navBarTopPx,
        // Index into the SHOWN list (the same one ambientMarkersOf uploads), not the raw
        // pool - while a place is open the shown list drops the selected place's copy, so
        // raw-pool indices would be off by one past it.
        onAmbientTap = { i -> ambientShownOf(state).getOrNull(i)?.let(vm::selectPlace) },
        onCameraIdle = vm::onCameraIdle,
        onMapLongPress = vm::onMapLongPress,
        onAddressLabelTap = vm::onAddressLabelTap,
        onViewport = vm::onViewport,
        dpadController = mapDpad,
        modifier = Modifier.fillMaxSize(),
    )
}

/** Mid-drive, each alternate's time against the route ("+3 min", "-2 min", "Same time") where it runs apart from it. */
@Composable
private fun navAlternateBubbles(state: MapUiState): List<com.lampp.nmaxconnect.feature.map.ui.map.RouteBubble> {
    val route = state.activeRoute ?: return emptyList()
    val alts = state.navAlternates
    val lines = alts.map { it.route.polyline }
    val points =
        remember(route.polyline, lines) { if (alts.isEmpty()) emptyList() else RouteBubblePoints.of(listOf(route.polyline) + lines).drop(1) }
    val same = stringResource(R.string.nav_alt_same_time)
    return alts.mapIndexedNotNull { i, a ->
        val at = points.getOrNull(i) ?: return@mapIndexedNotNull null
        val d = a.deltaSeconds
        val label = when {
            kotlin.math.abs(d) < 60 -> same
            d > 0 -> "+" + com.lampp.nmaxconnect.feature.map.ui.formatDuration(d)
            else -> "−" + com.lampp.nmaxconnect.feature.map.ui.formatDuration(-d)
        }
        com.lampp.nmaxconnect.feature.map.ui.map.RouteBubble(index = i, at = at, label = label, selected = false)
    }
}

/** Where each route's time bubble goes (the Google-style chooser experiment): on the part of the
 *  route that runs farthest from the other routes, so the bubbles sit where the choices differ
 *  instead of stacking on the shared stretch. Sampled (routes can be thousands of points long). */
private fun routeBubblesFor(
    routes: List<com.lampp.nmaxconnect.feature.map.core.model.Route>,
    activeIdx: Int,
): List<com.lampp.nmaxconnect.feature.map.ui.map.RouteBubble> {
    if (routes.isEmpty()) return emptyList()
    // Where each bubble goes is RouteBubblePoints' job (a route's own stretch, never a shared one).
    val points = RouteBubblePoints.of(routes.map { it.polyline })
    return routes.mapIndexedNotNull { i, r ->
        val at = points[i] ?: return@mapIndexedNotNull null
        val eta = r.durationInTrafficSeconds ?: r.durationSeconds
        com.lampp.nmaxconnect.feature.map.ui.map.RouteBubble(
            index = i,
            at = at,
            label = com.lampp.nmaxconnect.feature.map.ui.formatDuration(eta),
            selected = i == activeIdx,
        )
    }
}
