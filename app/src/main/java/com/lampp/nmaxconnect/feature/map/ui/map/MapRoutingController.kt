package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.data.CalibrationNeededException
import com.lampp.nmaxconnect.feature.map.core.data.MapDataSource
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.Route
import com.lampp.nmaxconnect.feature.map.core.model.TravelMode
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.core.nav.NavSession
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.NAV_STOP_MATCH_M
import com.lampp.nmaxconnect.feature.map.ui.place.LinkTrip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Route chooser, stops & full-trip editor, nav-tap detours, saved routes, step preview,
 * auto-start, and dash-initiated `startNavTo`, split out of [MapViewModel].
 */
internal class MapRoutingController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val dataSource: MapDataSource,
    private val navSession: NavSession,
    private val savedRouteStore: com.lampp.nmaxconnect.feature.map.core.data.SavedRouteStore,
    private val host: Host,
) {
    interface Host {
        var destination: LatLng?
        var launchLink: Boolean
        val mapCenter: LatLng?
        var linkFindSlot: Int
        var linkStopSlots: List<Int>
        var linkTripFor: Pair<LatLng, List<LatLng>>?
        fun cancelLinkTripJob()
        fun clearLinkTrip()
        fun clearLinkPlan()
        fun takePlanFor(dest: LatLng, origin: LatLng, stops: List<LatLng>): List<LatLng>?
        fun stopNav()
        fun startNavImmediate()
        fun startLocation()
        fun selectPlace(p: Place)
        val openedShape: com.lampp.nmaxconnect.feature.map.core.model.MapShape?
        fun openShapeTrip(shape: com.lampp.nmaxconnect.feature.map.core.model.MapShape)
        fun withListNote(p: Place): Place
        fun navStopsForEditor(): List<Place>
        fun navRemainingStops(): List<NavSession.NavStop>
        fun addStopDuringNav(p: Place)
        fun flashStatus(msg: String, millis: Long = 4500L)
        fun showStatus(msg: String, voiceAction: Boolean = false)
        suspend fun roadFeaturesCoverRoute(poly: List<LatLng>): MapViewModel.RoadCover
    }

    // Single-flight directions so a late reply can't overwrite newer state / resurrect a route the user
    // backed out of. Each route() supersedes the previous; a directionsOpen/mode guard is the belt-and-
    // suspenders for the back-out (audit 2026-07-06). Canceled by clearRoute/clearSelection.
    var routeJob: Job? = null

    // Whether the directions chooser is collapsed to its Start bar. UI-owned (the panel's drag
    // physics live in DirectionsPanel), mirrored here by MapScreen so the route-through-here
    // long-press can gate on it - only read while directionsOpen, so a stale value between
    // sessions is harmless (the panel re-reports on composition).
    var directionsMinimized = false

    /** MapScreen mirrors the chooser's collapsed state (DirectionsPanel onCollapsedChange). */
    fun onDirectionsCollapsed(minimized: Boolean) { directionsMinimized = minimized }

    /** Back out of the directions preview to the place sheet: drop the route,
     *  keep the place selected (so back peels one layer at a time). */
    fun clearRoute() {
        _state.update { it.copy(openSavedRouteId = null) }
        // Backing out of a link's trip while its places load stops the lookups too.
        host.cancelLinkTripJob()
        host.clearLinkTrip()
        autoStartOnRoute = false // backing out of directions cancels a pending auto-start (issue #272)
        host.destination = null
        routeJob?.cancel() // an in-flight directions fetch must not repopulate the route we're backing out of
        _state.update {
            it.copy(
                routes = emptyList(), activeRoute = null, directionsOpen = false,
                showSteps = false, previewStepIndex = null,
                directionsOrigin = null, pickingOrigin = false, pickingDest = false, directionsReversed = false,
                directionsWaypoints = emptyList(), pickingStop = false, pickOnMap = null,
                alongRouteDest = null, editingStops = false,
            )
        }
    }

    fun openSteps() { stepPickedInList = false; _state.update { it.copy(showSteps = true) } }

    /** Closing the step list ends a step preview, except the close that follows picking a step in
     *  it: the list dropped so the map can show that step. */
    fun closeSteps() {
        val picked = stepPickedInList
        stepPickedInList = false
        _state.update { if (picked) it.copy(showSteps = false) else it.copy(showSteps = false, previewStepIndex = null) }
    }
    private var stepPickedInList = false

    /** Tapped a step in the list → preview that maneuver's spot on the map. From the route
     *  overview the preview takes the camera, and resuming goes back to the car. */
    fun previewStep(index: Int) {
        if (_state.value.showSteps) stepPickedInList = true
        _state.update {
            if (it.inNavOverview) it.copy(previewStepIndex = index, inNavOverview = false, navCameraDetached = false)
            else it.copy(previewStepIndex = index)
        }
    }

    /** Leave step-preview (the banner swipe / steps list) and return to live nav. */
    fun clearPreview() = _state.update { it.copy(previewStepIndex = null) }

    /**
     * Set when Directions was entered via the place sheet's START pill (issue #272): the moment a
     * route lands, begin guidance instead of parking on the picker. Consumed once - a later route
     * refetch (a mode change, an added stop) must not re-launch nav behind the user.
     */
    @Volatile var autoStartOnRoute = false
        set(v) { field = v; if (v) autoStartArmedAtMs = android.os.SystemClock.elapsedRealtime() }

    @Volatile private var autoStartArmedAtMs = 0L

    /** A start is waiting for its route. It lapses after [AUTO_START_TTL_MS]: a link that found
     *  no place, or a search that failed, must not start the next route the user opens. */
    fun autoStartPending(): Boolean =
        autoStartOnRoute && android.os.SystemClock.elapsedRealtime() - autoStartArmedAtMs < AUTO_START_TTL_MS

    /** A directions fetch is in flight (the Start cover waits on it). */
    fun routeBusy(): Boolean = routeJob?.isActive == true

    fun consumeAutoStart(): Boolean {
        val pending = autoStartPending()
        autoStartOnRoute = false
        return pending
    }

    /** Directions for the selected place, launching guidance as soon as a route exists. */
    fun startNavToSelected() {
        autoStartOnRoute = true
        routeToSelected()
    }

    /** NmaxConnect: the dash started a trip, so plan it here as a motorbike trip and start, whichever tab
     *  is showing (the auto-start pill is read by the map screen, which may not be composed). */
    fun startNavTo(p: Place) {
        scope.launch {
            // A live drive keeps writing its route back into activeRoute and startNav ignores a second start,
            // so picking Home while riding to Work kept the Work drive: end it first.
            if (_state.value.navigating) host.stopNav()
            clearRoute()
            host.startLocation()
            host.selectPlace(p)
            val planned = kotlinx.coroutines.withTimeoutOrNull(DASH_TRIP_WAIT_MS) {
                _state.first { it.myLocation != null }
                routeToSelected()
                _state.first { it.activeRoute != null }
            }
            if (planned != null) startNav()
        }
    }

    /** A result card's Directions pill. While the list is a pick for a trip already being
     *  planned (a stop, a new start or end, a stop along the way) or for a live drive, the pick
     *  is the whole action: [selectPlace] makes it, and routing to "the selected place" after it
     *  would start a fresh trip to the old destination and drop every stop. */
    fun directionsTo(p: Place) {
        val s = _state.value
        val picking = s.navigating || s.alongRouteDest != null || s.pickingStop || s.pickingDest || s.pickingOrigin
        host.selectPlace(p)
        if (!picking) routeToSelected()
    }

    fun routeToSelected() {
        // A fresh trip is no longer the saved route it may have been opened from (openSavedRoute
        // sets the id again after calling this).
        _state.update { it.copy(openSavedRouteId = null) }
        val sel = _state.value.selected ?: return
        // A custom map's planned route: Directions opens the trip through its stops.
        if (sel.id.startsWith("shape:")) host.openedShape?.takeIf { it.stops.size >= 2 }?.let { host.openShapeTrip(it); return }
        // Start each directions session clean — don't inherit a custom origin, stops, or
        // pick-mode left over from a previous place's directions.
        _state.update {
            it.copy(directionsOpen = true, directionsReversed = false, directionsOrigin = null, pickingOrigin = false, pickingDest = false, directionsWaypoints = emptyList(), pickingStop = false)
        }
        _state.update { it.copy(avoidTolls = false, avoidHighways = false, avoidFerries = false) }
        syncRoutingAvoid()
        // A fresh trip carries no link's dragged points or not-found note: a link's trip sets
        // those itself (openTripLink) and never comes through here.
        host.clearLinkPlan()
        host.clearLinkTrip()
        route()
    }

    /** Swap origin and destination — route the other way (you ⇄ the place). The stop list is
     *  physically reversed too, so STORED order always == DISPLAYED order == TRAVEL order — otherwise
     *  the panel would list stops opposite to how they're driven and the reorder arrows would act
     *  inverted on a reversed trip. */
    fun swapDirections() {
        _state.update {
            it.copy(
                directionsReversed = !it.directionsReversed,
                directionsWaypoints = it.directionsWaypoints.reversed(),
            )
        }
        route()
    }

    /** Tapped the directions "From" row → the next search pick becomes the origin
     *  (not a destination). The UI opens the search overlay; [setDirectionsOrigin] or
     *  [cancelPickOrigin] ends the mode. */
    // Every pick starts CLEAN (issue #405, 2026-09-13): the destination search's results were
    // still in state, so the picker's first keystroke flipped the overlay off the entry page,
    // the field lost focus after one character, and a stale list sat under the picker.
    fun beginPickOrigin() = _state.update {
        it.copy(pickingOrigin = true, pickingDest = false, query = "", suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList(), results = emptyList(), resultsCollapsed = false)
    }

    fun cancelPickOrigin() = _state.update { it.copy(pickingOrigin = false, pickingDest = false) }

    /** Tapped the directions DESTINATION row → the next search pick replaces the destination,
     *  keeping the origin and stops (issue #170 — Google lets you edit both ends;
     *  backing out and retyping lost the custom origin). [setDirectionsDestination] or
     *  [cancelPickDestination] ends the mode. */
    fun beginPickDestination() = _state.update {
        it.copy(pickingDest = true, pickingOrigin = false, pickingStop = false, query = "", suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList(), results = emptyList(), resultsCollapsed = false)
    }

    fun cancelPickDestination() = _state.update { it.copy(pickingDest = false) }

    /** Swap the destination for [p] and re-route: the chooser stays open, origin + stops stay.
     *  The per-place content (reviews/photos/boards) resets like a fresh selection so closing
     *  the chooser later shows [p]'s own sheet, not the old destination's leftovers. */
    fun setDirectionsDestination(p: Place) {
        routeJob?.cancel()
        _state.update {
            it.copy(
                selected = host.withListNote(p), pickingDest = false, pickOnMap = null,
                directionsOpen = true, results = emptyList(), query = "", suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList(),
                reviews = emptyList(), reviewsLoading = false, reviewsFound = 0, photosLoading = false,
                loadingDetails = false, placesHere = emptyList(),
            )
        }
        route()
    }

    fun chooseDestOnMap() = _state.update { it.copy(pickingDest = false, pickOnMap = shownPick(MapPick.DEST, it)) }

    /** [pickOnMap] holds the end as the user sees it, which a swapped trip turns around: there the
     *  row labeled End edits [MapUiState.directionsOrigin], and its crosshair asked for "the starting
     *  point" (issue #839). [role] is the end being edited; the answer is the one on screen. The
     *  same flip takes a shown end back to the one to set ([applyMapPick]). */
    private fun shownPick(role: MapPick, s: MapUiState = _state.value): MapPick = when {
        !s.directionsReversed -> role
        role == MapPick.ORIGIN -> MapPick.DEST
        role == MapPick.DEST -> MapPick.ORIGIN
        else -> role
    }

    /** Set the end the crosshair was showing, [shown], to [place]. */
    fun applyMapPick(shown: MapPick, place: Place) = when (shownPick(shown)) {
        MapPick.ORIGIN -> setDirectionsOrigin(place)
        MapPick.STOP -> addStop(place)
        MapPick.DEST -> setDirectionsDestination(place)
    }

    /** Set a custom directions origin (a place other than your live location) and
     *  re-route. Clears with [clearRoute]. */
    fun setDirectionsOrigin(p: Place) {
        _state.update { it.copy(directionsOrigin = p, pickingOrigin = false, pickingDest = false, pickOnMap = null) }
        route()
    }

    /** "Choose on map" for an endpoint — leave the search overlay, show a center crosshair over the
     *  live map, and set that endpoint from wherever the map is centered (or a long-press) on confirm. */
    fun chooseOriginOnMap() = _state.update { it.copy(pickingOrigin = false, pickingDest = false, pickOnMap = shownPick(MapPick.ORIGIN, it)) }
    fun chooseStopOnMap() = _state.update { it.copy(pickingStop = false, pickOnMap = MapPick.STOP) }
    fun cancelChooseOnMap() = _state.update { it.copy(pickOnMap = null) }

    /** Confirm the crosshair pick: reverse-geocode the map's current center and set it as the
     *  origin/stop (falls back to a bare pin if the geocode misses so the endpoint is still set). */
    fun confirmMapPick() {
        val target = _state.value.pickOnMap ?: return
        val at = host.mapCenter ?: return
        scope.launch {
            val place = runCatching { dataSource.reverseGeocode(at) }.getOrNull()
                ?: Place(id = "pin:${at.lat},${at.lng}", name = appContext.getString(R.string.mapvm_dropped_pin), location = at)
            applyMapPick(target, place)
        }
    }

    /** Drop a custom origin → route from your live location again. Also exits
     *  pick-mode (it's offered as the top row of the origin picker). */
    fun useMyLocationAsOrigin() {
        _state.update { it.copy(directionsOrigin = null, pickingOrigin = false, pickingDest = false) }
        route()
    }

    /** Tapped "Add stop" → the next search pick becomes an intermediate stop (multi-stop routing).
     *  [addStop]/[cancelPickStop] ends the mode. */
    fun beginPickStop() {
        stopPickFromEditor = false
        host.linkFindSlot = -1 // an ordinary Add stop goes last; findLinkStop sets its place after this
        _state.update {
            it.copy(pickingStop = true, pickingDest = false, editingStops = false, query = "", suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList(), results = emptyList(), resultsCollapsed = false)
        }
    }

    /** "Add stop" in the trip editor. The pick ends back in the editor, with the new stop as
     *  the last row to drag into place: reordering took a trip through the menu (issue 702). */
    fun beginPickStopFromEditor() {
        beginPickStop()
        stopPickFromEditor = true
    }
    private var stopPickFromEditor = false

    /** The dedicated stops editor (reorder / remove / add in one sheet, one reroute on Done).
     *  During nav (issue #402) it opens over the ETA bar; the step sheet closes first so Done
     *  lands back on the bar, not on a list you were not reading. */
    fun openStopsEditor() = _state.update {
        if (it.navigating) it.copy(editingStops = true, showSteps = false, previewStepIndex = null)
        else it.copy(editingStops = true)
    }

    fun closeStopsEditor() = _state.update { it.copy(editingStops = false) }

    /** Issue #604: take the NEXT stop out of the drive (the step sheet's "Remove next"). One
     *  replan from here, the same path as the stops editor's Done. */
    fun removeNextStop() {
        val stops = host.navStopsForEditor()
        if (stops.isNotEmpty()) applyStops(stops.drop(1))
    }

    /** True when the place offered by a tap during the drive is already one of the stops ahead. */
    fun navTapCandidateIsStop(): Boolean {
        val c = _state.value.navTapCandidate ?: return false
        return host.navStopsForEditor().any { it.location.distanceTo(c.location) < NAV_STOP_MATCH_M }
    }

    /** Issue #604: the tap card's "Remove stop" on a place that is already a stop. The next
     *  occurrence goes (the same place added twice keeps its later visit); the editor reorders. */
    fun removeNavTapStop() {
        val c = _state.value.navTapCandidate ?: return
        clearNavTapStop()
        val stops = host.navStopsForEditor()
        val i = stops.indexOfFirst { it.location.distanceTo(c.location) < NAV_STOP_MATCH_M }
        if (i >= 0) applyStops(stops.filterIndexed { j, _ -> j != i })
    }

    /** Apply the editor's final ordering in ONE shot — a single reroute per visit, not one per
     *  micro-edit like the old inline arrows. Mid-drive (issue #402) the session replans through
     *  the new list from where you are; the chooser's list becomes the remaining stops, so
     *  ending nav back into the panel shows the trip as it stands. */
    fun applyStops(stops: List<Place>) {
        if (_state.value.navigating) {
            val loc = _state.value.myLocation
            val remaining = navSession.remainingStops()
            val next = stops.map { com.lampp.nmaxconnect.feature.map.core.nav.NavSession.NavStop(it.location, it.name) }
            _state.update { it.copy(directionsWaypoints = stops, editingStops = false) }
            if (loc != null && next != remaining) navSession.setStops(next, loc, "stops edited mid-nav → ${next.size} ahead")
            return
        }
        val changed = stops != _state.value.directionsWaypoints
        _state.update { it.copy(directionsWaypoints = stops, editingStops = false) }
        if (changed) route()
    }

    /** The planning trip as the full-trip editor's rows (issue #516): start, stops, destination in
     *  travel order, with null meaning "your location". */
    fun tripPointsForEditor(): List<com.lampp.nmaxconnect.feature.map.ui.place.TripPoint> {
        val s = _state.value
        val place = s.selected
        val start = if (s.directionsReversed) place else s.directionsOrigin
        val end = if (s.directionsReversed) s.directionsOrigin else place
        return listOf(com.lampp.nmaxconnect.feature.map.ui.place.TripPoint(start)) +
            s.directionsWaypoints.map { com.lampp.nmaxconnect.feature.map.ui.place.TripPoint(it) } +
            com.lampp.nmaxconnect.feature.map.ui.place.TripPoint(end)
    }

    /** Apply a full-trip edit (issue #516): the first point becomes the start and the last the
     *  destination, whatever they were before; "your location" in the middle becomes a stop at the
     *  current fix. Maps back onto the chooser's model (selected / directionsOrigin / reversed, with
     *  stops always in travel order) and reroutes once. */
    fun applyTrip(points: List<com.lampp.nmaxconnect.feature.map.ui.place.TripPoint>) {
        if (points.size < 2) return
        val s = _state.value
        val start = points.first().place
        val end = points.last().place
        if (start == null && end == null) return // both ends "you": nothing to route
        val me = s.myLocation
        val mids = points.subList(1, points.size - 1).mapNotNull { p ->
            p.place ?: me?.let { Place(id = "me", name = appContext.getString(R.string.mapscreen_your_location), location = it) }
        }.take(com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.MAX_STOPS)
        _state.update {
            if (end == null) {
                it.copy(selected = start, directionsOrigin = null, directionsReversed = true, directionsWaypoints = mids, editingStops = false)
            } else {
                it.copy(selected = end, directionsOrigin = start, directionsReversed = false, directionsWaypoints = mids, editingStops = false)
            }
        }
        route()
    }

    /** Pin the trip the route picker shows to the home screen (issue #675). */
    fun pinTripShortcut(label: String, iconKey: String, themed: Boolean) {
        val s = _state.value
        val points = tripPointsForEditor().map { it.place }
        val ok = com.lampp.nmaxconnect.feature.map.ui.TripShortcut.pin(appContext, points, appContext.getString(R.string.mapscreen_your_location), label, iconKey, themed)
        if (!ok) host.flashStatus(appContext.getString(R.string.trip_shortcut_unsupported))
    }

    /** A home-screen trip shortcut was tapped: open the route picker on that trip. */
    fun openTripShortcut(points: List<Place?>) {
        val anchor = points.last() ?: points.first() ?: return
        host.launchLink = true
        host.selectPlace(anchor)
        routeToSelected()
        // "Your location" to one place is what routeToSelected already set up; anything else (a
        // fixed start, stops, or a trip that ends where you are) goes through the trip editor's path.
        if (points.size > 2 || points.first() != null || points.last() == null) {
            applyTrip(points.map { com.lampp.nmaxconnect.feature.map.ui.place.TripPoint(it) })
        }
    }

    fun cancelPickStop() {
        if (!_state.value.pickingStop) return
        host.linkFindSlot = -1
        val editor = stopPickFromEditor
        stopPickFromEditor = false
        _state.update { it.copy(pickingStop = false, editingStops = editor || it.editingStops) }
    }

    // The in-drive stop card's detour check. Cancelled by a newer tap, the confirm and the dismiss.
    private var navTapDetourJob: Job? = null

    /** Offer the tapped place as a stop and start pricing the detour. The card shows at once;
     *  the minutes land when the check comes back, so a slow answer never delays the offer. */
    fun offerNavTapStop(p: Place) {
        _state.update { it.copy(navTapCandidate = p, navTapDetourMin = null, navTapOfferTick = it.navTapOfferTick + 1) }
        priceNavTapDetour(p)
    }

    /** One route through the candidate, compared with the drive's own live remaining time. The
     *  fetch is bounded and nothing about the drive is touched by it: the session keeps routing on
     *  what it already has, and a failed or slow check simply leaves the card without a figure. */
    private fun priceNavTapDetour(p: Place) {
        navTapDetourJob?.cancel()
        val s = _state.value
        val loc = s.myLocation ?: return
        // The same fallback the session uses: a trip started from a deep link or a restored drive
        // can be routing without the view model's own destination field set.
        val dest = host.destination ?: s.activeRoute?.polyline?.lastOrNull() ?: return
        val baseline = s.nav.remainingDuration
        if (baseline <= 0.0) return
        navTapDetourJob = scope.launch {
            // The candidate goes FIRST, which is where NavSession.addStop puts it: the figure has to
            // price the drive the button would actually build.
            // Last, where addStopDuringNav will put it.
            val stops = host.navRemainingStops().map { it.location } + p.location
            val route = withTimeoutOrNull(NAV_DETOUR_TIMEOUT_MS) {
                runCatching {
                    dataSource.directions(
                        loc, dest, TravelMode.MOTORBIKE, stops,
                        s.avoidTolls, s.avoidHighways, s.avoidFerries,
                    )
                }.getOrNull()?.firstOrNull()
            }
            val via = route?.let { it.durationInTrafficSeconds ?: it.durationSeconds }
            val minutes = via?.let { com.lampp.nmaxconnect.feature.map.core.nav.DetourEstimate.minutesAdded(baseline, it) }
            // Visible on a device when the card shows no figure: whether the check answered at all,
            // and whether the rule dropped the answer. No place name, no coordinates.
            android.util.Log.d(
                "MapStopOffer",
                "detour check: baseline=${baseline.toInt()}s via=${via?.toInt() ?: -1}s -> ${minutes?.let { "+$it min" } ?: "nothing"}",
            )
            // A newer tap (or a dismissal) owns the card by now; this answer is stale.
            if (_state.value.navTapCandidate?.id != p.id) return@launch
            _state.update { it.copy(navTapDetourMin = minutes) }
        }
    }

    /** The tapped place joins the drive as a stop (the confirm on the in-drive card). */
    fun confirmNavTapStop() {
        val p = _state.value.navTapCandidate ?: return
        clearNavTapStop()
        host.addStopDuringNav(p)
    }

    fun dismissNavTapStop() {
        if (_state.value.navTapCandidate != null) clearNavTapStop()
    }

    private fun clearNavTapStop() {
        navTapDetourJob?.cancel()
        navTapDetourJob = null
        _state.update { it.copy(navTapCandidate = null, navTapDetourMin = null) }
    }

    /** Append an intermediate stop and re-route through it. */
    fun addStop(p: Place) {
        val editor = stopPickFromEditor && _state.value.let { it.pickingStop || it.pickOnMap == MapPick.STOP }
        stopPickFromEditor = false
        // A stop a link named, found by hand: it goes back where the link had it.
        val slot = host.linkFindSlot.also { host.linkFindSlot = -1 }
        val had = _state.value.directionsWaypoints
        val at = if (slot >= 0 && host.linkStopSlots.size == had.size) LinkTrip.insertAt(host.linkStopSlots, slot) else had.size
        if (_state.value.directionsWaypoints.size >= com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.MAX_STOPS) {
            _state.update {
                it.copy(pickingStop = false, pickOnMap = null, directionsOpen = true, results = emptyList(), query = "", editingStops = editor)
            }
            host.flashStatus(appContext.getString(R.string.stops_max, com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.MAX_STOPS))
            return
        }
        _state.update {
            it.copy(
                directionsWaypoints = it.directionsWaypoints.toMutableList().apply { add(at.coerceAtMost(size), p) }, pickingStop = false, pickOnMap = null,
                // A stop pick always belongs to an open trip: return to the directions panel and
                // drop the pick UI (query/results) so the route is what's on screen. Setting
                // directionsOpen BEFORE route() also keeps its stillWanted() guard satisfied.
                directionsOpen = true, results = emptyList(), query = "", resultsCollapsed = false,
                editingStops = editor,
            )
        }
        // The card's note drops this stop; it stays for any other the link named and nothing found.
        if (slot >= 0) LinkTrip.view.value?.let { v ->
            val now = v.copy(stops = v.stops.mapIndexed { j, r -> if (j == slot) r.copy(lookup = LinkTrip.Lookup.FOUND) else r })
            val dest = host.linkTripFor?.first
            if (now.notFound.isEmpty() || dest == null) host.clearLinkTrip()
            else {
                LinkTrip.view.value = now
                host.linkStopSlots = host.linkStopSlots.toMutableList().apply { add(at.coerceAtMost(size), slot) }
                host.linkTripFor = dest to _state.value.directionsWaypoints.map { it.location }
                LinkTrip.asking.value = now.nextMissing(after = slot) // on to the next missing place
            }
        }
        route()
    }

    /** Pick one of the alternate routes (drawn grayed on the map / listed in the
     *  directions panel) as the active one. A provisional Google alternate (polyline + ETA only) is
     *  NAMED here — the moment you pick it — so its turn-by-turn is ready by the time you hit Start. */
    fun selectRoute(index: Int) {
        val picked = _state.value.routes.getOrNull(index) ?: return
        _state.update { it.copy(activeRoute = picked) }
        if (!picked.provisional) return
        namingJob?.cancel()
        namingJob = scope.launch {
            val named = nameIfNeeded(picked)
            _state.update { st ->
                val routes = st.routes.toMutableList()
                // By identity, not index: a saved route moved to the top shifts the others (#622).
                val at = routes.indexOfFirst { it === picked }
                if (at >= 0) routes[at] = named
                st.copy(routes = routes, activeRoute = if (st.activeRoute === picked) named else st.activeRoute)
            }
        }
    }

    private var namingJob: kotlinx.coroutines.Job? = null

    /** Turn a provisional route's placeholder steps into real named turn-by-turn (map-matched / snapped
     *  on-device). Its own polyline endpoints are the origin + destination. Best-effort. */
    suspend fun nameIfNeeded(route: Route): Route {
        if (!route.provisional) return route
        val o = route.polyline.firstOrNull() ?: return route.copy(provisional = false)
        val d = route.polyline.lastOrNull() ?: return route.copy(provisional = false)
        return runCatching {
            dataSource.nameRoute(route, o, d, TravelMode.MOTORBIKE, _state.value.avoidTolls, _state.value.avoidHighways, _state.value.avoidFerries)
        }
            .getOrNull() ?: route.copy(provisional = false)
    }

    /** Mirror the chooser's avoid toggles into [com.lampp.nmaxconnect.feature.map.core.data.RoutingPrefs] so the nav
     *  session's own fetches (reroutes, rechecks) honor them too. */
    fun syncRoutingAvoid() {
        val st = _state.value
        com.lampp.nmaxconnect.feature.map.core.data.RoutingPrefs.avoidTolls = st.avoidTolls
        com.lampp.nmaxconnect.feature.map.core.data.RoutingPrefs.avoidHighways = st.avoidHighways
        com.lampp.nmaxconnect.feature.map.core.data.RoutingPrefs.avoidFerries = st.avoidFerries
    }

    /** Set the depart/arrive time for directions (mode 0=now, 1=depart at, 2=arrive by;
     *  [epochSec] null for now). Nothing re-routes: the keyless request has no departure field, so
     *  only the chooser's own arrival-window arithmetic changes (refetching just flickered the
     *  list, user 2026-07-11). */
    fun setDirectionsTime(mode: Int, epochSec: Long?) {
        val s = _state.value
        if (s.directionsTimeMode == mode && s.directionsTimeEpochSec == epochSec) return
        _state.update { it.copy(directionsTimeMode = mode, directionsTimeEpochSec = if (mode == 0) null else epochSec) }
    }

    fun route() {
        val mode = TravelMode.MOTORBIKE
        val s = _state.value
        val place = s.selected?.location ?: return
        // The "from" endpoint: a custom origin if set, else your live location.
        val fromPoint = s.directionsOrigin?.location ?: s.myLocation
        // reversed → from the place back to the from-point; else → from-point to the place.
        val origin = (if (s.directionsReversed) place else fromPoint) ?: return
        val dest = (if (s.directionsReversed) fromPoint else place) ?: return
        host.destination = dest
        // Stops are ALWAYS stored in travel order (swapDirections physically reverses the list), so no
        // per-call reversal here — display, reorder arrows and routing all agree on one order.
        val stops = s.directionsWaypoints.map { it.location }
        // The not-found note of a link's trip stays only while the trip is still the one it opened.
        host.linkTripFor?.let { (d, st) -> if (d != dest || st != stops) host.clearLinkTrip() }
        // A start chosen by hand answers a start the link named and nothing found.
        if (s.directionsOrigin != null) LinkTrip.view.value?.takeIf { it.missingStart != null }?.let { v ->
            val now = v.copy(origin = v.origin?.copy(lookup = LinkTrip.Lookup.FOUND))
            if (now.notFound.isEmpty()) host.clearLinkTrip() else LinkTrip.view.value = now
        }
        // A link's dragged points apply while the trip is still the link's: the same end, the
        // same start when it gave one, and its stops in its order. Any edit lets go of them.
        val plan = host.takePlanFor(dest, origin, stops)

        // Guard: this reply is only applied if directions is still open (the user hasn't backed out
        // while it was fetching).
        fun stillWanted() = _state.value.directionsOpen
        routeJob?.cancel()
        savedRoutesJob?.cancel()
        routeJob = scope.launch {
            try {
                val routes = if (plan == null && stops.isEmpty() && mode == TravelMode.MOTORBIKE) dataSource.motorbikeRoutes(origin, dest, s.avoidFerries)
                else if (plan == null) dataSource.directions(origin, dest, mode, stops, s.avoidTolls, s.avoidHighways, s.avoidFerries)
                else dataSource.directions(origin, dest, mode, plan, s.avoidTolls, s.avoidHighways, s.avoidFerries).map { it.copy(detourPlan = plan) }
                if (!stillWanted()) return@launch // backed out mid-fetch — don't resurrect it
                _state.update {
                    it.copy(
                        routes = routes,
                        activeRoute = routes.firstOrNull(),
                        status = if (routes.isEmpty()) appContext.getString(R.string.mapvm_no_mode_route_found, mode.name.lowercase()) else null,
                    )
                }
                // A fetch that found nothing must not leave the Start-pill auto-start armed for
                // the next, unrelated Directions request.
                if (routes.isEmpty()) autoStartOnRoute = false
                // Warm the region's road-features file while the chooser is up: its first parse
                // (176k features, 1.5 s on a 4a) used to land in the drive's first seconds beside
                // the tile workers and the voice (Perfetto 2026-09-28).
                if (routes.isNotEmpty()) roadFeaturesJob = scope.launch(Dispatchers.Default) {
                    runCatching { host.roadFeaturesCoverRoute(routes.first().polyline) }
                }
                // The default active route can be a PROVISIONAL Google alternate (it sorts to the
                // top when it has the fastest live ETA). A provisional route carries Google's
                // ABBREVIATED steps + an ETA over un-snapped geometry — so the pre-nav preview showed
                // wrong turns/ETA that only "corrected" when Start named it. Name it NOW (OSRM snap +
                // re-applied traffic), exactly as picking an alternate does, so preview == nav.
                if (routes.firstOrNull()?.provisional == true) selectRoute(0)
                if (routes.isNotEmpty() && stops.isEmpty() && plan == null) offerSavedRoutes(origin, dest, mode, s.avoidTolls, s.avoidHighways, s.avoidFerries, ::stillWanted)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // superseded by a newer route()/cleared — don't touch state on a dead job
            } catch (e: CalibrationNeededException) {
                if (stillWanted()) _state.update { it.copy(status = appContext.getString(R.string.mapvm_directions_need_recalibration, e.message)) }
            } catch (e: Exception) {
                if (stillWanted()) _state.update { it.copy(status = appContext.getString(R.string.mapvm_routing_failed_reason, e.message)) }
            }
        }
    }

    private var roadFeaturesJob: kotlinx.coroutines.Job? = null

    // ---- Saved routes (issue #622) ----------------------------------------------------------
    // A saved route is the user's own way to a place. When the chooser asks for the same trip
    // (same mode, start near its start, end near its end) it joins the list with a live time: the
    // router is asked for the trip through a few via points where the saved line leaves the
    // router's own answer (SavedRoutes.viasAgainst), and the vias ride as the route's detourPlan
    // so a drive's traffic re-checks keep to it (leaving it lets go of it, NavSession.reroute). Appended at the END: the flock counts and the provisional
    // naming index into the list, and the Fastest tag goes by time, not position.

    private var savedRoutesJob: kotlinx.coroutines.Job? = null

    private fun offerSavedRoutes(
        origin: LatLng, dest: LatLng, mode: TravelMode,
        avoidTolls: Boolean, avoidHighways: Boolean, avoidFerries: Boolean,
        stillWanted: () -> Boolean,
    ) {
        savedRoutesJob?.cancel()
        val matching = _state.value.savedRoutes.filter { com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.matches(it, origin, dest, mode) }
        if (matching.isEmpty()) return
        savedRoutesJob = scope.launch {
            // Oldest first: each one is lifted to the top, so the most recently saved ends up
            // leading the list and selected.
            for (saved in matching.asReversed()) {
                val line = com.lampp.nmaxconnect.feature.map.core.data.google.PolylineCodec.decode(saved.polyline)
                val current = _state.value.routes
                if (current.isEmpty() || !stillWanted()) return@launch
                // Already one of the routes on offer: name that row, nothing to fetch.
                val same = withContext(Dispatchers.Default) {
                    current.indexOfFirst {
                        com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.sameWay(line, it.polyline) && com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.sameWay(it.polyline, line)
                    }
                }
                if (same >= 0) {
                    // Already on offer: name it and lift it to the top, selected.
                    _state.update { st ->
                        if (st.routes.size <= same) st
                        else {
                            val named = st.routes[same].copy(savedName = saved.name)
                            st.copy(routes = listOf(named) + st.routes.filterIndexed { i, _ -> i != same }, activeRoute = named)
                        }
                    }
                    continue
                }
                val vias =
                    withContext(Dispatchers.Default) { com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.viasAgainst(line, current.first().polyline) }
                if (vias.isEmpty()) continue
                val r = runCatching { dataSource.directions(origin, dest, mode, vias, avoidTolls, avoidHighways, avoidFerries) }
                    .getOrDefault(emptyList()).firstOrNull() ?: continue
                // Still the same route set (a mode switch or an edit replaces it)?
                if (!stillWanted() || _state.value.routes.firstOrNull()?.polyline !== current.first().polyline) return@launch
                // A saved route LEADS the list, selected (user 2026-09-30): it is the way you chose.
                val mine = r.copy(detourPlan = vias, savedName = saved.name)
                _state.update { it.copy(routes = listOf(mine) + it.routes, activeRoute = mine) }
                android.util.Log.i("MapSavedRoute", "offered a saved route through ${vias.size} via(s)")
            }
        }
    }

    /** Save the route picked in the chooser under [name]. [keepStops] makes it a RUN: the trip's
     *  stops are saved as stops, in order (at most `SavedRoutes.MAX_STOPS`); otherwise they only
     *  bent the line and the route is a shape. */
    fun saveActiveRoute(name: String, keepStops: Boolean = false) {
        val s = _state.value
        val route = s.activeRoute ?: return
        if (route.polyline.size < 2) return
        val destLabel = if (s.directionsReversed) (s.directionsOrigin?.name ?: appContext.getString(R.string.mapscreen_your_location))
        else (s.selected?.name ?: "")
        val saved = com.lampp.nmaxconnect.feature.map.core.model.SavedRoute(
            id = java.util.UUID.randomUUID().toString(),
            name = name.trim().ifEmpty { defaultSavedRouteName() },
            originLabel = savedRouteOriginLabel(),
            mode = TravelMode.MOTORBIKE.name,
            originLat = route.polyline.first().lat, originLng = route.polyline.first().lng,
            destLat = route.polyline.last().lat, destLng = route.polyline.last().lng,
            destLabel = destLabel,
            polyline = com.lampp.nmaxconnect.feature.map.core.data.google.PolylineCodec.encode(route.polyline),
            createdAt = System.currentTimeMillis(),
            stops = if (!keepStops) emptyList() else s.directionsWaypoints.take(com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.MAX_STOPS)
                .map { com.lampp.nmaxconnect.feature.map.core.model.SavedStop(it.name, it.location.lat, it.location.lng) },
        )
        val all = savedRouteStore.add(saved)
        _state.update { st ->
            val idx = st.routes.indexOf(route)
            val named = route.copy(savedName = saved.name)
            st.copy(
                savedRoutes = all,
                routes = if (idx >= 0) st.routes.mapIndexed { i, r -> if (i == idx) named else r } else st.routes,
                activeRoute = named,
            )
        }
        host.flashStatus(appContext.getString(R.string.route_saved_toast))
    }

    /** "Hamburg to Berlin" when the trip starts at a named place, else "Route to Berlin" (issue #815). */
    fun defaultSavedRouteName(): String {
        val s = _state.value
        val dest = if (s.directionsReversed) (s.directionsOrigin?.name ?: appContext.getString(R.string.mapscreen_your_location)) else s.selected?.name
        val from = savedRouteOriginLabel()
        return if (from.isNotBlank()) appContext.getString(R.string.route_save_default_from, from, dest ?: "")
        else appContext.getString(R.string.route_save_default, dest ?: "")
    }

    /** The planned start's name, blank when the trip starts where the phone is. */
    private fun savedRouteOriginLabel(): String {
        val s = _state.value
        return (if (s.directionsReversed) s.selected?.name else s.directionsOrigin?.name).orEmpty()
    }

    /** Open a saved route in the chooser: a RUN loads its stops in order, from where you are; a
     *  shape asks for its destination, where it is then offered beside the router's routes. */
    fun openSavedRoute(r: com.lampp.nmaxconnect.feature.map.core.model.SavedRoute) {
        val dest = Place(id = "saved-route:${r.id}", name = r.destLabel.ifBlank { r.name }, location = r.dest)
        host.selectPlace(dest)
        routeToSelected()
        if (r.isRun) {
            val stops = r.stops.take(com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.MAX_STOPS).mapIndexed { i, st ->
                Place(id = "saved-route:${r.id}:$i", name = st.name, location = st.location)
            }
            applyTrip(
                listOf(com.lampp.nmaxconnect.feature.map.ui.place.TripPoint(null)) + stops.map {
                    com.lampp.nmaxconnect.feature.map.ui.place.TripPoint(it)
                } + com.lampp.nmaxconnect.feature.map.ui.place.TripPoint(dest)
            )
        }
        _state.update { it.copy(openSavedRouteId = r.id) }
    }

    /** Overwrite the saved route the chooser was opened from with what it shows now: the picked
     *  route's line and, for a run (or when [keepStops]), the current stops. Name and pin stay. */
    fun updateOpenSavedRoute(keepStops: Boolean) {
        val s = _state.value
        val id = s.openSavedRouteId ?: return
        val old = s.savedRoutes.firstOrNull { it.id == id } ?: return
        val route = s.activeRoute ?: return
        if (route.polyline.size < 2) return
        val updated = old.copy(
            mode = TravelMode.MOTORBIKE.name,
            originLat = route.polyline.first().lat, originLng = route.polyline.first().lng,
            destLat = route.polyline.last().lat, destLng = route.polyline.last().lng,
            destLabel = (if (s.directionsReversed) s.directionsOrigin?.name else s.selected?.name) ?: old.destLabel,
            polyline = com.lampp.nmaxconnect.feature.map.core.data.google.PolylineCodec.encode(route.polyline),
            stops = if (!keepStops) emptyList() else s.directionsWaypoints.take(com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.MAX_STOPS)
                .map { com.lampp.nmaxconnect.feature.map.core.model.SavedStop(it.name, it.location.lat, it.location.lng) },
        )
        _state.update { st ->
            val idx = st.routes.indexOf(route)
            val named = route.copy(savedName = updated.name)
            st.copy(
                savedRoutes = savedRouteStore.add(updated),
                routes = if (idx >= 0) st.routes.mapIndexed { i, r -> if (i == idx) named else r } else st.routes,
                activeRoute = named,
            )
        }
        host.flashStatus(appContext.getString(R.string.route_updated_toast, updated.name))
    }

    /** Save the finished drive's own way as a saved route (a shape) under [name]. */
    fun saveDrivenRoute(name: String) {
        val s = _state.value
        val trace = s.drivenRouteOffer ?: return
        if (trace.size < 2) return
        val saved = com.lampp.nmaxconnect.feature.map.core.model.SavedRoute(
            id = java.util.UUID.randomUUID().toString(),
            name = name.trim().ifEmpty { defaultDrivenRouteName() },
            mode = TravelMode.MOTORBIKE.name,
            originLat = trace.first().lat, originLng = trace.first().lng,
            destLat = trace.last().lat, destLng = trace.last().lng,
            destLabel = s.arrivedLabel,
            polyline = com.lampp.nmaxconnect.feature.map.core.data.google.PolylineCodec.encode(trace),
            createdAt = System.currentTimeMillis(),
        )
        _state.update { it.copy(savedRoutes = savedRouteStore.add(saved), drivenRouteOffer = null) }
        host.flashStatus(appContext.getString(R.string.route_saved_toast))
    }

    fun defaultDrivenRouteName(): String = appContext.getString(R.string.route_save_default, _state.value.arrivedLabel)

    fun setSavedRoutePinned(id: String, pinned: Boolean) { _state.update { it.copy(savedRoutes = savedRouteStore.setPinned(id, pinned)) } }

    fun renameSavedRoute(id: String, name: String) { _state.update { it.copy(savedRoutes = savedRouteStore.rename(id, name)) } }
    fun deleteSavedRoute(id: String) { _state.update { it.copy(savedRoutes = savedRouteStore.delete(id)) } }

    /** Wait (at most [capMs]) for the work that follows a route's arrival: the road features along
     *  it, the camera count and the camera detours. A one-tap Start from the place sheet waits for
     *  it, so the drive's fly-in does not share the CPU with it. */
    suspend fun awaitRouteWork(capMs: Long = 3000L) {
        kotlinx.coroutines.withTimeoutOrNull(capMs) { roadFeaturesJob?.join() }
    }

    /** Start the drive. With a CUSTOM start that is not where you are (issue #463: "from this gas
     *  station to that city"), the planned line is one you are not standing on, and nav would begin
     *  by deciding you are off route and re-planning from your position a few seconds later - which
     *  reads as the app throwing your trip away for an older one. Re-plan from your position first,
     *  keeping the destination and the stops, and start on that. Near the chosen start (you really
     *  are there), nothing changes. A simulated drive has no position of its own to start from: it
     *  drives the planned line from the chosen start (issue #835). */
    fun startNav() {
        val s = _state.value
        val start = if (s.directionsReversed) null else s.directionsOrigin
        val me = s.myLocation
        if (start != null && me != null && me.distanceTo(start.location) > START_FROM_ME_M) {
            autoStartOnRoute = true
            _state.update { it.copy(directionsOrigin = null) }
            host.showStatus(appContext.getString(R.string.mapvm_start_from_here))
            route()
            return
        }
        host.startNavImmediate()
    }

    companion object {
        /** How long the in-drive stop card waits for its detour figure. The card is already on
         *  screen; past this the offer simply carries no minutes rather than holding a stale
         *  spinner over a drive. */
        private const val NAV_DETOUR_TIMEOUT_MS = 8_000L

        /** Past this from the trip's chosen start, Start re-plans from where you are (issue #463). */
        private const val AUTO_START_TTL_MS = 45_000L
        private const val DASH_TRIP_WAIT_MS = 30_000L
        private const val START_FROM_ME_M = 150.0
    }
}
