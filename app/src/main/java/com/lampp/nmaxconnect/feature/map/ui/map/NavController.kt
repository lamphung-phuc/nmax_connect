package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.data.MapDataSource
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.Route
import com.lampp.nmaxconnect.feature.map.core.model.TravelMode
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.core.nav.NavSession
import com.lampp.nmaxconnect.feature.map.core.voice.VoiceGuide
import com.lampp.nmaxconnect.feature.map.service.NavigationService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The nav side of the map screen, carved out of MapViewModel (issue #417, refactor 3, step 1):
 * starting, stopping, demo drives and trip replays, the nav-state observer that mirrors
 * [NavSession] into [MapUiState], tunnel dead reckoning, the per-route controls corridor fetch,
 * the spoken warnings, the route bar and resume-after-process-death.
 *
 * State stays in the shared [MapUiState] flow the view model owns; what the nav code needs from
 * the rest of the view model (live GPS on/off, status cards, the speed-limit badge, route naming)
 * comes through [Host], so this class never reaches into the view model. Construct it ABOVE the
 * view model's `init`: [bind] launches the observer, whose first pass runs inline.
 */
internal class NavController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val navSession: NavSession,
    private val dataSource: MapDataSource,
    private val voice: VoiceGuide,
    private val diag: com.lampp.nmaxconnect.feature.map.core.diag.DiagLog,
    private val http: okhttp3.OkHttpClient,
    private val host: Host,
) {
    /** What the nav code needs from the view model. */
    interface Host {
        var destination: LatLng?
        var controlsBox: DoubleArray?

        /** Cancel a viewport controls fetch that is still inside its settle (see refreshNavRouteControls). */
        fun cancelViewportControls()
        var autoStartOnRoute: Boolean
        fun startLocation()
        fun restartStaleTimer()
        fun flashStatus(msg: String, millis: Long = 4500L)
        fun showStatus(msg: String, voiceAction: Boolean = false)
        fun clearSelection()
        suspend fun nameIfNeeded(route: Route): Route
        suspend fun roadFeaturesCoverRoute(poly: List<LatLng>): MapViewModel.RoadCover
        fun onNavRoadLatin(map: Map<String, String>)
    }

    private var lastRecordedRoute: com.lampp.nmaxconnect.feature.map.core.model.Route? = null

    // Nav resume across process death: persist just the DESTINATION (+ label/mode) when nav starts, so if
    // the OS reaps the backgrounded process mid-drive (Android-14 FGS-location limits on GrapheneOS), the
    // next launch can offer to resume - re-fetching a FRESH route from wherever you are now. Route isn't
    // serialized; re-routing from the current fix is simpler + handles the distance you covered while away.
    private val navResumePrefs = appContext.getSharedPreferences("map_nav_resume", Context.MODE_PRIVATE)
    private var resumeDest: LatLng? = null // stashed target for resumeNav() after maybeOfferResume()
    private var resumeMode: TravelMode = TravelMode.DRIVE
    private var lastNavHeartbeatMs = 0L // last time we refreshed the persisted-nav "at" timestamp (see MapViewModel.NAV_HEARTBEAT_MS)

    private var drProgressM = Double.NaN
    private var drSpeed = 0.0
    private var drTotalM = 0.0
    private var drCapM = Double.MAX_VALUE // along-route meters the reckoning will not pass: short of the next turn
    private var drLastMs = 0L

    /** Last time a guidance-quality fix fed navSession; the view model's location collector writes it,
     *  the tunnel dead-reckon loop reads it to detect a quiet feed. */
    @Volatile var lastNavFedMs = 0L

    /** Whether a route-corridor controls fetch owns [MapUiState.trafficControls] for this drive. */
    val corridorControlsActive: Boolean get() = navControlsKey != null

    /** Launch the observers. Called once from the view model's init; the nav-state observer's first
     *  pass runs inline, so everything it touches is declared above this call. */
    fun bind() {
        // Tunnel dead reckoning: keeps nav estimating along the route when GPS drops (see the
        // loop's own comment). Runs for the process lifetime; every tick self-gates on nav state.
        scope.launch { tunnelDeadReckonLoop() }
        scope.launch {
            navSession.state.collect { ns ->
                // Persist the recorded trip the instant we arrive, so it survives even if
                // the user never taps "Done" on the arrival card. finishTrip is idempotent,
                // so the later Done → stopNav → finishTrip is a harmless no-op.
                val justArrived = ns.arrived && !_state.value.arrived
                val navStarted = ns.navigating && !_state.value.navigating
                // Record LIVE route swaps (reroute / accepted faster route) into the active trip
                // as a new RP/RD/M block at the current fix position - without this the saved trip
                // held only the start route while the drive continued on another, and a replay/
                // audit diffed the trace against a route the driver wasn't on ("arrow on another
                // street"). TripLog parses the blocks as segments; replay swaps at the same spot.
                val nsRoute = ns.route
                // A copy of the same line (renamed steps) is the same route: no second trip block.
                if (ns.navigating && nsRoute != null && nsRoute !== lastRecordedRoute && nsRoute.polyline === lastRecordedRoute?.polyline) {
                    lastRecordedRoute = nsRoute
                }
                if (ns.navigating && nsRoute != null && nsRoute !== lastRecordedRoute) {
                    lastRecordedRoute = nsRoute
                    // An obf route brings its roads' Latin aliases along; the tile path adds more as
                    // nav tiles load, and nav end resets the dictionary to the offline base.
                    if (nsRoute.roadNamesLatin.isNotEmpty()) host.onNavRoadLatin(nsRoute.roadNamesLatin)
                    refreshNavRouteControls(nsRoute)
                }
                if (!ns.navigating) {
                    lastRecordedRoute = null
                    clearNavRouteControls()
                }
                // Mirror the drive into the theme holder: the "day and night while navigating"
                // setting (issue #262) is the one theme input that is not a preference.
                com.lampp.nmaxconnect.feature.map.ui.theme.AppTheme.navigating.value = ns.navigating
                // The next maneuver's point for the drive camera's zoom to the next turn (SPEC 4.7,
                // Framing). Change-gated on the route and the step inside.
                NavTurnTarget.update(if (ns.navigating) nsRoute else null, ns.nav.stepIndex)
                NavTurnTarget.updateForks(if (ns.navigating) nsRoute else null, ns.alternates)
                // The arrows on the route at the turns ahead (issue #804), same gating.
                com.lampp.nmaxconnect.feature.map.ui.TurnArrows.update(if (ns.navigating) nsRoute else null, ns.nav.stepIndex)
                // The next stop's figures for the bottom bar, beside the whole trip's.
                val toStop = ns.nextStop
                com.lampp.nmaxconnect.feature.map.ui.nav.NavLegFigures.leg.value =
                    if (ns.navigating && toStop != null) com.lampp.nmaxconnect.feature.map.ui.nav.NavLegFigures.Leg(toStop, ns.nav.remainingDistance, ns.nav.remainingDuration) else null
                _state.update {
                    it.copy(
                        navigating = ns.navigating,
                        navPaused = ns.paused,
                        // Every drive starts in the chosen orientation (heading-up unless
                        // Settings > Navigation says north-up, or Settings > Map keeps north up).
                        // The compass toggle is per-drive.
                        navNorthUp = if (navStarted) com.lampp.nmaxconnect.feature.map.ui.NavNorthUp.on.value else it.navNorthUp,
                        arrived = ns.arrived,
                        nav = ns.nav,
                        maneuverText = ns.maneuverText,
                        activeRoute = if (ns.navigating && ns.route != null) ns.route else it.activeRoute,
                        fasterRoute = ns.fasterRoute,
                        fasterSavingSeconds = ns.fasterSavingSeconds,
                        navAlternates = if (ns.navigating) ns.alternates else emptyList(),
                        arrivedLabel = ns.destinationLabel,
                        navDestAddress = ns.destinationAddress,
                        arrivedDistanceMeters = ns.tripDistanceMeters,
                        arrivedSeconds = ns.tripElapsedSeconds,
                    )
                }
                // Local-only nav breadcrumbs (no-op unless Diagnostics is opted in): a
                // start/arrival trail + per-drive distance & time, so an exported session shows
                // what the nav engine did - the tuning signal that pairs with the raw GPS trip
                // trace. Rides the existing opt-in; never uploaded.
                if (navStarted) diag.record("nav", "start → ${ns.destinationLabel.ifBlank { "host.destination" }}")
                // Heartbeat the resume timestamp while a REAL drive is under way (skip replay/demo, which
                // don't persist) so the resume window measures time since the INTERRUPTION, not since nav
                // start - else a drive longer than MapViewModel.RESUME_MAX_AGE_MS could never be resumed (audit 2026-07-06).
                if (ns.navigating && navResumePrefs.contains("lat")) {
                    val now = System.currentTimeMillis()
                    if (now - lastNavHeartbeatMs > MapViewModel.NAV_HEARTBEAT_MS) {
                        lastNavHeartbeatMs = now
                        navResumePrefs.edit().putLong("at", now).apply()
                    }
                }
                if (justArrived) {
                    offerDrivenRoute()
                    clearPersistedNav()
                    // The pre-trip chooser (top card, start's alternates, last reroute's line) must not
                    // reappear under the arrival card once navigating flips false (owner 2026-11-12).
                    _state.update { it.copy(activeRoute = null, routes = emptyList(), directionsOpen = false, directionsWaypoints = emptyList()) }
                    // NavEvent.Arrived fires only at the FINAL host.destination, so this is safe for multi-stop trips.
                    diag.record(
                        "nav",
                        "arrived → ${ns.destinationLabel.ifBlank { "host.destination" }}",
                        String.format(
                            java.util.Locale.US, "drove %.2f mi in %.0f min",
                            ns.tripDistanceMeters / 1609.34, ns.tripElapsedSeconds / 60.0,
                        ),
                    )
                }
            }
        }
    }

    private var navStartJob: kotlinx.coroutines.Job? = null

    fun startNav() {
        host.autoStartOnRoute = false // an explicit Start supersedes any pending auto-start
        val route = _state.value.activeRoute ?: return
        // RE-ENTRANCY GUARD (user 2026-07-16: multiple "Starting navigation" from double-tapping
        // while start was slow): ignore Start while a start is already in flight or nav is running.
        if (navStartJob?.isActive == true || _state.value.navigating) return
        // The pre-nav search's results are stale junk once driving - and the nav bottom slot
        // yields to a NON-EMPTY results list (the in-nav along-route flow), so leftovers from
        // planning made the chooser's Start bar render over a live drive (device 2026-07-14).
        // A step looked at in the chooser is not carried into the drive, which would open on it.
        _state.update { it.copy(results = emptyList(), query = "", resultsCollapsed = false, previewStepIndex = null) }
        com.lampp.nmaxconnect.feature.map.ui.place.NavStarting.on.value = true
        navStartJob = scope.launch {
            // If they hit Start before a picked alternate finished naming, name it first (this IS
            // on the critical path - the route isn't drivable until it's named - but it's a fast
            // OSRM snap, not the 25 s Overpass fetch that used to block here).
            val named = if (route.provisional) host.nameIfNeeded(route).also { _state.update { s -> s.copy(activeRoute = it) } } else route
            // Google-style courtesy: warn once, card + voice, when this drive lands within an hour
            // of the host.destination's closing time (or after it).
            maybeWarnClosingSoon(named)
            launchNav(named)
        }.also { job -> job.invokeOnCompletion { com.lampp.nmaxconnect.feature.map.ui.place.NavStarting.on.value = false } }
    }

    /** Warn at nav start when the trip reaches a place within an hour of its closing, or after it,
     *  so nobody drives forty minutes to a place that locks its doors on arrival. Checks every stop
     *  still ahead (issue #606), then the destination; one warning, the earliest problem first,
     *  flashed, spoken and sent to the car. Closing time comes from the place's own localized status
     *  text ([com.lampp.nmaxconnect.feature.map.core.data.ClosingTime]); no parsable status, no warning. */
    private fun maybeWarnClosingSoon(route: com.lampp.nmaxconnect.feature.map.core.model.Route) {
        for ((stop, eta) in stopArrivals(route, _state.value.directionsWaypoints)) {
            closingMessage(stop, eta)?.let { warnClosing(it); return }
        }
        val sel = _state.value.selected ?: return
        val end = route.polyline.lastOrNull() ?: return
        if (sel.location.distanceTo(end) > 200.0) return // the selected place isn't this trip's host.destination
        closingMessage(sel, route.durationInTrafficSeconds ?: route.durationSeconds)?.let { warnClosing(it) }
    }

    /** Seconds from now to each of [stops] along [route]: the route's own leg times up to the
     *  stop when it carries them ([com.lampp.nmaxconnect.feature.map.core.nav.NavEngine.legSecondsTo]), else the trip's
     *  time less the steps' pro-rated time past the stop's mark
     *  ([com.lampp.nmaxconnect.feature.map.core.nav.NavEngine.secondsBeyond]); the figure the bar starts the stop on. A
     *  stop the line does not pass near ([com.lampp.nmaxconnect.feature.map.core.nav.NavEngine.stopMarks]) is skipped. */
    private fun stopArrivals(route: com.lampp.nmaxconnect.feature.map.core.model.Route, stops: List<Place>): List<Pair<Place, Double>> {
        if (stops.isEmpty() || route.polyline.size < 2) return emptyList()
        val total = route.durationInTrafficSeconds ?: route.durationSeconds
        val marks = com.lampp.nmaxconnect.feature.map.core.nav.NavEngine.stopMarks(route, stops.map { it.location })
        return stops.indices.mapNotNull { i ->
            marks[i]?.let { m ->
                val toStop = com.lampp.nmaxconnect.feature.map.core.nav.NavEngine.legSecondsTo(route, m) ?: (total - com.lampp.nmaxconnect.feature.map.core.nav.NavEngine.secondsBeyond(route, m))
                stops[i] to toStop.coerceIn(0.0, total.coerceAtLeast(0.0))
            }
        }
    }

    /** A stop added during the drive (issue #606): once the replanned route is in, the stop's place
     *  along it gives its arrival, and the same check runs on it. Waits up to 20 s for the new route. */
    private fun warnClosingForAddedStop(p: Place) {
        if (p.statusText.isNullOrBlank()) return
        val before = navSession.state.value.route
        scope.launch {
            val fresh = kotlinx.coroutines.withTimeoutOrNull(20_000L) {
                navSession.state.first { it.route != null && it.route !== before }.route
            } ?: return@launch
            val eta = stopArrivals(fresh, listOf(p)).firstOrNull()?.second ?: return@launch
            closingMessage(p, eta)?.let { warnClosing(it) }
        }
    }

    /** "X closes at 9:00 PM and you arrive around 8:40 PM" when [p] closes within an hour of an
     *  arrival [etaSec] from now, or before it; null otherwise or when its hours are unknown. */
    private fun closingMessage(p: Place, etaSec: Double): String? {
        val closing = com.lampp.nmaxconnect.feature.map.core.data.ClosingTime.closingMinuteOfDay(p.statusText, p.openNow) ?: return null
        val cal = java.util.Calendar.getInstance()
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        // A closing that reads EARLIER than now is past midnight ("Closes 1 AM" seen at 11 PM).
        val closeAbs = if (closing < nowMin) closing + 24 * 60 else closing
        val arriveMin = nowMin + (etaSec / 60.0).toInt()
        val gap = closeAbs - arriveMin
        if (gap >= 60) return null
        return appContext.getString(
            if (gap < 0) R.string.mapvm_closing_before_arrival else R.string.mapvm_closing_soon,
            p.name,
            formatMinuteOfDay(closeAbs % 1440),
            formatMinuteOfDay(arriveMin % 1440),
        )
    }

    private fun warnClosing(msg: String) {
        host.flashStatus(msg, 15_000L)
        voice.speak(msg)
    }

    /** A minute-of-day in the user's clock format (locale + the system 12/24-hour setting). */
    private fun formatMinuteOfDay(min: Int): String {
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, min / 60)
        cal.set(java.util.Calendar.MINUTE, min % 60)
        return android.text.format.DateFormat.getTimeFormat(appContext).format(cal.time)
    }

    // ---- The way you drove (issue #622): kept in memory for the drive, one point per
    // DRIVE_TRACE_STEP_M; on arrival it is offered for saving when it left the planned route.
    private val driveTrace = ArrayList<LatLng>()
    private var drivePlanned: List<LatLng> = emptyList()

    private fun beginDriveTrace(route: com.lampp.nmaxconnect.feature.map.core.model.Route) {
        driveTrace.clear()
        drivePlanned = route.polyline
        _state.update { it.copy(drivenRouteOffer = null) }
    }

    fun recordDriveFix(p: LatLng) {
        if (!_state.value.navigating) return
        val last = driveTrace.lastOrNull()
        if (last == null || last.distanceTo(p) >= DRIVE_TRACE_STEP_M) driveTrace += p
    }

    private fun offerDrivenRoute() {
        val trace = driveTrace.toList()
        val planned = drivePlanned
        // The drive is over, so its trace is too. A drive begun elsewhere (the car screen starts
        // the session itself) never came through beginDriveTrace, and went on adding to this one.
        driveTrace.clear()
        drivePlanned = emptyList()
        if (planned.size < 2) return
        val forced = com.lampp.nmaxconnect.feature.map.ui.AppTune.local("drivenOfferAlways")?.let { it >= 0.5 } == true
        scope.launch {
            val own =
                withContext(Dispatchers.Default) { com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.droveOwnWay(trace, planned) }
            if ((own || forced) && trace.size >= 2) _state.update { it.copy(drivenRouteOffer = trace) }
        }
    }

    private fun launchNav(route: com.lampp.nmaxconnect.feature.map.core.model.Route) {
        val dest = host.destination ?: route.polyline.lastOrNull() ?: return
        host.startLocation() // make sure live fixes are flowing - they drive the nav loop
        // Stops are stored in travel order (swapDirections reverses the list itself) → per-stop arrival
        // cues + reroute-through-remaining.
        val s = _state.value
        val stops = navStopsFor(route, s.directionsWaypoints)
        // Robust host.destination lines for the ARRIVE step: name, else address, else the raw
        // coordinates (offline routing can have any of those missing); the address rides along
        // only when it says something the primary line doesn't.
        val (destName, destAddr) = NavSession.destinationDisplay(s.selected?.name, s.selected?.address, dest)
        navSession.start(
            route, dest, destName, s.selectedEngine?.packageName, stops, TravelMode.MOTORBIKE, destinationAddress = destAddr.orEmpty(),
            alternates = s.routes.filter { it !== route && it !== s.activeRoute },
        )
        navSession.plannedWayName = route.savedName // a saved route: leaving it is said once (NavSession.reroute)
        beginDriveTrace(route)
        NavigationService.start(appContext)
        persistNav(dest, s.selected?.name.orEmpty(), TravelMode.MOTORBIKE) // so a process-kill mid-drive can resume
        if (_state.value.resumeNavLabel != null) _state.update { it.copy(resumeNavLabel = null) } // starting fresh clears any stale offer
        // If the phone has no voice engine, say so once instead of going silent - with a pill
        // straight to the voice library. Not when spoken directions are OFF: silence is chosen.
        if (voice.availableEngines().isEmpty() && !voice.muted) {
            host.showStatus(appContext.getString(R.string.mapvm_no_voice_engine), voiceAction = true)
        }
    }

    fun stopNav() {
        NavigationService.stop(appContext)
        navSession.stop()
        driveTrace.clear(); drivePlanned = emptyList() // an ended drive's trace is not the next drive's
        clearPersistedNav() // this drive is over → don't offer to resume it next launch
        _state.update {
            it.copy(
                showSteps = false, previewStepIndex = null, navCameraDetached = false, inNavOverview = false,
                // The drive is over: drop the route + chooser leftovers too. The nav observer
                // deliberately KEEPS activeRoute when navigating flips false (the arrival card
                // still shows the route), so the explicit end is where it clears - Ending a
                // drive used to leave the blue line drawn on the bare map (user 2026-07-14).
                activeRoute = null, routes = emptyList(), directionsOpen = false,
                directionsWaypoints = emptyList(),
                // The next drive starts a fresh dictionary: an obf route brings its roads' Latin
                // aliases with it and the nav tiles add the rest as they load (issue #184).
                roadNameLatin = emptyMap(),
            )
        }
        voice.roadNameLatin = emptyMap()
    }

    /** User panned the map during navigation → detach the follow-camera so they
     *  can look around (a "Re-center" button reattaches it). Ignored mid step-
     *  preview, where the banner swipe already drives the camera. */
    fun onNavPanned() {
        val s = _state.value
        if (s.navigating && s.previewStepIndex == null && !s.navCameraDetached) {
            _state.update { it.copy(navCameraDetached = true) }
        }
        if (s.inNavOverview) _state.update { it.copy(inNavOverview = false) } // a pan leaves the overview
    }

    /** Re-center on the vehicle and resume follow (the in-nav Re-center button). */

    /** Re-attach the follow-camera AND snap the maneuver banner back to the current
     *  step - so recenter undoes both a manual pan and a swipe-ahead step preview. */
    fun recenterNav() = _state.update { it.copy(navCameraDetached = false, previewStepIndex = null, inNavOverview = false) }

    /** The in-nav whole-route overview (Google's fly-over). CAMERA ONLY - guidance, voice and the
     *  moving puck are untouched; marking the camera detached makes the follow step aside and puts
     *  the Re-center button up, which glides straight back into the follow. The view layer does the
     *  actual bounds fit off MapScreen's overview tick. */
    fun navOverview() = _state.update { it.copy(navCameraDetached = true, previewStepIndex = null, inNavOverview = true) }

    /** The in-nav compass button: toggle the follow camera between heading-up and north-up. */
    fun toggleNavNorthUp() {
        _state.update { it.copy(navNorthUp = !it.navNorthUp) }
    }

    fun navStopsForEditor(): List<Place> {
        val known = _state.value.directionsWaypoints
        return navSession.remainingStops().map { st ->
            known.firstOrNull { it.location == st.location }
                ?: Place(id = "stop:${st.location.lat},${st.location.lng}", name = st.label, location = st.location)
        }
    }

    /** The labels of the stops still ahead, for the nav sheet's Stops row. */
    fun navRemainingStopLabels(): List<String> = navSession.remainingStops().map { it.label }

    /** The drive's stop list for [route]: the user's stops, or, for a route the camera pass built
     *  through side-street points (issue #600), its whole waypoint plan with those points as SILENT
     *  stops, so a traffic re-check keeps the detour instead of routing back past the cameras. */
    private fun navStopsFor(route: Route, waypoints: List<com.lampp.nmaxconnect.feature.map.core.model.Place>): List<NavSession.NavStop> =
        if (route.detourPlan.isEmpty()) waypoints.map { NavSession.NavStop(it.location, it.name) }
        else route.detourPlan.map { p ->
            waypoints.firstOrNull { it.location == p }?.let { NavSession.NavStop(it.location, it.name) }
                ?: NavSession.NavStop(p, "", silent = true)
        }
    fun navRemainingStops(): List<com.lampp.nmaxconnect.feature.map.core.nav.NavSession.NavStop> = navSession.remainingStops()

    /** In-nav stop insert: hand the pick to the session (it replans the drive through it) and
     *  clear the search chrome so the nav view is what's on screen again. The chooser's waypoint
     *  list gains it too, so ending nav back into the panel shows the real trip. The stop goes
     *  last; the stops editor drags it into place. */
    fun addStopDuringNav(p: Place) {
        val loc = _state.value.myLocation ?: return
        warnClosingForAddedStop(p)
        navSession.addStop(com.lampp.nmaxconnect.feature.map.core.nav.NavSession.NavStop(p.location, p.name), loc, atEnd = true)
        _state.update {
            it.copy(
                directionsWaypoints = it.directionsWaypoints + p,
                results = emptyList(), query = "", suggestions = emptyList(), localSuggestions = emptyList(),
                selected = null, alongRouteDest = null, resultsCollapsed = false,
            )
        }
    }

    fun finishNav() {
        stopNav()
        host.clearSelection()
    }

    // --- nav resume across process death -----------------------------------------------------------

    /** Persist the active drive's DESTINATION so the next launch can offer to resume if the process was
     *  reaped mid-drive. Called on start + kept fresh through a resumed session. */
    private fun persistNav(dest: LatLng, label: String, mode: TravelMode) {
        navResumePrefs.edit()
            .putFloat("lat", dest.lat.toFloat()).putFloat("lng", dest.lng.toFloat())
            .putString("label", label).putString("mode", mode.name)
            .putLong("at", System.currentTimeMillis())
            .apply()
    }

    /** Nav ended (stopped/arrived/dismissed) → forget the resume target so it isn't offered next launch. */
    private fun clearPersistedNav() {
        resumeDest = null
        lastNavHeartbeatMs = 0L // next drive's heartbeat starts fresh
        navResumePrefs.edit().clear().apply()
        if (_state.value.resumeNavLabel != null) _state.update { it.copy(resumeNavLabel = null) }
    }

    /** On launch: a nav session persisted recently (process reaped mid-drive) → stash it + raise the
     *  "Resume navigation?" prompt. Stale (older than [MapViewModel.RESUME_MAX_AGE_MS], i.e. that drive is long over) →
     *  clear it silently. Called from init. */
    fun maybeOfferResume() {
        val at = navResumePrefs.getLong("at", 0L)
        if (at == 0L) return
        if (System.currentTimeMillis() - at > MapViewModel.RESUME_MAX_AGE_MS) { clearPersistedNav(); return }
        val lat = navResumePrefs.getFloat("lat", Float.NaN); val lng = navResumePrefs.getFloat("lng", Float.NaN)
        if (lat.isNaN() || lng.isNaN()) { clearPersistedNav(); return }
        resumeDest = LatLng(lat.toDouble(), lng.toDouble())
        resumeMode = runCatching { TravelMode.valueOf(navResumePrefs.getString("mode", null) ?: "DRIVE") }
            .getOrDefault(TravelMode.DRIVE)
        _state.update { it.copy(resumeNavLabel = navResumePrefs.getString("label", "") ?: "") }
    }

    /** User tapped "Resume": re-route from the CURRENT fix to the saved host.destination + start nav afresh
     *  (a fresh route handles however far you drove while the app was gone, and any traffic since). */
    fun resumeNav() {
        val dest = resumeDest ?: return
        val label = _state.value.resumeNavLabel.orEmpty()
        val mode = resumeMode
        if (_state.value.myLocation == null) { host.showStatus(appContext.getString(R.string.mapvm_resume_waiting_gps)); return }
        _state.update { it.copy(resumeNavLabel = null) }
        scope.launch {
            // Route from a FRESH fix, not the launch seed. A cold start shows the LAST KNOWN
            // position first (where the process died, minutes and miles ago), and routing from it
            // drew the blue line from there over the road already driven since (user 2026-09-19,
            // "resuming redraws the blue line over the entirety of the route"). Wait for the first
            // fix that arrives after the tap, briefly; past the wait the seed is what there is.
            host.startLocation()
            val seedFix = _state.value.myFixRaw
            val fresh = kotlinx.coroutines.withTimeoutOrNull(RESUME_FRESH_FIX_WAIT_MS) {
                _state.first { it.myFixRaw != null && it.myFixRaw != seedFix }
            }
            val origin = fresh?.myLocation ?: _state.value.myLocation
            if (origin == null) { host.showStatus(appContext.getString(R.string.mapvm_resume_waiting_gps)); return@launch }
            val routes = runCatching { dataSource.directions(origin, dest, mode, emptyList()) }.getOrDefault(emptyList())
            var route = routes.firstOrNull()
            if (route?.provisional == true) route = host.nameIfNeeded(route)
            if (route == null) { host.showStatus(appContext.getString(R.string.mapvm_resume_failed)); clearPersistedNav(); return@launch }
            host.destination = dest
            _state.update { it.copy(activeRoute = route, routes = routes) }
            // No address survives a process kill (only the label was persisted); destinationDisplay
            // still guarantees SOMETHING shows on the arrive step (label, else the coordinates).
            val (resumedName, _) = NavSession.destinationDisplay(label, null, dest)
            navSession.start(route, dest, resumedName, _state.value.selectedEngine?.packageName, emptyList(), mode)
            NavigationService.start(appContext)
            persistNav(dest, label, mode) // keep it persisted through the resumed drive
        }
    }

    /** User dismissed the resume prompt - forget it. */
    fun dismissResume() = clearPersistedNav()

    fun acceptFasterRoute() = navSession.acceptFasterRoute()

    fun dismissFasterRoute() = navSession.dismissFasterRoute()

    private suspend fun tunnelDeadReckonLoop() {
        while (true) {
            // Sleep until a drive is on: this loop used to wake every second for the whole life of
            // the view model, backgrounded or not (audit 2026-09-29).
            if (!_state.value.navigating) {
                drProgressM = Double.NaN
                _state.first { it.navigating }
            }
            delay(1_000)
            val s = _state.value
            val route = s.activeRoute
            val now = android.os.SystemClock.elapsedRealtime()
            val sinceFix = now - lastNavFedMs
            val eligible = s.navigating && route != null && route.polyline.size >= 2 &&
                !s.nav.offRoute && lastNavFedMs > 0L && sinceFix > MapViewModel.DR_START_MS
            if (!eligible) {
                drProgressM = Double.NaN
                continue
            }
            if (drProgressM.isNaN()) {
                // The feed just went quiet: seed from the engine's along-route progress + the
                // last shown speed. A standstill at signal loss never starts reckoning.
                drSpeed = (s.mySpeed ?: 0f).toDouble()
                if (drSpeed < MapViewModel.DR_MIN_SPEED) continue
                drProgressM = s.nav.traveledM
                // Never through the next turn blindly (issue #745): a feed that stalls at a
                // junction used to carry the puck down the turn the driver may not take. The
                // reckoning holds just short of the maneuver until a fix says where the car went.
                drCapM = s.nav.traveledM + s.nav.distanceToNextManeuver - MapViewModel.DR_TURN_HOLD_M
                drTotalM = 0.0
                drLastMs = now
                continue
            }
            val dt = ((now - drLastMs) / 1000.0).coerceIn(0.5, 3.0)
            drLastMs = now
            drSpeed *= kotlin.math.exp(-dt / MapViewModel.DR_DECAY_S)
            if (drSpeed < MapViewModel.DR_MIN_SPEED || drTotalM > MapViewModel.DR_MAX_M) continue // hold position, stay honest
            if (drProgressM >= drCapM) continue // at the turn: hold
            val step = minOf(drSpeed * dt, (drCapM - drProgressM).coerceAtLeast(0.0))
            drProgressM += step
            drTotalM += step
            val pt = pointAlongPolyline(route.polyline, drProgressM) ?: continue
            _state.update {
                it.copy(
                    myLocation = pt, mySpeed = drSpeed.toFloat(), mySpeedRaw = null,
                    center = pt, myLocationStale = false,
                    navStarved = it.navStarved || sinceFix > MapViewModel.NAV_STARVED_MS,
                )
            }
            host.restartStaleTimer() // keep the dot/arrow blue while the estimate runs
            navSession.onLocation(pt, com.lampp.nmaxconnect.feature.map.ui.Units.imperial.value, drSpeed)
        }
    }

    /** The point [m] meters along [poly] (clamped to the ends). Linear walk - called at 1 Hz. */
    private fun pointAlongPolyline(poly: List<LatLng>, m: Double): LatLng? {
        if (poly.size < 2) return null
        if (m <= 0.0) return poly.first()
        var acc = 0.0
        for (i in 1 until poly.size) {
            val seg = poly[i - 1].distanceTo(poly[i])
            if (seg <= 0.0) continue
            if (acc + seg >= m) {
                val f = ((m - acc) / seg).coerceIn(0.0, 1.0)
                return LatLng(
                    poly[i - 1].lat + (poly[i].lat - poly[i - 1].lat) * f,
                    poly[i - 1].lng + (poly[i].lng - poly[i - 1].lng) * f,
                )
            }
            acc += seg
        }
        return poly.last()
    }

    private var navControlsJob: Job? = null
    private var navControlsKey: String? = null // set only after a corridor fetch SUCCEEDED

    /**
     * Issue #248: fetch the traffic lights + stop signs along the ROUTE CORRIDOR once per driven route
     * (nav start + every reroute/faster-route swap) and serve [MapUiState.trafficControls] from that set
     * for the whole drive - the viewport-box path refetched every time the moving camera neared its
     * cached box edge, and the churn (against mirrors that are sometimes down) made the icons appear
     * rarely and vanish quickly during nav. Same cluster-per-intersection pass as the box path.
     */
    private fun refreshNavRouteControls(route: com.lampp.nmaxconnect.feature.map.core.model.Route) {
        val poly = route.polyline
        if (poly.size < 2) return
        // Key on endpoints + coarse length: a same-course heal (stepsUpgrade/trafficUpgrade swaps the
        // route OBJECT, not the drive) must not refetch; a real reroute moves the start point and an
        // accepted faster route changes the length.
        val f = poly.first(); val l = poly.last()
        val key = String.format(
            java.util.Locale.US, "%.4f,%.4f|%.4f,%.4f|%d",
            f.lat, f.lng, l.lat, l.lng, (route.distanceMeters / 500).toInt(),
        )
        if (key == navControlsKey) return
        navControlsJob?.cancel()
        navControlsJob = scope.launch {
            val t0 = android.os.SystemClock.elapsedRealtime()
            val res = when (host.roadFeaturesCoverRoute(poly)) {
                MapViewModel.RoadCover.LOADED -> withContext(Dispatchers.Default) {
                    com.lampp.nmaxconnect.feature.map.data.RoadFeatures.controlsAlong(poly, 120.0)
                }
                    .also {
                        android.util.Log.i("MapControls", "baked route controls=${it.size} pts=${poly.size} in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
                    }
                MapViewModel.RoadCover.FAILED -> {
                    android.util.Log.i("MapControls", "route road-features download FAILED")
                    com.lampp.nmaxconnect.feature.map.diag.TripNote.add("signs: the route's file did not load, falling back to what is in view")
                    return@launch
                }
                MapViewModel.RoadCover.NONE -> runCatching {
                    withContext(Dispatchers.IO) {
                        com.lampp.nmaxconnect.feature.map.core.data.OverpassTrafficSignals.fetchControlsAlongCorridor(http, poly)
                    }
                }.getOrNull() ?: run {
                    // Key stays unset → the viewport-box path keeps serving as the fallback (fetch-fail
                    // honesty, same contract as the box fetch: never cache a failure as "no controls").
                    android.util.Log.i("MapControls", "route corridor fetch FAILED (all endpoints)")
                    return@launch
                }
            }
            val merged = withContext(Dispatchers.Default) {
                // A STOP SIGN counts when its node is ON the route and its road runs the way you
                // are going (RouteProjection.stopIsOnRoute, on the raw nodes, before clustering).
                // OSM maps one sign per approach, so the 120 m corridor also holds the sign for the
                // street that ENTERS your road (right place, wrong direction) and every sign on
                // the parallel street a block over (right direction, wrong place); the direction
                // test alone kept the second kind (user drive 2026-10-01).
                val onRoute = controlsOnRoute(poly, res)
                onRoute.groupBy { it.kind }.flatMap { (kind, group) ->
                    com.lampp.nmaxconnect.feature.map.core.data.MapDeclutter.cluster(group, MapViewModel.CONTROLS_CLUSTER_M) { it.loc }
                        .map { c -> com.lampp.nmaxconnect.feature.map.core.data.TrafficControl(c.centroid, kind) }
                }
            }
            val kept = if (merged.size <= MapViewModel.CONTROLS_ROUTE_CAP) merged else {
                val lngScale = kotlin.math.cos(Math.toRadians(f.lat))
                merged.sortedBy {
                    val dLat = it.loc.lat - f.lat; val dLng = (it.loc.lng - f.lng) * lngScale
                    dLat * dLat + dLng * dLng
                }.take(MapViewModel.CONTROLS_ROUTE_CAP)
            }
            android.util.Log.i("MapControls", "route corridor fetched=${res.size} merged=${merged.size} kept=${kept.size}")
            navControlsKey = key
            com.lampp.nmaxconnect.feature.map.diag.TripNote.add("signs: route set, ${kept.size} on the route of ${res.size} near it")
            host.controlsBox = null // the box cache is superseded; the post-nav viewport refresh repaints fresh
            host.cancelViewportControls() // and kill a box fetch still inside its settle, or it lands on top of this
            _state.update { it.copy(trafficControls = kept) }
        }
    }

    /** Nav ended - drop the corridor set's ownership so browse viewport fetches repaint the layer. */
    private fun clearNavRouteControls() {
        if (navControlsKey == null && navControlsJob == null) return
        navControlsJob?.cancel(); navControlsJob = null
        navControlsKey = null
        host.controlsBox = null
    }
}

/** How long a resume waits for a fix newer than the launch seed before routing from the seed. */
private const val RESUME_FRESH_FIX_WAIT_MS = 8_000L

/** One point of the driven trace per this much travel ("save the way you drove"). */
private const val DRIVE_TRACE_STEP_M = 15.0

/** The road furniture that is the driver's own: a stop sign whose node is ON the route with its
 *  road running the route's way, and a light, hump or crossing within reach of the line. Used for
 *  the drive's corridor set AND for the whole-view fallback during a drive, so that whichever
 *  path fills the layer, nothing off the route is ever drawn while navigating. */
internal fun controlsOnRoute(poly: List<com.lampp.nmaxconnect.feature.map.core.model.LatLng>, all: List<com.lampp.nmaxconnect.feature.map.core.data.TrafficControl>): List<com.lampp.nmaxconnect.feature.map.core.data.TrafficControl> {
    if (poly.size < 2) return emptyList()
    val cum = com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.cumulative(poly)
    return all.filter { c ->
        when (c.kind) {
            com.lampp.nmaxconnect.feature.map.core.data.TrafficControl.Kind.STOP ->
                com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.stopIsOnRoute(poly, cum, c.loc, c.roadBearingDeg)
            else -> com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.signalIsOnRoute(poly, cum, c.loc)
        }
    }
}
