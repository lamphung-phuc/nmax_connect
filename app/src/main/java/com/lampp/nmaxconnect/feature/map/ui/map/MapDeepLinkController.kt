package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.data.MapDataSource
import com.lampp.nmaxconnect.feature.map.core.data.MapLink
import com.lampp.nmaxconnect.feature.map.core.data.MapLinkParser
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.LINK_ANCHOR_MAX_M
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.LINK_ORIGIN_HERE_M
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.LINK_PLACE_TIMEOUT_MS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.LINK_VIAS_MAX
import com.lampp.nmaxconnect.feature.map.ui.place.LinkTrip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Deep links, shared text and shared multi-stop trips, split out of [MapViewModel].
 */
internal class MapDeepLinkController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val dataSource: MapDataSource,
    private val diag: com.lampp.nmaxconnect.feature.map.core.diag.DiagLog,
    private val host: Host,
) {
    interface Host {
        var launchLink: Boolean
        var openDirectionsOnResult: Boolean
        val searchJob: Job?
        fun cancelRouteAndSuggestJobs()
        fun runSearch(q: String, near: LatLng?)
        fun onMapLongPress(location: LatLng)
        fun selectPlace(p: Place)
        fun selectContactPlace(base: Place)
        fun flashStatus(msg: String, millis: Long = 4500L)
        fun showStatus(msg: String, voiceAction: Boolean = false)
        fun routeToSelected()
        fun plausibleBias(l: LatLng?): LatLng?
        suspend fun offlineSearch(q: String, near: LatLng?): List<Place>
        fun beginPickOrigin()
        fun beginPickStop()
        fun onQueryChange(q: String)
        fun syncRoutingAvoid()
        fun route()
    }

    /** Text SHARED to Map (the system share sheet): a Google Maps share link imports like a
     *  pasted one, a geo:/maps URL opens like a deep link, and anything else - an address, a
     *  place name - just searches. Share payloads are usually "Check out X! https://..." so the
     *  link is fished out of the prose first. */
    fun openSharedText(raw: String) {
        if (raw.isNotBlank()) host.launchLink = true // read once, by openStartView
        val token = raw.trim().split(Regex("\\s+")).firstOrNull {
            MapLinkParser.isShareLink(it) || it.startsWith("http", ignoreCase = true) || it.startsWith("geo:", ignoreCase = true)
        }
        when {
            token != null && MapLinkParser.isShareLink(token) -> {
                _state.update { it.copy(query = token) }
                host.runSearch(token, _state.value.myLocation ?: _state.value.center)
            }
            token != null -> {
                val link = MapLinkParser.parse(token)
                if (link != null) openDeepLink(link)
                else host.runSearch(raw.trim(), _state.value.myLocation ?: _state.value.center)
            }
            raw.isNotBlank() -> {
                _state.update { it.copy(query = raw.trim()) }
                host.runSearch(raw.trim(), _state.value.myLocation ?: _state.value.center)
            }
        }
    }

    fun openDeepLink(link: MapLink) {
        host.launchLink = true
        // A trip still being looked up from an earlier link gives way to this one.
        linkTripJob?.cancel()
        clearLinkTrip()
        // A directions link opens directions; a plain location link opens the place.
        if (link.directions) {
            diag.record("search", "link: directions")
            openDirectionsLink(link)
            return
        }
        // A place link with no coordinate carries its feature id, whose first half is an S2 cell
        // near the place (issue #796): the search is biased there, not to the phone, so a link to
        // another city finds its place, and the hit whose id matches is the one that opens.
        val cell = if (link.lat == null || link.lng == null) MapLinkParser.featureCell(link.featureId) else null
        val near = link.lat?.let { la -> link.lng?.let { ln -> LatLng(la, ln) } } ?: cell
        val q = link.query
        when {
            !q.isNullOrBlank() -> {
                _state.update { it.copy(query = q, center = near ?: it.center, centerZoom = link.zoom) }
                host.runSearch(q, near ?: _state.value.myLocation ?: _state.value.center)
                val key = com.lampp.nmaxconnect.feature.map.core.data.TakeoutCsv.featureKey(link.featureId)
                if (key != null) pickLinkHit(q, key) else if (near != null) anchorLinkSearch(q, near)
            }
            near != null -> {
                host.onMapLongPress(near)
                // A long-press is always at an on-screen point, so it never moves the camera. A
                // deep link's point can be anywhere: fly there too (honoring its z= when given),
                // or the sheet opens for a place the map isn't showing (the camera stayed home on
                // every geo: URI, cold or warm).
                // The zoom goes in AFTER the pin: dropping a pin clears it, and a second pin
                // drop that once followed this line threw every link's z= away.
                _state.update { it.copy(center = near, centerZoom = link.zoom) }
            }
        }
    }

    /** A place link carries the place's feature id: once the search by its name lands, the hit whose
     *  id matches opens, so a chain's other branches are passed over. Nothing matching leaves the
     *  results as they are. */
    private fun pickLinkHit(label: String, key: String) {
        val job = host.searchJob ?: return
        scope.launch {
            job.join()
            val s = _state.value
            if (s.query != label || s.navigating || s.directionsOpen) return@launch
            val hit = com.lampp.nmaxconnect.feature.map.core.data.TakeoutCsv.byKey(s.results, key) ?: return@launch
            android.util.Log.i("MapLink", "place link: opened the hit by feature id among ${s.results.size}")
            if (s.selected?.id != hit.id) host.selectPlace(hit)
        }
    }

    /**
     * A link that names something at a point (`geo:lat,lng?q=Name`, what contacts, calendars and
     * messengers send). The name is searched near the point; when nothing found is anywhere
     * near it, the point itself opens under the link's name. The sender gave a position, and a
     * namesake across the world is not what it meant. A category ("restaurants" near a point)
     * finds places close by and is left alone.
     */
    private fun anchorLinkSearch(label: String, at: LatLng) {
        val job = host.searchJob ?: return
        scope.launch {
            job.join()
            val s = _state.value
            if (s.query != label || s.navigating || s.directionsOpen || s.results.any { it.location.distanceTo(at) <= LINK_ANCHOR_MAX_M }) return@launch
            // The search may have opened its far top hit already: only that, or nothing, is replaced.
            if (s.selected != null && s.results.none { it.id == s.selected.id }) return@launch
            android.util.Log.i("MapLink", "named point: ${s.results.size} result(s), none near the link's point; showing the point")
            _state.update { it.copy(results = emptyList(), status = null, resultsMoreQuery = null, query = "") }
            host.selectContactPlace(Place(id = "pin:${at.lat},${at.lng}", name = label, location = at))
        }
    }

    // A DIRECTIONS link from another app (issue #632: Telegram's Directions button, Google's Maps
    // URLs, google.navigation:) opens the route chooser on its destination, as a motorbike trip
    // whatever mode the link names. A link with a start or stops is a trip (openTripLink).

    /** The trip of a link that carried points dragged onto its route: every point between start
     *  and end in travel order, the stops and the dragged ones, for the trip to [dest] (from
     *  [origin], or from here when null). [route] goes through all of them while the trip is
     *  still the link's, and they ride on as the route's plan, so a drive passes the dragged
     *  points as silent stops. */
    private class LinkPlan(val points: List<LatLng>, val dest: LatLng, val origin: LatLng?)

    @Volatile private var linkPlan: LinkPlan? = null

    fun clearLinkPlan() { linkPlan = null }

    fun takePlanFor(dest: LatLng, origin: LatLng, stops: List<LatLng>): List<LatLng>? {
        val plan = linkPlan?.takeIf { lp ->
            lp.dest == dest && (lp.origin == null || lp.origin == origin) && lp.points.filter { it in stops } == stops
        }?.points
        if (plan == null) linkPlan = null
        return plan
    }

    private fun openDirectionsLink(link: MapLink) {
        val me = _state.value.myLocation
        // A start at (or near) where the user is means "from here", which is the chooser's default.
        val start = link.origin?.takeUnless { o ->
            val la = o.lat; val ln = o.lng
            la != null && ln != null && me != null && me.distanceTo(LatLng(la, ln)) < LINK_ORIGIN_HERE_M
        }
        var places = 0; var dragged = 0
        val stops = link.stops.filter {
            if (it.via) dragged++ < LINK_VIAS_MAX else places++ < com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.MAX_STOPS
        }
        if (places > com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.MAX_STOPS) host.flashStatus(appContext.getString(R.string.stops_max, com.lampp.nmaxconnect.feature.map.core.nav.SavedRoutes.MAX_STOPS))
        diag.record(
            "search",
            "directions link: dest ${if (link.lat != null) "point" else "name"}, " +
                "start ${if (start == null) "here" else "given"}, ${stops.count { !it.via }} stop(s), ${stops.count { it.via }} dragged point(s)"
        )
        // A trip, not just a place to go: every place of it is shown and looked up at once.
        if (start != null || stops.isNotEmpty()) { openTripLink(link, start, stops); return }
        val la = link.lat; val ln = link.lng
        if (la != null && ln != null) {
            val pt = LatLng(la, ln)
            _state.update { it.copy(center = pt, centerZoom = link.zoom) }
            scope.launch {
                // Only a directions link pairs a name with that place's own coordinate. A place
                // or geo: link's point can be the sharer's map center or a "near here" hint.
                val place = (if (link.directions) linkPin(link) else null)
                    ?: runCatching { dataSource.reverseGeocode(pt) }.getOrNull()?.copy(location = pt)
                    ?: Place(id = "pin:$la,$ln", name = appContext.getString(R.string.mapvm_dropped_pin), location = pt)
                host.selectPlace(place)
                host.routeToSelected()
            }
        } else {
            val q = link.query ?: return
            host.openDirectionsOnResult = true
            _state.update { it.copy(query = q) }
            host.runSearch(q, me ?: _state.value.center)
        }
    }

    /** A place of a directions link that came with its name and its own coordinate (the link's
     *  data blob): used as it is, with no lookup. */
    private fun linkPin(o: MapLink): Place? {
        val la = o.lat ?: return null; val ln = o.lng ?: return null
        val name = o.query?.takeIf { it.isNotBlank() } ?: return null
        return Place(id = "pin:$la,$ln", name = name, location = LatLng(la, ln))
    }

    /** One place of a directions link: a name with its own coordinate is used as it is, a bare
     *  coordinate becomes a pin with its address looked up, and a name or address is searched
     *  near [near] and its first hit taken. An address the search does not carry is asked of
     *  Google's autocomplete, which geocodes it, and with no connection the downloaded places and
     *  addresses answer. Null when a name finds nothing. */
    private suspend fun linkPlace(o: MapLink, near: LatLng?): Place? {
        linkPin(o)?.let { return it }
        val la = o.lat; val ln = o.lng
        if (la != null && ln != null) {
            val pt = LatLng(la, ln)
            return runCatching { dataSource.reverseGeocode(pt) }.getOrNull()?.copy(location = pt)
                ?: Place(id = "pin:$la,$ln", name = appContext.getString(R.string.mapvm_dropped_pin), location = pt)
        }
        val q = o.query?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val bias = host.plausibleBias(near)
        val hits = runCatching { dataSource.search(q, bias, rankFrom = bias).places }.getOrNull().orEmpty()
        val address = com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore.looksLikeAddress(q)
        fun carries(p: Place) = com.lampp.nmaxconnect.feature.map.core.util.AddressQuery.matches(q, p.name, p.address)
        if (address) {
            hits.firstOrNull(::carries)?.let { return it }
            runCatching { dataSource.suggest(q, bias).places.firstOrNull(::carries) }.getOrNull()?.let { return it }
        }
        return hits.firstOrNull() ?: runCatching { host.offlineSearch(q, bias).firstOrNull() }.getOrNull()
    }

    private var linkTripJob: Job? = null

    fun cancelLinkTripJob() { linkTripJob?.cancel() }

    /** [linkPlace] with a deadline, so a name nothing answers for cannot hold the whole trip: an
     *  unfindable stop took 20 s on a Pixel 4a. The lookup runs unstructured, because a deadline
     *  only interrupts at a suspension point and a blocked request would outlive it. */
    private suspend fun linkPlaceWithin(o: MapLink, near: LatLng?): Place? {
        val lookup = kotlinx.coroutines.CoroutineScope(Dispatchers.IO).async { runCatching { linkPlace(o, near) }.getOrNull() }
        return kotlinx.coroutines.withTimeoutOrNull(LINK_PLACE_TIMEOUT_MS) { lookup.await() }.also { if (it == null) lookup.cancel() }
    }

    /** Where each of the trip's stops sat among the link's stops, while the trip is still the
     *  link's own. A stop found later ([findLinkStop]) goes back in at its place. */
    var linkStopSlots: List<Int> = emptyList()

    /** The link stop being searched for, -1 when none. */
    var linkFindSlot = -1

    init { LinkTrip.find = ::findLinkStop; LinkTrip.pickStart = { host.beginPickOrigin() } }

    /** "Search for it" on a stop the link named and nothing answered for: the stop search opens
     *  on the link's own words, and the pick lands where the link had the stop ([addStop]). */
    fun findLinkStop(slot: Int) {
        val row = LinkTrip.view.value?.stops?.getOrNull(slot)?.takeIf { it.lookup == LinkTrip.Lookup.NOT_FOUND } ?: return
        host.beginPickStop()
        linkFindSlot = slot
        host.onQueryChange(row.label)
    }

    /** The destination and stops a link's trip ended up with, so [route] can drop the card's
     *  not-found note as soon as the trip is edited into something else. */
    var linkTripFor: Pair<LatLng, List<LatLng>>? = null

    /** The endpoints card goes back to the trip as it is: no loading rows, no not-found note. */
    fun clearLinkTrip() {
        com.lampp.nmaxconnect.feature.map.ui.place.LinkTrip.view.value = null
        com.lampp.nmaxconnect.feature.map.ui.place.LinkTrip.asking.value = null
        linkTripFor = null
        linkStopSlots = emptyList()
        linkFindSlot = -1
    }

    /**
     * A directions link with a start or stops, a trip planned elsewhere (most often on a desktop).
     * It used to open on the destination alone, searched like a typed "navigate to", and the start
     * and stops were looked up one after another once that route was on screen, so the trip
     * arrived in pieces seconds apart and looked like it had not worked. Now the chooser opens at
     * once on the whole trip, every place shown by what the link calls it, each looking itself up
     * (the destination first, so the rest are searched near it, then all the others together),
     * and the trip is routed ONCE when every place has answered. A place that finds nothing stays
     * on the card as not found, and the route goes on through the rest; with no destination there
     * is no trip, and the status says which name found nothing.
     */
    private fun openTripLink(link: MapLink, start: MapLink?, all: List<MapLink>) {
        // A drive is under way: the trip's chooser would open under the nav bar and its card over
        // the turn banner. It says so instead.
        if (_state.value.navigating) { host.flashStatus(appContext.getString(R.string.link_trip_while_navigating)); return }
        linkTripJob?.cancel(); host.cancelRouteAndSuggestJobs()
        host.openDirectionsOnResult = false
        linkPlan = null
        val mids = all.filter { !it.via }
        LinkTrip.view.value = LinkTrip.View(start?.let { LinkTrip.Row(it.label) }, mids.map { LinkTrip.Row(it.label) }, LinkTrip.Row(link.label))
        linkTripFor = null
        _state.update {
            it.copy(
                selected = null, query = "", results = emptyList(), suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList(),
                status = null, searching = false,
                directionsOpen = true, directionsReversed = false, directionsOrigin = null, directionsWaypoints = emptyList(),
                pickingOrigin = false, pickingDest = false, pickingStop = false, pickOnMap = null, alongRouteDest = null,
                editingStops = false, showSteps = false, previewStepIndex = null,
                routes = emptyList(), activeRoute = null,
                avoidTolls = false, avoidHighways = false, avoidFerries = false,
                openSavedRouteId = null,
            )
        }
        host.syncRoutingAvoid()
        fun mark(update: (LinkTrip.View) -> LinkTrip.View) { LinkTrip.view.value = LinkTrip.view.value?.let(update) }
        fun found(p: Place?) = if (p != null) LinkTrip.Lookup.FOUND else LinkTrip.Lookup.NOT_FOUND
        linkTripJob = scope.launch {
            val t0 = android.os.SystemClock.elapsedRealtime()
            val dest = linkPlaceWithin(link, _state.value.myLocation ?: _state.value.center)
            mark { it.copy(destination = it.destination.copy(lookup = found(dest))) }
            if (dest == null) {
                clearLinkTrip()
                _state.update { it.copy(directionsOpen = false) }
                host.showStatus(appContext.getString(R.string.intent_place_not_found, link.label))
                return@launch
            }
            val near = dest.location
            val startJob = start?.let { o ->
                async {
                    linkPlaceWithin(o, near).also { p -> mark { it.copy(origin = it.origin?.copy(lookup = found(p))) } }
                }
            }
            val midJobs = mids.mapIndexed { i, o ->
                async {
                    linkPlaceWithin(o, near).also { p ->
                        mark { v -> v.copy(stops = v.stops.mapIndexed { j, r -> if (j == i) r.copy(lookup = found(p)) else r }) }
                    }
                }
            }
            val startPlace = startJob?.await()
            val midPlaces = midJobs.map { it.await() }
            // Backed out while it looked: nothing to open.
            if (!_state.value.directionsOpen || LinkTrip.view.value == null) return@launch
            val stops = midPlaces.filterNotNull()
            android.util.Log.i("MapLink", "trip link: ${stops.size} of ${mids.size} stop(s) found, start ${if (start == null) "here" else if (startPlace != null) "found" else "not found"}, in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
            // The destination's sheet behind the chooser, as any directions has (Back returns to it).
            host.selectPlace(dest)
            _state.update {
                it.copy(
                    directionsOpen = true, directionsReversed = false, directionsOrigin = startPlace, directionsWaypoints = stops,
                    openSavedRouteId = null,
                )
            }
            // Points dragged onto the route on a desktop ride along in travel order with the
            // stops that were found, so the route goes the way it was drawn.
            if (all.any { it.via }) {
                var k = 0
                val points = all.mapNotNull { m ->
                    if (m.via) m.lat?.let { la -> m.lng?.let { ln -> LatLng(la, ln) } } else midPlaces.getOrNull(k++)?.location
                }
                linkPlan = LinkPlan(points, dest.location, startPlace?.location)
            }
            val v = LinkTrip.view.value
            if (v == null || v.notFound.isEmpty()) clearLinkTrip()
            else {
                LinkTrip.view.value = v.copy(resolving = false)
                linkTripFor = dest.location to stops.map { it.location }
                linkStopSlots = midPlaces.withIndex().filter { it.value != null }.map { it.index }
                // A place of the planned trip is missing: say so in a dialog, one place at a time.
                LinkTrip.asking.value = v.nextMissing()
            }
            host.route()
        }
    }
}
