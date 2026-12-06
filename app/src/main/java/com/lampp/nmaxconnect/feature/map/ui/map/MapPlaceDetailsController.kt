package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.feature.map.core.data.MapDataSource
import com.lampp.nmaxconnect.feature.map.core.data.SavedPlaceStore
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.SavedPlace
import com.lampp.nmaxconnect.feature.map.core.model.areaZoom
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.DETAILS_CACHE_MS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.ROUTE_ROW_ID
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.SAVED_ENRICH_SAME_SPOT_M
import com.lampp.nmaxconnect.feature.map.ui.place.isListing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// PER-PLACE CACHE (2026-09-23): reopening a place within a few hours costs Google nothing.
// Photos and the review feed keep 6 h; details 15 min, because popular times carry the live
// "busy right now". Process lifetime only, 80 places each, access order.
internal class PlaceCacheEntry<T>(val value: T, val at: Long)
internal fun <T> lru() = object : LinkedHashMap<String, PlaceCacheEntry<T>>(96, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PlaceCacheEntry<T>>?) = size > 80
}
internal fun <T> placeCacheGet(m: LinkedHashMap<String, PlaceCacheEntry<T>>, key: String, ttlMs: Long): T? = synchronized(m) {
    m[key]?.takeIf { System.currentTimeMillis() - it.at < ttlMs }?.value
}
internal fun <T> placeCachePut(m: LinkedHashMap<String, PlaceCacheEntry<T>>, key: String, v: T) = synchronized(m) {
    m[key] = PlaceCacheEntry(v, System.currentTimeMillis())
}

/** Wait before retry [n] of a one-request place load (calibration `placeRetryMs`, default
 *  2500, plus `placeRetryStepMs` (1000) per later try), jittered. Google answers a place's first
 *  request stripped and the repeat in full; how long it takes to warm is Google's to change. */
internal fun placeRetryWait(n: Int): Long = com.lampp.nmaxconnect.feature.map.core.util.Jitter.around((com.lampp.nmaxconnect.feature.map.ui.AppTune.value("placeRetryMs", 2500.0) + (n - 1) * com.lampp.nmaxconnect.feature.map.ui.AppTune.value("placeRetryStepMs", 1000.0)).toLong().coerceIn(0L, 20_000L))

/** How many tries a one-request place load gets before the page fallback (`placeTries`, 3). */
internal fun placeTries(): Int =
    com.lampp.nmaxconnect.feature.map.ui.AppTune.value("placeTries", 3.0).toInt().coerceIn(1, 5)

/** A remote kill switch in calibration `tuning` (1 = on, the compiled default; 0 = the old
 *  hidden-page path). The rollback lever for the one-request place loads. */
internal fun tuneOn(key: String, default: Boolean = true) = com.lampp.nmaxconnect.feature.map.ui.AppTune.on(key, default)

/**
 * Place selection, detail enrichment, kept-label relinking and offline viewed-place cache, split
 * out of [MapViewModel].
 */
internal class MapPlaceDetailsController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val dataSource: MapDataSource,
    private val savedStore: SavedPlaceStore,
    private val listStore: com.lampp.nmaxconnect.feature.map.core.data.PlaceListStore,
    private val addressStore: com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore,
    private val webPopularTimes: com.lampp.nmaxconnect.feature.map.web.WebPopularTimesFetcher,
    private val host: Host,
) {
    interface Host {
        fun shapeForRow(p: Place): com.lampp.nmaxconnect.feature.map.core.model.MapShape?
        fun openShape(shape: com.lampp.nmaxconnect.feature.map.core.model.MapShape, at: LatLng)
        fun isAddressPick(p: Place): Boolean
        fun consumeAssign(sp: SavedPlace): Boolean
        fun addStopDuringNav(p: Place)
        fun offerNavTapStop(p: Place)
        fun addStop(p: Place)
        fun setDirectionsDestination(p: Place)
        fun setDirectionsOrigin(p: Place)
        fun cancelSuggestAndRouteJobs()
        fun cancelRouteJob()
        fun withListNote(p: Place): Place
        fun othersAt(place: Place, candidates: List<Place>): List<Place>
        fun requestReviews(p: Place)
        fun fetchPhotos(p: Place)
        fun cancelReviews()
        fun rememberRecentPlace(sp: SavedPlace)
        fun refreshedOpenList(st: MapUiState, lists: List<com.lampp.nmaxconnect.feature.map.core.model.PlaceList>): List<Place>?
        fun offlineNow(): Boolean
        fun isOnline(): Boolean
        fun isTransitOrJunctionCategory(cat: String): Boolean
        fun isPlaceholder(cur: Place?, placeholder: Place): Boolean
        fun fromHere(p: Place): Place
        fun markClosedInAmbient(p: Place)
        fun rememberRecentlyViewed(p: Place)
        fun refreshAmbientForCurrentView()
    }

    private val detailsCache = lru<com.lampp.nmaxconnect.feature.map.core.model.PlaceDetails>()

    /** Saves the open place a few seconds after it stops changing: what was actually loaded for
     *  it and nothing more (no extra request is made so that there is something to store). */
    init {
        scope.launch {
            _state.map { Triple(it.selected, it.reviews, it.offline) }.distinctUntilChanged().collectLatest { (sel, reviews, off) ->
                if (sel == null || sel.featureId == null || off) return@collectLatest
                delay(4_000)
                withContext(Dispatchers.IO) {
                    val dir = placeCacheDir()
                    // A reopened place may not have its reviews or gallery loaded this time: keep the fuller copy.
                    val prev = com.lampp.nmaxconnect.feature.map.core.data.PlaceCache.load(dir, sel)
                    val place = if ((prev?.place?.photoUrls?.size ?: 0) > sel.photoUrls.size) sel.copy(photoUrls = prev!!.place.photoUrls) else sel
                    com.lampp.nmaxconnect.feature.map.core.data.PlaceCache.save(dir, place, reviews.ifEmpty { prev?.reviews.orEmpty() }.take(40))
                    com.lampp.nmaxconnect.feature.map.core.data.PlaceCache.trim(dir)
                }
            }
        }
    }

    fun selectPlace(p: Place) {
        // A custom map's planned route, picked from the list: its line's own sheet.
        if (p.id.startsWith(ROUTE_ROW_ID)) {
            host.shapeForRow(p)?.let { host.openShape(it, p.location); _state.update { s -> s.copy(center = p.location) } }
            return
        }
        // An address picked as Home or Work is a point, like one starred from its sheet: its
        // street is its name, and the label's line needs it in the address (issue 736).
        if (_state.value.assigningShortcut != null && host.consumeAssign(SavedPlace.of(p).copy(bare = host.isAddressPick(p)))) return
        // NAVIGATING: a pick from the in-nav search-along-route list becomes a stop on the
        // LIVE drive - the normal selection path below would null activeRoute/open sheets
        // that nav's bottom slot doesn't render. Google's in-nav pick does the same. ONLY
        // a results pick though: every map tap during a drive funnels here too (ambient
        // dots, resolved POIs), and a stray tap used to silently pin itself onto the route
        // (user 2026-07-14). With no results list open, a tap during nav does nothing.
        if (_state.value.navigating) {
            when {
                _state.value.results.isNotEmpty() -> host.addStopDuringNav(p)
                // Tap-to-stop (off by default): the first tap only OFFERS the place; the card's
                // button is the second tap that changes the drive.
                com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.navTapPlaces.value -> host.offerNavTapStop(p)
            }
            return
        }
        // Search-along-route pick: the tapped place becomes a STOP on the stashed trip (Google's
        // flow), not a new destination — tapping "Directions" on it used to silently replace the
        // whole trip. Restore the destination first so the panel reopens showing the real trip;
        // picking the destination itself just returns to the panel (a stop AT the destination is
        // nonsense).
        _state.value.alongRouteDest?.let { dest ->
            _state.update { it.copy(selected = dest, alongRouteDest = null) }
            if (p.id != dest.id && p.location != dest.location) host.addStop(p)
            else _state.update { it.copy(directionsOpen = true, results = emptyList(), query = "") }
            return
        }
        if (_state.value.pickingStop) { host.addStop(p); return }
        if (_state.value.pickingDest) { host.setDirectionsDestination(p); return }
        if (_state.value.pickingOrigin) { host.setDirectionsOrigin(p); return }
        host.cancelSuggestAndRouteJobs()
        _state.update {
            it.copy(
                selected = host.withListNote(p), center = p.location, centerZoom = p.areaZoom(), reviews = emptyList(), suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList(),
                placesHere = host.othersAt(p, it.results), loadingDetails = false, photosLoading = false,
                // Picking a NEW place while a route chooser is open closes it: the chooser
                // belonged to the previous destination and kept covering the fresh place
                // (the along-route / pick-origin / pick-stop flows early-return above).
                directionsOpen = false, routes = emptyList(), activeRoute = null,
                showSteps = false,
            )
        }
        host.requestReviews(p)
        host.fetchPhotos(p)
        // A star or a list entry kept from a map label before its listing was known looks the
        // listing up first; the details fetch follows with it, or without it on a miss.
        if (!(p.featureId == null && keptAwaiting(p.id, p.location) && relinkKept(p, detailsOnMiss = true))) fetchPlaceDetails(p)
        backfillOfflineAddress(p)
        host.rememberRecentPlace(SavedPlace.of(p))
        showViewedCopy(p)
    }

    /** Whether a star or a list entry kept from the map label [id] at [at] still has no listing. */
    private fun keptAwaiting(id: String, at: LatLng): Boolean {
        if (!com.lampp.nmaxconnect.feature.map.core.model.LabelPlace.isLabel(id)) return false
        val st = _state.value
        return st.saved.any { it.awaitsListing && com.lampp.nmaxconnect.feature.map.core.model.LabelPlace.same(it.id, it.location, id, at) } ||
            st.lists.any { l ->
                l.places.any {
                    it.awaitsListing && com.lampp.nmaxconnect.feature.map.core.model.LabelPlace.same(it.id, it.location, id, at)
                }
            }
    }

    /** [listing] goes onto the star and the list entries kept from the label [heldId] at [at]
     *  ([com.lampp.nmaxconnect.feature.map.core.data.linkSaved], [com.lampp.nmaxconnect.feature.map.core.data.linkListing]). The name kept for the
     *  place is not touched. */
    fun linkKept(heldId: String, at: LatLng, listing: Place) {
        if (!keptAwaiting(heldId, at)) return
        val starred = savedStore.link(heldId, at, listing)
        val lists = listStore.link(heldId, at, listing)
        _state.update {
            it.copy(
                saved = if (starred) savedStore.saved() else it.saved,
                lists = lists, results = if (lists !== it.lists) host.refreshedOpenList(it, lists) ?: it.results else it.results,
            )
        }
    }

    /**
     * Looks up the listing of an open place that was kept from a map label before its listing
     * was known: starred or put in a list while the tap was still resolving, or with no
     * connection ([com.lampp.nmaxconnect.feature.map.core.model.LabelPlace]). Without it such a place reopens as a name
     * on a point every time. A listing that agrees by name ([com.lampp.nmaxconnect.feature.map.core.data.keptLabelListing])
     * fills the sheet and is written back ([linkKept]); the kept id and name stay on the sheet,
     * so the star and the list marks hold. Nothing is asked offline, and the
     * lookup runs only when the place is opened. True when it started.
     */

    /**
     * What Google lists on a saved point, for the sheet's "Also at this location": the point's
     * address is searched and the listings within [SAVED_ENRICH_SAME_SPOT_M] of it kept. The point
     * itself stays the place that is open (discussion #681); a tap on a row opens the listing.
     */
    fun listingsAtPoint(p: Place) {
        if (host.offlineNow() || !host.isOnline()) return
        val query = p.address?.takeIf { it.isNotBlank() } ?: p.name
        if (query.isBlank()) return
        scope.launch {
            fun onSpot(hits: List<Place>) = hits.filter { c -> c.isListing() && c.location.distanceTo(p.location) <= SAVED_ENRICH_SAME_SPOT_M }.take(6)
            // The address search answers with the address itself more often than with the shop
            // on it, so the places around the spot are asked next.
            val searched = runCatching { dataSource.searchOnce(query, p.location) }.getOrDefault(emptyList())
            val around = if (onSpot(searched).isEmpty()) runCatching {
                dataSource.nearbyPlaces(p.location, 150.0)
            }.getOrDefault(emptyList()) else emptyList()
            val here = onSpot(searched).ifEmpty { onSpot(around) }
            fun nearest(l: List<Place>) = l.minOfOrNull { it.location.distanceTo(p.location) }?.toInt() ?: -1
            android.util.Log.i("MapTap", "saved point reopened: ${here.size} listings at the spot; search ${searched.size} hits (${searched.count { it.isListing() }} listings, nearest ${nearest(searched)} m), around ${around.size} (${around.count { it.isListing() }} listings, nearest ${nearest(around)} m)") // never a name
            if (here.isEmpty()) return@launch
            _state.update { s -> if (s.selected?.id == p.id) s.copy(placesHere = here) else s }
        }
    }

    fun relinkKept(p: Place, detailsOnMiss: Boolean): Boolean {
        if (host.offlineNow() || p.name.isBlank()) return false
        // "Look up tapped places on Google" off covers an open-data place opened from a list too.
        if (p.id.startsWith(com.lampp.nmaxconnect.feature.map.core.model.LabelPlace.OPEN) && !com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.lookupTappedPlaces.value) return false
        scope.launch {
            val hit = runCatching {
                // A stop or a junction is never the listing of a business label (see onPoiTap).
                val listings = dataSource.searchOnce(p.name, p.location).filter { c ->
                    c.isListing() && c.category?.let { host.isTransitOrJunctionCategory(it) } != true
                }
                com.lampp.nmaxconnect.feature.map.core.data.keptLabelListing(p.name, p.location, p.address, listings)
            }.getOrNull()
            android.util.Log.i("MapTap", "kept label reopened: " + if (hit != null) "listing found" else "no listing agreed") // never the name
            if (hit == null) {
                if (detailsOnMiss && host.isPlaceholder(_state.value.selected, p)) fetchPlaceDetails(p)
                return@launch
            }
            linkKept(p.id, p.location, hit)
            if (!host.isPlaceholder(_state.value.selected, p)) return@launch
            val shown = host.withListNote(host.fromHere(hit.copy(id = p.id, name = p.name)))
            _state.update { if (host.isPlaceholder(it.selected, p)) it.copy(selected = shown) else it }
            host.requestReviews(shown)
            host.fetchPhotos(shown)
            fetchPlaceDetails(shown)
        }
        return true
    }

    /** Offline, a POI that OSM never tagged with an address (most US chains) shows a bare place sheet —
     *  no online detail fetch can fill it. Reverse-geocode its location against the on-device address
     *  index (nearest mapped house, else nearest street) so it still shows an address. Only when offline,
     *  only when the place lacks one, and only if it's still the selected place when the lookup returns. */
    private fun backfillOfflineAddress(p: Place) {
        // Fire when there's no real street line, not only when address is fully blank: OSM often tags a POI
        // with just `addr:state`/`addr:city` (a chain came back as bare state initials), which is useless. Treat an
        // address with no digit (no house number) as "needs a street".
        // A street line with no city, state or ZIP gets those from the places around it too.
        val hasStreet = !p.address.isNullOrBlank() && p.address!!.any { it.isDigit() }
        if (host.isOnline() || (hasStreet && !com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore.needsLocality(p.address!!))) return
        scope.launch {
            val addr = withContext(Dispatchers.IO) {
                val street = if (hasStreet) p.address else runCatching { addressStore.reverseGeocode(p.location) }.getOrNull()
                runCatching { addressStore.completeAddress(street, p.location) }.getOrNull() ?: street
            } ?: return@launch
            if (addr == p.address) return@launch
            _state.update { st ->
                val sel = st.selected
                if (sel?.id == p.id && sel.address == p.address) st.copy(selected = sel.copy(address = addr)) else st
            }
        }
    }

    /** Open a "People also search for" card: build a minimal Place from it and select it —
     *  reviews / photos / the full detail re-fetch then fill the rest in (we have its
     *  feature id + location, so the same enrichment that backfills any place applies). */
    fun openSimilar(s: com.lampp.nmaxconnect.feature.map.core.model.SimilarPlace) {
        selectPlace(
            Place(
                id = "g:" + s.name.hashCode() + ":" + (s.location.lat * 1e4).toInt(),
                name = s.name,
                location = s.location,
                rating = s.rating,
                featureId = s.featureId,
            ),
        )
    }

    /** Pull the rich details the keyless/list search trims — popular times, the
     *  editorial one-liner, and the owner's "From the owner" blurb — via a hidden
     *  WebView (the keyless OkHttp search is bot-degraded and strips them; a real
     *  browser engine isn't — see [WebPopularTimesFetcher]). Best-effort, applied
     *  only to fields we don't already have and only if it's still selected. */
    fun fetchPlaceDetails(p: Place) {
        if (p.name.isBlank() || host.offlineNow()) return
        // Fetch unless the place already looks complete. Beyond the three rich fields, a
        // missing review count / full weekly hours / address means this is a sparse summary
        // node (a suite/multi-tenant address snap) worth enriching from the focused re-fetch.
        // 2026-09-23: the editorial blurb and owner description used to be required too, and most
        // businesses have no owner description, so this hidden page loaded on nearly every tap.
        // The search reply already carries both when Google has them.
        val complete = p.popularTimes != null && p.reviewCount != null && !p.address.isNullOrBlank() && p.hours.size >= 2
        if (complete) return
        _state.update { if (it.selected?.id == p.id) it.copy(loadingDetails = true) else it }
        scope.launch {
            // The details page is a search for "name address" run inside a warmed Google page. Sent
            // plainly the SAME search answers in full too, just not the first time: Google answers a
            // place's first request stripped (no review count, no popular times, one hours line) and
            // the same request seconds later complete (4a, 2026-09-23: 45 KB stripped, then 93 KB
            // with popular times, count and 7 hours lines, through OkHttp and Cronet alike). So: one
            // plain request, one retry if the reply is the stripped kind, and the page only when
            // both come back stripped. A complete reply without popular times means the place has
            // none; the page would not find any either.
            val missing = listOfNotNull(
                "popularTimes".takeIf { p.popularTimes == null }, "reviewCount".takeIf { p.reviewCount == null },
                "address".takeIf { p.address.isNullOrBlank() }, "hours".takeIf { p.hours.size < 2 },
            )
            suspend fun focusedSearch() = runCatching { dataSource.placeDetails(p) }.getOrNull()

            // A reply can carry the count and still lack popular times the place has (seen on the 4a),
            // so retry whenever popular times are missing; after the retry a reply with a count is
            // taken as "this place has none".
            fun complete(f: com.lampp.nmaxconnect.feature.map.core.model.PlaceDetails?) = f != null && (f.popularTimes != null || f.reviewCount != null)
            val fidKey = p.featureId
            val cachedDetails = fidKey?.let { placeCacheGet(detailsCache, it, DETAILS_CACHE_MS) }
            // Each reply is shown as it lands; only popular times wait on the retries.
            var focused = if (cachedDetails == null && tuneOn("nativeDetails")) focusedSearch()?.also { mergeDetails(p, it) } else null
            if (placeTries() >= 2 && cachedDetails == null && tuneOn("nativeDetails") && focused?.popularTimes == null) {
                delay(placeRetryWait(1))
                if (_state.value.selected?.id != p.id) return@launch
                focused = focusedSearch()?.also { mergeDetails(p, it) } ?: focused
            }
            if (placeTries() >= 3 && cachedDetails == null && tuneOn("nativeDetails") && focused?.popularTimes == null) { // third and last
                delay(placeRetryWait(2))
                if (_state.value.selected?.id != p.id) return@launch
                focused = focusedSearch()?.also { mergeDetails(p, it) } ?: focused
            }
            val native = focused?.takeIf { complete(it) }
            android.util.Log.i("MapPlaceLoad", "details: missing $missing; ${when { cachedDetails != null -> "cache"; native != null -> "plain search${if (native.popularTimes == null) " (no popular times at this place)" else ""}"; else -> "details page" }}")
            // The details PAGE is a hidden WebView: its boot alone held the main thread 757 ms on a
            // 4a right after Start (a drive started from the sheet, Perfetto 2026-09-28). Not while
            // navigating; the sheet is behind the drive by then. Not with the route chooser up
            // either: the sheet is behind that too, a drive is the likely next tap, and the page
            // goes on working for some 20 s after its answer (two bursts of two to three cores'
            // worth on a 4a, which landed in the first seconds of a drive started promptly).
            val pageWanted = _state.value.let { !it.navigating && !it.directionsOpen }
            val d = cachedDetails ?: (native ?: (if (!pageWanted) null else runCatching { webPopularTimes.fetch(p) }.getOrNull()))
                ?.also { if (fidKey != null) placeCachePut(detailsCache, fidKey, it) }
            if (d != null) mergeDetails(p, d)
            _state.update { st -> if (st.selected?.id != p.id) st else st.copy(loadingDetails = false) }
        }
    }

    /** Fill what the selected place is missing from [d]; the fuller hours list wins. */
    private fun mergeDetails(p: Place, d: com.lampp.nmaxconnect.feature.map.core.model.PlaceDetails) {
        _state.update { st ->
            val sel = st.selected
            if (sel?.id != p.id) st else st.copy(
                selected = sel.copy(
                    popularTimes = sel.popularTimes ?: d.popularTimes,
                    editorialSummary = sel.editorialSummary ?: d.editorialSummary,
                    ownerDescription = sel.ownerDescription ?: d.ownerDescription,
                    // Backfill only what the summary left blank; take the fuller hours list.
                    rating = sel.rating ?: d.rating,
                    reviewCount = sel.reviewCount ?: d.reviewCount,
                    hours = if (d.hours.size > sel.hours.size) d.hours else sel.hours,
                    address = sel.address?.ifBlank { null } ?: d.address,
                    phone = sel.phone ?: d.phone,
                    website = sel.website ?: d.website,
                    statusText = sel.statusText ?: d.statusText,
                    openNow = sel.openNow ?: d.openNow,
                    priceText = sel.priceText ?: d.priceText,
                    priceLevel = sel.priceLevel ?: d.priceLevel,
                    about = sel.about.ifEmpty { d.about },
                    featuredReview = sel.featuredReview ?: d.featuredReview,
                    updates = sel.updates.ifEmpty { d.updates },
                    // The pano and its heading travel together, so the yaw is never another view's.
                    svPanoId = sel.svPanoId ?: d.svPanoId,
                    svYawDeg = if (sel.svPanoId != null) sel.svYawDeg else d.svYawDeg,
                ),
            )
        }
        // A star put on this very sheet (same id, same name) before its details loaded was kept
        // as a point. The sheet is a listing now, so the mark comes off and it reopens as one.
        // Only a sheet with a feature id: a saved point reopened is a stub without one, and must
        // stay a point whatever lands on it.
        val open = _state.value.selected ?: return
        if (open.id != p.id || open.featureId.isNullOrBlank() || !open.isListing() || _state.value.saved.none { it.isStarOf(open) }) return
        if (savedStore.setBare(open.id, false)) _state.update { it.copy(saved = savedStore.saved()) }
    }

    fun clearSelection() {
        host.cancelReviews() // free the scrape WebView/mutex — nothing is reading its result now
        host.cancelRouteJob() // a directions fetch in flight must not resurrect routes after we clear them
        // Remember what the user just had open: the close-triggered ambient repaint re-cuts the
        // pool to the zoom-tiered cap, and a modest place could lose its slot to ranking jitter -
        // the icon you were JUST looking at vanished on back-out (user 2026-07-17). The pin below
        // (withRecentlyViewed) force-keeps it in the next paints. A place the LIVE details fetch
        // found permanently closed gets the opposite treatment: never pinned (the pin bypasses
        // keepAmbientForView's closed filter), and the verdict is written back into the ambient
        // store so its cached dot stops painting from now on - cache renders, network verifies.
        _state.value.selected?.let {
            if (it.permanentlyClosed) {
                host.markClosedInAmbient(it)
            } else {
                host.rememberRecentlyViewed(it)
            }
        }
        _state.update {
            it.copy(
                selected = null, placesHere = emptyList(), reviews = emptyList(), reviewsLoading = false, reviewsFound = 0, loadingDetails = false,
                routes = emptyList(), activeRoute = null, directionsOpen = false,
                showSteps = false, previewStepIndex = null,
                directionsWaypoints = emptyList(), pickingStop = false,
            )
        }
        // Opening a place pans the camera to center it, so the ambient POIs (loaded for the previous
        // center) can be off-screen once we're back on the bare map. Closing no longer moves the camera
        // (that was the "camera spazz"), so nothing fires a camera-idle to reload them. Do it here.
        host.refreshAmbientForCurrentView()
    }

    // ---- Viewed places, kept for offline (PlaceCache; the storage and the setting are from PR #658) ----
    fun placeCacheDir(): java.io.File = java.io.File(appContext.filesDir, "placecache")

    /** Viewed places go: they say where the owner has been looking. */
    fun clearViewedPlaces() {
        scope.launch(Dispatchers.IO) {
            com.lampp.nmaxconnect.feature.map.core.data.PlaceCache.clear(placeCacheDir())
        }
    }

    /** No network: fill the open sheet from the copy saved when the place was last seen online.
     *  The open-or-closed line is left out, so the sheet works it out from the hours for now. */
    fun showViewedCopy(p: Place) {
        if (!host.offlineNow()) return
        scope.launch {
            val rec = withContext(Dispatchers.IO) { com.lampp.nmaxconnect.feature.map.core.data.PlaceCache.load(placeCacheDir(), p) } ?: return@launch
            _state.update { st ->
                val cur = st.selected
                if (cur?.id != p.id) st else st.copy(
                    selected = rec.place.copy(
                        id = cur.id, location = cur.location, savedNote = cur.savedNote ?: rec.place.savedNote,
                        statusText = null, openNow = null,
                    ),
                    reviews = st.reviews.ifEmpty { rec.reviews },
                )
            }
        }
    }
}
