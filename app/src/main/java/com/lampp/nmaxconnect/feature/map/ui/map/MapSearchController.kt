package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.data.CalibrationNeededException
import com.lampp.nmaxconnect.feature.map.core.data.MapDataSource
import com.lampp.nmaxconnect.feature.map.core.data.MapLink
import com.lampp.nmaxconnect.feature.map.core.data.MapLinkParser
import com.lampp.nmaxconnect.feature.map.core.data.OfflinePoiStore
import com.lampp.nmaxconnect.feature.map.core.data.RecentPlaceStore
import com.lampp.nmaxconnect.feature.map.core.data.RecentSearchStore
import com.lampp.nmaxconnect.feature.map.core.data.RouteCorridor
import com.lampp.nmaxconnect.feature.map.core.data.SavedPlaceStore
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.SavedPlace
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.core.voice.VoiceGuide
import com.lampp.nmaxconnect.feature.map.ui.formatDuration
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.OFFLINE_ADDR_FILL
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.OFFLINE_AT_ADDR_M
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.SUGGEST_NEAR_M
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Search, autocomplete suggestions, local history matching, query intents, offline search,
 * pagination ("More results" / "Search this area" / "Open now"), and along-route search,
 * split out of [MapViewModel].
 */
internal class MapSearchController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val dataSource: MapDataSource,
    private val voice: VoiceGuide,
    private val recentStore: RecentSearchStore,
    private val recentPlaceStore: RecentPlaceStore,
    private val savedStore: SavedPlaceStore,
    private val listStore: com.lampp.nmaxconnect.feature.map.core.data.PlaceListStore,
    private val offlinePoiStore: OfflinePoiStore,
    private val addressStore: com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore,
    private val placesStore: com.lampp.nmaxconnect.feature.map.offline.PlacesTileStore,
    private val diag: com.lampp.nmaxconnect.feature.map.core.diag.DiagLog,
    private val http: okhttp3.OkHttpClient,
    private val host: Host,
) {
    interface Host {
        val mapCenter: LatLng?
        val viewport: DoubleArray?
        fun plausibleBias(l: LatLng?): LatLng?
        fun selectSaved(sp: SavedPlace)
        fun selectPlace(p: Place)
        fun routeToSelected()
        fun setDirectionsOrigin(p: Place)
        fun showStatus(msg: String, voiceAction: Boolean = false)
        fun offlineNow(): Boolean
        fun isOnline(): Boolean
        fun cancelOfflineLatch()
        fun isConnectivityError(e: Throwable?): Boolean
        fun openDeepLink(link: MapLink)
        fun onMapLongPress(location: LatLng)
    }

    var suggestJob: Job? = null

    // Single-flight the search so a slow earlier query can't land AFTER (and overwrite) a newer query's
    // results. Shared by runSearch + searchAlongRoute so a plain and an along-route search cancel each
    // other (audit 2026-07-06). Both cancel it and rethrow CancellationException before their generic catch,
    // else the canceled coroutine would run the offline-fallback/error state update.
    var searchJob: Job? = null

    /** As the user types, fetch live place suggestions (debounced) so the search
     *  page shows real matches — name + address — to tap, like Google's
     *  autocomplete. Google's own autocomplete (`dataSource.suggest`) answers
     *  first; only when it fails or comes back empty does the older race run
     *  (the calibrated search endpoint plus Photon and the local address pack).
     *  Best-effort, and a stale response is dropped if the query moved on. */
    fun onQueryChange(q: String) {
        _state.update { it.copy(query = q) }
        suggestJob?.cancel()
        val term = q.trim()
        if (term.length < 2) {
            _state.update { it.copy(suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList()) }
            return
        }
        // Match the user's OWN history + lists FIRST, synchronous, no network, so these land
        // instantly (and are the only thing that shows offline). Independent of the debounced
        // Google fetch below, which appends behind them.
        _state.update { it.copy(localSuggestions = localMatches(term)) }
        suggestJob = scope.launch {
            delay(320) // only fire once typing pauses
            val near = host.plausibleBias(host.mapCenter) ?: host.plausibleBias(_state.value.myLocation) // suggestions near the viewport, like search
            val vp0 = host.viewport
            val spanM0 = vp0?.let { LatLng(it[0], it[1]).distanceTo(LatLng(it[2], it[1])) }
            // ADDRESS queries ("123 main st") get a parallel Photon (OSM) lookup: it honors the
            // location bias properly, which is where Google's keyless suggest falls down. The two
            // fetches race concurrently; Photon's nearby addresses lead, Google's places follow.
            val photonDeferred: kotlinx.coroutines.Deferred<List<Place>>? = if (com.lampp.nmaxconnect.feature.map.core.data.PhotonGeocoder.looksLikeAddress(term)) {
                async(Dispatchers.IO) {
                    runCatching {
                        com.lampp.nmaxconnect.feature.map.core.data.PhotonGeocoder.suggest(
                            http, term, near, com.lampp.nmaxconnect.feature.map.ui.AppLocale.effective().language,
                        )
                    }.getOrDefault(emptyList())
                }
            } else null
            // The ON-DEVICE address geocoder joins the race too (user 2026-07-15: local house
            // numbers Photon can't fuzzy-match - numbered streets with directional suffixes -
            // resolve fine from the downloaded pack's exact/interpolate/street-fallback layers).
            // It was online-gated to the Google-failed path before, so a wrong-but-nonempty
            // Google result set blocked it entirely.
            val localDeferred: kotlinx.coroutines.Deferred<List<Place>>? = if (com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore.looksLikeAddress(term)) {
                async(Dispatchers.IO) {
                    runCatching { addressStore.geocode(term, near, limit = 3) }.getOrDefault(emptyList())
                }
            } else null
            // Google's OWN autocomplete leads (2026-09-22): it honors the location bias for a
            // partial address, which the search endpoint below never did. A bare five-digit house
            // number answered with a same-looking ZIP code in another state and "459 Ralston"
            // typed far from San Francisco found nothing, while the Google app lists the houses
            // with that number on the nearby streets and the San Francisco street with its city. When it answers,
            // its rows are the suggestions (the local pack's exact hits still lead, deduped by
            // house number) and the Photon + search-endpoint race below is skipped; when it
            // fails or is off (offline), the old pipeline runs unchanged.
            val suggestSpan = if (com.lampp.nmaxconnect.feature.map.core.util.AddressQuery.parse(term) != null) maxOf(spanM0 ?: 0.0, ADDRESS_SEARCH_SPAN_M) else spanM0
            val auto = runCatching { dataSource.suggest(term, near, suggestSpan) }.getOrNull()
            if (auto != null && (auto.places.isNotEmpty() || auto.queries.isNotEmpty())) {
                val localAddrs = localDeferred?.await().orEmpty()
                photonDeferred?.cancel()
                if (_state.value.query.trim() == term) {
                    val houseNo = Regex("""^\s*(\d+)""").find(term)?.groupValues?.get(1)
                    // A house number alone (issue #746): the keyless autocomplete mixes the same
                    // number on streets abroad into its rows (two of four from a view over Paris),
                    // so the rows near the view are kept when there are any.
                    val autoPlaces = if (term.trim().all { it.isDigit() } && near != null) {
                        auto.places.filter { it.location.distanceTo(near) <= SUGGEST_NEAR_M }.ifEmpty { auto.places }
                    } else auto.places
                    fun coveredByGoogle(p: Place) = houseNo != null && autoPlaces.any { g ->
                        g.location.distanceTo(p.location) < 120.0 &&
                            (g.name.contains(houseNo) || g.address?.contains(houseNo) == true)
                    }
                    val addrLead = localAddrs
                        .filter { p -> near == null || p.location.distanceTo(near) <= SUGGEST_NEAR_M }
                        .filter { p -> !coveredByGoogle(p) }
                    val localPlaces = _state.value.localSuggestions.mapNotNull { it.place }
                    val localNameLoc = localPlaces.map { nameLocKey(it) }.toHashSet()
                    val localFids = localPlaces.mapNotNull { it.featureId }.toHashSet()
                    // Looking far away and nothing here starts with the typed name: the place you
                    // mean is probably near you (user 2026-09-22), so its rows lead.
                    val home = homeSuggestions(term, near, autoPlaces)
                    val deduped = (addrLead + home + autoPlaces.filterNot { a -> home.any { h -> h.featureId != null && h.featureId == a.featureId } }).filterNot {
                        nameLocKey(it) in localNameLoc || (it.featureId != null && it.featureId in localFids)
                    }
                    _state.update { it.copy(suggestions = deduped.take(8), querySuggestions = auto.queries.take(3)) }
                }
                return@launch
            }
            val res = runCatching { dataSource.search(term, near, spanM0, rankFrom = rankBias(near)).places }.getOrDefault(emptyList())
            val photon = photonDeferred?.await().orEmpty()
            val localAddrs = localDeferred?.await().orEmpty()
            if (_state.value.query.trim() == term) { // ignore if the query changed meanwhile
                // Google gets the viewport bias, but keyless ranking for a PARTIAL address is
                // weak - "123 main st" happily led with matches states away while the one in
                // town sat below (user report). Bucket by metro distance (stable sort: within
                // each bucket Google's own relevance order is preserved) so nearby matches
                // surface first and a famous far match still shows, just lower.
                // ...but never demote Google's TOP suggestion or an exact name match: for a
                // plain entity query ("fresno") the #1 result IS the entity - the city itself -
                // and bucketing it under every nearby Fresno-named business pushed it off the
                // list entirely (user report 2026-07-13). Addresses are unaffected: Photon still
                // leads those, so a famous far "123 Main Street" at #1 sits below the local hits.
                val ranked = if (near == null) res else res.withIndex().sortedBy { (i, p) ->
                    val entity = i == 0 || p.name.equals(term, ignoreCase = true)
                    if (entity || p.location.distanceTo(near) <= SUGGEST_NEAR_M) 0 else 1
                }.map { it.value }
                // Address hits lead: the local pack's geocode first (exact house-number layers),
                // then Photon's nearby OSM hits, then Google. Drop far strays (a metro away isn't
                // what a partial address means). The old "Google within 120 m covers it" dedupe
                // was the reported vanishing act - on a commercial road SOME business always sits
                // within a block of the house, and the ADDRESS suggestion got eaten by it. Only a
                // Google entry that carries the same HOUSE NUMBER actually covers an address hit.
                val houseNo = Regex("""^\s*(\d+)""").find(term)?.groupValues?.get(1)
                fun coveredByGoogle(p: Place) = houseNo != null && ranked.any { g ->
                    g.location.distanceTo(p.location) < 120.0 &&
                        (g.name.contains(houseNo) || g.address?.contains(houseNo) == true)
                }
                val addrLead = (localAddrs + photon)
                    .filter { p -> near == null || p.location.distanceTo(near) <= SUGGEST_NEAR_M }
                    .filter { p -> !coveredByGoogle(p) }
                    .distinctBy { "${(it.location.lat * 2e4).toInt()},${(it.location.lng * 2e4).toInt()}" }
                // Drop any network suggestion the user's OWN data already surfaced above, so a
                // saved/recent place doesn't appear twice. Match on BOTH keys: recents/saved
                // usually lack a feature id (they're SavedPlace-backed), so a feature-id-only
                // compare misses them - name + coarse location catches those.
                val localPlaces = _state.value.localSuggestions.mapNotNull { it.place }
                val localNameLoc = localPlaces.map { nameLocKey(it) }.toHashSet()
                val localFids = localPlaces.mapNotNull { it.featureId }.toHashSet()
                val deduped = (addrLead + ranked).filterNot {
                    nameLocKey(it) in localNameLoc || (it.featureId != null && it.featureId in localFids)
                }
                _state.update { it.copy(suggestions = deduped.take(8), querySuggestions = emptyList()) }
            }
        }
    }

    /** The search box takes this text without searching: the arrow on a suggestion row (Google's
     *  "put it in the box" arrow), so a long address or a name can be finished by hand. */
    fun fillQuery(text: String) {
        onQueryChange(text)
        _state.update { it.copy(queryEdits = it.queryEdits + 1) }
    }

    private fun placeKey(p: Place): String =
        p.featureId ?: nameLocKey(p)

    /** Feature-id-independent identity: lowercased name + ~5 m rounded location. The dedup key
     *  that works for SavedPlace-backed local suggestions, which carry no feature id. */
    private fun nameLocKey(p: Place): String =
        "${p.name.lowercase()}|${(p.location.lat * 2e4).toInt()},${(p.location.lng * 2e4).toInt()}"

    /** Substring-match the typed [term] against the user's recents (searches + viewed places) and
     *  saved lists (issue #180): no network, so it's instant and works offline. Recent SEARCHES
     *  lead (that's what "search your history" most means), then places, deduped and capped so the
     *  network suggestions still get room below. */
    internal fun localMatches(term: String): List<LocalSuggestion> {
        val t = term.lowercase()
        val out = ArrayList<LocalSuggestion>()

        // Recent SEARCHES containing the term (skip an exact echo of what's being typed).
        recentStore.recent().asSequence()
            .filter { it.query.lowercase().contains(t) && !it.query.equals(term, ignoreCase = true) }
            .take(3)
            .forEach { out.add(LocalSuggestion(LocalSuggestion.Kind.RECENT_QUERY, it.query, null, query = it.query, removable = true)) }

        // Places from the user's own data, deduped across sources by stable key.
        val seen = HashSet<String>()
        fun addPlace(kind: LocalSuggestion.Kind, p: Place, removable: Boolean) {
            if (!p.name.lowercase().contains(t) && p.address?.lowercase()?.contains(t) != true) return
            if (!seen.add(placeKey(p))) return
            out.add(LocalSuggestion(kind, p.name, p.address, place = p, removable = removable))
        }
        // Recently-VIEWED places (history) first, then saved-list places, then the saved shortlist.
        _state.value.recentPlaces.forEach { addPlace(LocalSuggestion.Kind.RECENT_PLACE, it.place.toPlace(), removable = true) }
        listStore.lists().flatMap { it.places }.forEach { addPlace(LocalSuggestion.Kind.SAVED_PLACE, it.toPlace(), removable = false) }
        savedStore.saved().forEach { addPlace(LocalSuggestion.Kind.SAVED_PLACE, it.toPlace(), removable = false) }

        return out.take(6)
    }

    /** Open (place-backed) or re-run (recent query) a local suggestion tapped in the search page. */
    fun pickLocalSuggestion(s: LocalSuggestion) {
        when {
            // A history or saved row opens the way the Recents list opens it. Sent through
            // selectPlace, the stored stub (a name and a point) went straight to the details
            // fetch, which searches "name address" and merges what it finds: a contact's address
            // came up with the description of the supermarket beside it, and the reopened row
            // was written back to history without its contact mark.
            s.kind == LocalSuggestion.Kind.RECENT_PLACE && s.place != null ->
                host.selectSaved(_state.value.recentPlaces.firstOrNull { it.place.id == s.place.id }?.place ?: SavedPlace.of(s.place))
            s.kind == LocalSuggestion.Kind.SAVED_PLACE && s.place != null && savedStore.saved().any { it.id == s.place.id } ->
                host.selectSaved(savedStore.saved().first { it.id == s.place.id })
            s.place != null -> host.selectPlace(s.place)
            s.query != null -> searchRecent(s.query)
        }
    }

    /** Drop a local suggestion from history via its X (recent search or recently-viewed place);
     *  saved-list rows aren't removable here. Refreshes the live local matches for the current query. */
    fun removeLocalSuggestion(s: LocalSuggestion) {
        when (s.kind) {
            LocalSuggestion.Kind.RECENT_QUERY -> s.query?.let { recentStore.remove(it) }
            LocalSuggestion.Kind.RECENT_PLACE -> s.place?.let { recentPlaceStore.remove(it.id) }
            LocalSuggestion.Kind.SAVED_PLACE -> return
        }
        val term = _state.value.query.trim()
        _state.update {
            it.copy(
                recents = recentStore.recent(),
                recentPlaces = recentPlaceStore.recent(),
                localSuggestions = if (term.length >= 2) localMatches(term) else emptyList(),
            )
        }
    }

    /** The X in the search bar: wipe the query, results and selection. Closing an ALONG-ROUTE
     *  browse instead returns to the trip it belongs to (restore the destination + panel) —
     *  the user was hunting for a stop, not abandoning the drive. */
    fun clearSearch() {
        openDirectionsOnResult = false
        suggestJob?.cancel()
        val backToTrip = _state.value.alongRouteDest
        if (backToTrip != null) {
            _state.update {
                it.copy(
                    query = "", results = emptyList(), suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList(),
                    selected = backToTrip, alongRouteDest = null, directionsOpen = true,
                    resultsCollapsed = false, showSearchThisArea = false,
                )
            }
            return
        }
        _state.update {
            it.copy(
                query = "", results = emptyList(), suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList(), selected = null,
                resultsCollapsed = false, showSearchThisArea = false, openListId = null, pendingImport = null,
            )
        }
    }

    /** Hide the results list (swipe-up / back) to browse the map; pins stay. */
    fun collapseResults() = _state.update { it.copy(resultsCollapsed = true) }

    fun expandResults() = _state.update { it.copy(resultsCollapsed = false) }

    fun searchRecent(q: String) {
        onQueryChange(q)
        search()
    }

    // Bias to what the user is LOOKING at (the panned viewport), Google-style — so searching after
    // panning to another area returns results THERE, not back at your GPS location. Falls back to GPS
    // before the map has settled a center.
    fun search() {
        val q = _state.value.query.trim()
        val near = host.plausibleBias(host.mapCenter) ?: host.plausibleBias(_state.value.myLocation)
        if (handleQueryIntent(q, near)) return
        runSearch(q, near)
    }

    // ---- Query intents (discussion #365, 2026-09-13) ------------------------------------------
    // Typed or spoken, "take me home", "Davis to San Francisco", "nearest pharmacy" and "what is
    // my ETA" are ACTIONS, not search strings. `QueryIntents` (:core, per app language, English as
    // the fallback) reads the shape; anything it does not recognize runs as a plain search, so a
    // business called "Home Depot" still searches. Rule-based and on-device: no server, no model.

    /** One-shot: the next search result set opens the route chooser on its top hit. */
    @Volatile var openDirectionsOnResult = false

    /** True when [q] was an intent and has been acted on; false = run it as a search. */
    private fun handleQueryIntent(q: String, near: LatLng?): Boolean {
        val lang = com.lampp.nmaxconnect.feature.map.ui.AppLocale.effective().language
        val intent = com.lampp.nmaxconnect.feature.map.core.search.QueryIntents.parse(q, lang) ?: return false
        diag.record("search", "intent ${intent::class.simpleName} for \"$q\" ($lang)")
        when (intent) {
            is com.lampp.nmaxconnect.feature.map.core.search.QueryIntent.Home -> {
                val home = _state.value.home ?: run { host.showStatus(appContext.getString(R.string.intent_home_unset)); return true }
                _state.update { it.copy(query = q, suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList()) }
                // A BARE place under the shortcut's own name: selectSaved enriches by searching
                // the address, which dresses Home as the business at that address (the same
                // trap the contact pick had, issue #342).
                host.selectPlace(Place(id = home.id, name = appContext.getString(R.string.shortcut_home), location = home.location, address = home.address)); host.routeToSelected()
            }
            is com.lampp.nmaxconnect.feature.map.core.search.QueryIntent.Work -> {
                val work = _state.value.work ?: run { host.showStatus(appContext.getString(R.string.intent_work_unset)); return true }
                _state.update { it.copy(query = q, suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList()) }
                host.selectPlace(Place(id = work.id, name = appContext.getString(R.string.shortcut_work), location = work.location, address = work.address)); host.routeToSelected()
            }
            is com.lampp.nmaxconnect.feature.map.core.search.QueryIntent.NavigateTo -> {
                openDirectionsOnResult = true
                _state.update { it.copy(query = intent.query) }
                runSearch(intent.query, near)
            }
            is com.lampp.nmaxconnect.feature.map.core.search.QueryIntent.Search -> {
                _state.update { it.copy(query = intent.query) }
                runSearch(intent.query, near)
            }
            is com.lampp.nmaxconnect.feature.map.core.search.QueryIntent.Route -> routeBetween(intent.from, intent.to, near)
            is com.lampp.nmaxconnect.feature.map.core.search.QueryIntent.Eta -> {
                val s = _state.value
                if (s.navigating && s.nav.remainingDuration > 0.0) {
                    val msg = appContext.getString(R.string.intent_eta_reply, formatDuration(s.nav.remainingDuration))
                    host.showStatus(msg)
                    voice.speak(msg, interrupt = true)
                } else host.showStatus(appContext.getString(R.string.intent_eta_not_navigating))
            }
        }
        return true
    }

    /** "A to B": the destination becomes the selected place with the chooser open, then the
     *  origin is geocoded and set as a custom From (which re-routes). Best-effort; a miss on
     *  either end says so instead of silently routing from the wrong place. */
    private fun routeBetween(from: String, to: String, near: LatLng?) {
        _state.update {
            it.copy(query = "$from → $to", searching = true, suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList())
        }
        scope.launch {
            val bias = rankBias(near)
            // GUARD: a name that merely contains "to" ("Road to Hana", "Flights to Denver") is a
            // place, not a trip. If the whole phrase matches a real listing by name, show the
            // plain results instead of routing between its halves.
            val whole = runCatching { dataSource.search("$from to $to", near, rankFrom = bias).places }.getOrDefault(emptyList())
            if (whole.any { it.name.contains("$from to $to", ignoreCase = true) }) {
                _state.update { it.copy(query = "$from to $to", results = whole, searching = false, resultsCollapsed = false, selected = null) }
                return@launch
            }
            // A route ENDPOINT is usually a town or an address, not the nearest business whose
            // name contains the word (on-device test: "Davis" picked "Davis Built Homes" next to
            // the phone). Prefer an exact name match, then a result with no rating (a locality or
            // an address), then whatever ranked first.
            // ...and among equally exact matches, the NEAREST to the other end of the trip. A
            // province and its capital share a name ("Montréal à Québec" drove to the label point
            // of the province, hundreds of km past the city, discussion #365), and the label point
            // of a region is not a place anyone drives to.
            fun endpoint(q: String, places: List<Place>, anchor: LatLng?): Place? {
                val exact = places.filter { it.name.equals(q, ignoreCase = true) }
                if (exact.isNotEmpty()) {
                    return if (anchor == null) exact.first() else exact.minByOrNull { anchor.distanceTo(it.location) }
                }
                return places.firstOrNull { it.rating == null && it.category == null } ?: places.firstOrNull()
            }
            // The ORIGIN is resolved first so it can anchor the destination: with the start known,
            // Google ranks the destination around it too, which is what a person means by "A to B".
            val origin = runCatching { endpoint(from, dataSource.search(from, near, rankFrom = bias).places, bias ?: near) }.getOrNull()
            val destNear = origin?.location ?: near
            val dest = runCatching {
                endpoint(to, dataSource.search(to, destNear, rankFrom = origin?.location ?: bias).places, origin?.location)
            }.getOrNull()
            if (dest == null) {
                _state.update { it.copy(searching = false) }; host.showStatus(appContext.getString(R.string.intent_place_not_found, to)); return@launch
            }
            _state.update { it.copy(searching = false) }
            host.selectPlace(dest)
            host.routeToSelected()
            if (origin != null) host.setDirectionsOrigin(origin)
            else host.showStatus(appContext.getString(R.string.intent_place_not_found, from))
        }
    }

    /** Rank results from the USER when they are searching where they are (within ~50 km of the
     *  viewport), else from the viewport center. Fixes the "results ordered around some weird
     *  point" feel: the viewport stays the SEARCH AREA, but the order and the shown distances
     *  no longer reshuffle around wherever the screen happens to be centered. */
    private fun rankBias(near: LatLng?): LatLng? {
        val me = host.plausibleBias(_state.value.myLocation) ?: return null
        return me.takeIf { near == null || it.distanceTo(near) < 50_000.0 }
    }

    /** Autocomplete rows near the user whose name starts with [term], when [near] is far from the
     *  user and none of [far] does. One extra suggest request, only in that case. */
    private suspend fun homeSuggestions(term: String, near: LatLng?, far: List<Place>): List<Place> {
        val me = host.plausibleBias(_state.value.myLocation) ?: return emptyList()
        if (near == null || me.distanceTo(near) < 50_000.0) return emptyList()
        val t = com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.normalized(term)
        if (t.length < 4 || com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore.looksLikeAddress(term)) return emptyList()
        fun starts(p: Place) = com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.normalized(p.name).startsWith(t)
        if (far.any(::starts)) return emptyList()
        val home = runCatching { dataSource.suggest(term, me, 20_000.0) }.getOrNull()?.places.orEmpty()
        return home.filter(::starts).take(3)
    }

    /** Places near the user whose name matches [q] (exact or generic-word variant), when the search
     *  window [near] is far from the user and none of [far] already matches. Empty otherwise, so
     *  it costs one extra request only in that case. */
    private suspend fun homeNameHits(q: String, near: LatLng?, far: List<Place>): List<Place> {
        val me = host.plausibleBias(_state.value.myLocation) ?: return emptyList()
        if (near == null || me.distanceTo(near) < 50_000.0) return emptyList()
        val query = q.trim()
        if (query.length < 4 || com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore.looksLikeAddress(query)) return emptyList()
        // The whole catalog: a chip switched off the rows is still a category when typed.
        if (com.lampp.nmaxconnect.feature.map.ui.QuickCategories.catalog().any { it.query.equals(query, ignoreCase = true) }) return emptyList()
        fun named(p: Place) = com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.match(p.name, query).let {
            it == com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.Match.EXACT || it == com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.Match.VARIANT
        }
        if (far.any(::named)) return emptyList()
        val home = runCatching { withContext(Dispatchers.IO) { dataSource.searchOnce(query, me) } }.getOrDefault(emptyList())
        // "Near you" has to mean it: a same-named place 66 miles off, permanently closed, replaced
        // the results once (2026-10-04).
        return home.filter { named(it) && !it.permanentlyClosed && it.location.distanceTo(me) <= HOME_NAME_MAX_M }
            .sortedBy { it.location.distanceTo(me) }.take(5)
    }

    /** Re-run the current query biased to the area the user has panned to. */

    /**
     * The results list's "Open now" chip, on or off. The chip's own filter only thins the 60 or
     * so results already fetched, and late at night nearly all of those are closed: three left
     * of sixty, one of them miles away, with open places nearby. So turning it on asks Google
     * for the same search with "open now" added, which it answers with open places, and turning
     * it off asks for the plain search again. The search box keeps the user's words and the
     * reworded search stays out of the recents. Nothing is asked for a saved or imported list,
     * offline: there the chip filters what is shown, as before.
     */
    fun searchOpenNow(on: Boolean) {
        val s = _state.value
        val base = openNowBase ?: s.query.trim()
        if (base.isEmpty() || host.offlineNow() || s.openListId != null || s.pendingImport != null || s.navigating || s.results.isEmpty()) return
        if (MapLinkParser.parseBareCoordinate(base) != null || MapLinkParser.isMapsUrl(base) || MapLinkParser.isShareLink(base)) return
        val near = host.plausibleBias(host.mapCenter) ?: host.plausibleBias(s.myLocation)
        if (on) {
            runSearch(base + " " + appContext.getString(R.string.search_open_now_phrase), near, remember = false)
            openNowBase = base
        } else if (openNowBase != null) {
            openNowBase = null
            runSearch(base, near, remember = false)
        }
    }

    /** The user's search while the list shows the "open now" wording of it, else null. */
    private var openNowBase: String? = null

    fun searchThisArea() {
        val here = host.plausibleBias(host.mapCenter)
        // The results are narrowed to this view (AreaNarrow), and the camera's remembered center
        // becomes this view's: with the old one the map flew back to where the first search was
        // made before moving to the new results (issue #670).
        narrowToView = host.viewport?.copyOf(4)
        narrowAskedMs = android.os.SystemClock.elapsedRealtime()
        if (here != null) _state.update { it.copy(center = here) }
        // The list stays folded: opening it would frame the results and move the view just asked about.
        runSearch(_state.value.query.trim(), here, keepCollapsed = true)
    }

    /** Set by [searchThisArea] for the one search it starts: the view to keep the results to. */
    private var narrowToView: DoubleArray? = null
    private var narrowAskedMs = 0L

    // "More results" (2026-09-13): the search fetches three pages; this pulls the next three of
    // the SAME request (query, window, ranking point) and appends what is new. The row disappears
    // when a pull adds fewer than a handful, or when the query changes.
    private var moreSearch: Triple<String, LatLng?, Double?>? = null
    private var moreFromPage = 3
    private var moreJob: Job? = null
    private var branchFocus: Place? = null
    private var branchStripped = false
    fun loadMoreResults() {
        val (q, near, spanM) = moreSearch ?: return
        val s = _state.value
        val focus = branchFocus
        if (s.resultsBranches && focus != null) {
            if (s.resultsLoadingMore || s.query != q) return
            _state.update { it.copy(resultsLoadingMore = true) }
            moreJob?.cancel()
            moreJob = scope.launch {
                val merged = runCatching {
                    dataSource.searchBranches(q, focus, _state.value.results, near, spanM, rankBias(near), stripped = branchStripped)
                }.getOrNull()
                branchFocus = null
                _state.update {
                    if (it.query != q) it.copy(resultsLoadingMore = false)
                    else it.copy(results = merged ?: it.results, resultsLoadingMore = false, resultsMoreQuery = null, resultsBranches = false, resultsBranchesLoaded = merged != null)
                }
            }
            return
        }
        if (s.resultsLoadingMore || s.resultsMoreQuery != q || s.query != q) return
        _state.update { it.copy(resultsLoadingMore = true) }
        moreJob?.cancel()
        moreJob = scope.launch {
            val got = runCatching { dataSource.searchMore(q, near, spanM, rankBias(near), moreFromPage) }.getOrDefault(emptyList())
            val have = _state.value.results
            val key = { p: Place -> p.featureId ?: "${p.name.lowercase()}|${(p.location.lat * 2000).toInt()}|${(p.location.lng * 2000).toInt()}" }
            val seen = have.map(key).toHashSet()
            val fresh = got.filter { seen.add(key(it)) }
            moreFromPage += 3
            _state.update {
                if (it.query != q) it.copy(resultsLoadingMore = false)
                else it.copy(results = it.results + fresh, resultsLoadingMore = false, resultsMoreQuery = if (fresh.size >= 5) q else null)
            }
        }
    }

    fun runSearch(q: String, near: LatLng?, remember: Boolean = true, keepCollapsed: Boolean = false) {
        if (q.isEmpty()) return
        // Pasted coordinates ("37.77, -122.42" or a geo: string) drop a reverse-geocoded pin
        // there instead of going to the search endpoint as text - same handling a bare external
        // geo: link gets. Strict whole-string match, so addresses with numbers still search.
        // A whole Google Maps address pasted from a browser (a place, a search, or a trip planned
        // on a desktop with its stops) opens like the same link tapped in another app. It used to
        // be searched as text, which finds nothing.
        if (MapLinkParser.isMapsUrl(q) && !MapLinkParser.isShareLink(q)) {
            MapLinkParser.parse(q)?.let { link ->
                _state.update {
                    it.copy(suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList(), searching = false, query = "")
                }
                host.openDeepLink(link)
                return
            }
        }
        MapLinkParser.parseBareCoordinate(q)?.let { link ->
            val at = LatLng(link.lat!!, link.lng!!)
            recentStore.add(q)
            _state.update {
                it.copy(recents = recentStore.recent(), suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList(), searching = false, center = at)
            }
            host.onMapLongPress(at)
            return
        }
        // Re-poll connectivity per search: the registered callback alone proved able to
        // wedge `offline` on (missed onAvailable after doze) until an app relaunch. HEAL ONLY:
        // clear a stale offline when the poll says online, but never LATCH offline here - a
        // search fired mid network-handoff read as offline for a beat and falsely grayed the
        // app (the observer's debounced latch owns the offline verdict; the search's own
        // failure path shows the offline guidance if the scrape really can't connect).
        if (host.isOnline()) {
            host.cancelOfflineLatch()
            _state.update { if (it.offline) it.copy(offline = false) else it }
        }
        suggestJob?.cancel()
        if (remember) {
            openNowBase = null // a search of the user's own: the chip's reworded one is over
            recentStore.add(q)
            _state.update { it.copy(recents = recentStore.recent()) }
        }
        // A search strongly predicts opening a place — warm the detail WebViews now so
        // popular times AND the photo gallery land faster when the user taps a result
        // (both idempotent; the photo warm primes the renderer + HTTP/2 sockets + cache
        // so the first place page skips the cold start).
        // Skipped on low-RAM devices: each warm spins up a Chromium renderer SPECULATIVELY, on
        // the guess that a search predicts a place tap. When memory is the scarce resource that
        // trade is backwards - two renderers paid on every search whether or not a place opens
        // (ported from map-dpad, 2026-07-23). Those phones build the WebView on first real use.
        // Since 2026-09-23 there is no page warm-up at all: a tap's photos and reviews are single
        // RPCs, and the hidden pages load only for "More photos", the All reviews page or a
        // details fetch the search reply could not answer.
        searchJob?.cancel()
        searchJob = scope.launch {
            // An along-route browse survives: alongRouteDest is the way back to its trip, and
            // without it closing the results stranded the route with no panel.
            _state.update {
                it.copy(openListId = null, searching = true, suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList(), showSearchThisArea = false, resultsCollapsed = keepCollapsed)
            }
            // A pasted Google Maps SHARE LINK: try the shared-list import (issue #1). The link
            // resolves keylessly to the list's places, each carrying the owner's note; they land
            // as results (title in the bar) and each is savable/openable like any search hit.
            if (MapLinkParser.isShareLink(q)) {
                // A short link says nothing until Google's shortener is asked where it points. A
                // single place is then opened from the link itself (name + pin, read on the phone,
                // searched like any deep link); only a shared LIST needs the Google import below.
                val target = if (com.lampp.nmaxconnect.feature.map.core.data.ShortLinks.isShortener(q)) withContext(Dispatchers.IO) {
                    runCatching {
                        com.lampp.nmaxconnect.feature.map.core.data.ShortLinks.resolve(http, q, com.lampp.nmaxconnect.feature.map.core.config.CalibrationStore.latest.userAgent)
                    }.getOrNull()
                } else q
                android.util.Log.i("MapLink", "short link -> ${target?.substringBefore('?')?.substringBefore("/@")?.take(60) ?: "no redirect"}")
                val single = target?.takeUnless { com.lampp.nmaxconnect.feature.map.core.data.ShortLinks.isList(it) }
                    ?.let { MapLinkParser.parse(it) }?.takeIf { it.hasTarget }
                if (single != null) {
                    _state.update { it.copy(searching = false) }
                    host.openDeepLink(single)
                    return@launch
                }
                // The resolved target, so the import can read the list id off it; the saved
                // list keeps the link as typed.
                val imported = withContext(Dispatchers.IO) {
                    runCatching { dataSource.importList(target ?: q) }.getOrNull()
                }?.copy(sourceId = "list:${q.trim()}")
                if (imported != null && imported.places.isNotEmpty()) {
                    // Show the places as results and OFFER to save (a banner over the results),
                    // rather than silently persisting a list on every peeked link — user choice
                    // 2026-07-09. Nothing lands in Your lists until they tap Save.
                    _state.update {
                        it.copy(
                            results = imported.places, query = imported.title, pendingImport = imported,
                            searching = false, selected = null, status = null, resultsCollapsed = false,
                            openListId = null,
                        )
                    }
                } else {
                    _state.update { it.copy(searching = false, status = appContext.getString(R.string.map_import_failed)) }
                }
                return@launch
            }
            // No connection → skip the Google scrape entirely (it would just hang to the socket timeout,
            // the "search does nothing offline" report) and search the on-device OSM index straight away.
            // Empty index = no area downloaded yet, so point the user at the download (issue #3).
            if (!host.isOnline()) {
                val (offline, haveArea) = withContext(Dispatchers.IO) {
                    val rawPois = runCatching { offlinePoiStore.search(q, near, extra = archivePlaces(q, near)) }.getOrDefault(emptyList())
                    // A pack POI usually carries no address of its own (OSM tags few), so the rows
                    // read as bare names; fill the shown ones from the address index, the same
                    // lookup the sheet runs on select (user 2026-09-19, "does not show the POI
                    // address"). Bounded to what the list shows first.
                    // Then the city, state and ZIP a bare "123 Main St" lacks, from the places around it
                    // (user 2026-09-23: OSM rows read as a street line only).
                    val pois = rawPois.mapIndexed { i, p ->
                        if (i >= OFFLINE_ADDR_FILL) return@mapIndexed p // fill only the first rows, the ones on screen
                        val street = if (!p.address.isNullOrBlank()) p.address
                        else runCatching { addressStore.reverseGeocode(p.location) }.getOrNull() ?: p.address
                        p.copy(address = runCatching { addressStore.completeAddress(street, p.location) }.getOrNull() ?: street)
                    }
                    // If it looks like a street address, geocode it too and lead with the address matches,
                    // and with the BUSINESSES standing at that address ahead of the bare house point:
                    // a typed address is usually a way of naming the shop on it.
                    val addrs = if (com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore.looksLikeAddress(q))
                        runCatching { addressStore.geocode(q, near) }.getOrDefault(emptyList()) else emptyList()
                    val atAddr = addrs.take(3).flatMap { a ->
                        runCatching { offlinePoiStore.near(a.location, OFFLINE_AT_ADDR_M) }.getOrDefault(emptyList())
                            .map { p -> if (p.address.isNullOrBlank()) p.copy(address = a.address ?: a.name) else p }
                    }
                    val merged = (if (addrs.isNotEmpty()) atAddr + addrs + pois else pois + addrs).distinctBy { it.id }
                    // Counts only, never the query: which source answered an offline search.
                    android.util.Log.i("MapOffline", "search: ${pois.size} places, ${addrs.size} addresses, ${atAddr.size} at the address")
                    val have = merged.isNotEmpty() ||
                        runCatching { offlinePoiStore.count() > 0 || addressStore.count() > 0 || addressStore.streetCount() > 0 }.getOrDefault(false)
                    merged to have
                }
                _state.update {
                    when {
                        // No "Offline results" banner — the quiet offline indicator (globe-slash + the
                        // grayed "Offline" in the search bar) already says we're offline.
                        offline.isNotEmpty() ->
                            it.copy(results = offline, selected = if (it.pickingOrigin || it.pickingDest || it.pickingStop) it.selected else null, status = null, searching = false)
                        // Has a downloaded area but nothing matched — don't tell them to download again.
                        haveArea ->
                            it.copy(results = emptyList(), status = appContext.getString(R.string.mapvm_offline_no_match, q), searching = false)
                        else ->
                            it.copy(results = emptyList(), status = appContext.getString(R.string.mapvm_offline_no_data), searching = false)
                    }
                }
                return@launch
            }
            try {
                // Widen the request to the REAL viewport: the pb template bakes a ~25 km span, so
                // a zoomed-out search only ever covered a city-sized window however far you could
                // see (user 2026-07-11). Span = the visible box's vertical extent.
                val vp = host.viewport
                val viewSpanM = vp?.let { LatLng(it[0], it[1]).distanceTo(LatLng(it[2], it[1])) }
                // A typed ADDRESS is looked for across the surrounding metro, however far in the
                // map is zoomed: a 50 ft view asks about a 1 km window, and an address a few
                // miles off then lost to one of the same name in another state (issue #638).
                val isAddress = com.lampp.nmaxconnect.feature.map.core.util.AddressQuery.parse(q) != null
                val spanM = if (isAddress) maxOf(viewSpanM ?: 0.0, ADDRESS_SEARCH_SPAN_M) else viewSpanM
                val res = dataSource.search(q, near, spanM, rankFrom = rankBias(near))

                // A typed house address whose results carry no such house number: the search
                // endpoint ranks by prominence over the window and answered "459 Ralston" typed
                // from another state with businesses named Ralston. Google's autocomplete
                // geocodes it (2026-09-22); its rows with that house number lead the results.
                // "Carries" is a whole-word test on the number AND the street (AddressQuery): the
                // old substring test found the digits in a ZIP code or a neighbor's number, took
                // a list of nearby businesses for the address, and never asked (issue #638).
                fun carries(p: Place) = com.lampp.nmaxconnect.feature.map.core.util.AddressQuery.matches(q, p.name, p.address)
                lastAddressQuery = q
                // Asked whenever no result is the address NEAR the view: a match in another state
                // does not count, or the nearby one would never be looked up.
                val geocoded = if (isAddress && res.places.none { carries(it) && (near == null || it.location.distanceTo(near) < ADDRESS_SEARCH_SPAN_M) }) {
                    runCatching { dataSource.suggest(q, near, spanM).places.filter(::carries).take(3) }.getOrDefault(emptyList())
                } else emptyList()
                if (isAddress) android.util.Log.i("MapSearch", "address query: ${res.places.count(::carries)} of ${res.places.size} result(s) are it, geocoder added ${geocoded.size}")
                // A NAME TYPED WHILE LOOKING FAR AWAY (user 2026-09-22: a local restaurant's name
                // typed with the map over another country opened a fuzzy match over there). When
                // the view is more than RANK_NEAR_M from you and nothing in it carries the typed
                // name, ask once around YOU; a close name match there replaces the far results.
                // Category words never trigger it ("coffee" over Tokyo means Tokyo's coffee).
                val homeHits = homeNameHits(q, near, res.places)
                if (homeHits.isNotEmpty()) {
                    android.util.Log.i("MapSearch", "far view: ${homeHits.size} name match(es) near you replace ${res.places.size} far result(s)")
                    _state.update {
                        it.copy(
                            results = homeHits, selected = if (it.pickingOrigin || it.pickingDest || it.pickingStop) it.selected else null,
                            status = null, searching = false, offline = false, resultsMoreQuery = null, resultsLoadingMore = false, resultsBranches = false, resultsBranchesLoaded = false,
                        )
                    }
                    moreSearch = null
                    if (openDirectionsOnResult) {
                        openDirectionsOnResult = false
                        homeHits.first().let { top -> host.selectPlace(top); host.routeToSelected() }
                    }
                    return@launch
                }
                if (res.places.isNotEmpty() || geocoded.isNotEmpty()) {
                    // ADDRESS queries: the on-device geocoder's exact house-number hits lead even
                    // when Google returned results (user 2026-07-15) - Google's keyless ranking
                    // for a local house number is weak, and a wrong-but-nonempty result set used
                    // to block the local geocoder entirely. Same house (within a block, same
                    // number) dedupes in Google's favour - its entry is richer.
                    val localAddrs = if (com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore.looksLikeAddress(q)) {
                        withContext(Dispatchers.IO) {
                            runCatching { addressStore.geocode(q, near, limit = 3) }.getOrDefault(emptyList())
                        }.filter { a ->
                            // An ESTIMATE goes whenever any other result has the address, wherever it
                            // is: an estimate between two stretches of a street sat 200 m off in a
                            // park beside the real house and showed as a second pin (user 2026-10-02).
                            if (com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore.isApproximate(a)) (geocoded + res.places).none { carries(it) }
                            else (geocoded + res.places).none { g -> g.location.distanceTo(a.location) < 120.0 && carries(g) }
                        }
                    } else emptyList()
                    // NEARBY MERGE (user 2026-07-18): even with pagination, Google's keyless
                    // ranking is prominence-heavy over the whole viewport, so a modest place
                    // right next to the user can miss every page of a category search. The
                    // ambient pool (the category fan-out at a tight span) usually already holds
                    // it - append matching ambient places the search missed, nearest first.
                    // APPENDED, never reshuffled: the distance re-rank experiment on the dot
                    // layer taught us not to touch Google's ordering. Zero extra network.
                    val ambientExtra = if (near != null && !com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore.looksLikeAddress(q)) {
                        val qn = q.trim().lowercase().trimEnd('s')
                        if (qn.length < 3) emptyList()
                        else _state.value.ambientPois
                            .filter { p ->
                                val cat = p.category?.lowercase() ?: ""
                                (cat.isNotEmpty() && (cat.contains(qn) || (cat.length >= 4 && qn.contains(cat)))) ||
                                    p.name.lowercase().contains(qn)
                            }
                            .filterNot { a -> res.places.any { g -> g.name.equals(a.name, ignoreCase = true) && g.location.distanceTo(a.location) < 150.0 } }
                            .sortedBy { it.location.distanceTo(near) }
                            .take(20)
                    } else emptyList()
                    // Only for the search that asked: a failed one must not narrow a later search.
                    val viewBox = narrowToView.takeIf { android.os.SystemClock.elapsedRealtime() - narrowAskedMs < 30_000 }.also { narrowToView = null }
                    val shownPlaces = com.lampp.nmaxconnect.feature.map.core.search.AreaNarrow.inView(res.places, viewBox)
                    val shownExtra = if (viewBox == null) ambientExtra else com.lampp.nmaxconnect.feature.map.core.search.AreaNarrow.inView(ambientExtra, viewBox).takeIf {
                        shownPlaces.size < res.places.size || it.size < ambientExtra.size
                    } ?: ambientExtra
                    if (viewBox != null) android.util.Log.i("MapSearch", "this area: ${shownPlaces.size} of ${res.places.size} result(s) are in the view")
                    _state.update {
                        // Keep the directions DESTINATION (held in `selected`) while picking an origin/stop —
                        // else typing the origin query wiped the "To" and the panel showed an empty
                        // "Destination" with stale routes (the from-here edit cleared where you were going).
                        // A live scrape succeeding is definitive proof we're online — clear a stuck
                        // offline flag (the network callback can miss an event after doze and leave
                        // `offline` latched until relaunch; seen on-device 2026-07-09).
                        it.copy(
                            // Rows that ARE the typed address come nearest-first, ahead of everything else.
                            results = localAddrs + addressFirst(geocoded, shownPlaces, near, ::carries) + shownExtra, selected = if (it.pickingOrigin || it.pickingDest || it.pickingStop) it.selected else null, status = null, searching = false, offline = false,
                            // Three full pages back = the window holds more; offer the next three.
                            resultsMoreQuery = if (res.places.size >= 40 || res.focus != null) q else null, resultsLoadingMore = false,
                            resultsBranches = res.focus != null, resultsBranchesLoaded = false,
                        )
                    }
                    moreSearch = Triple(q, near, spanM); moreFromPage = 3; branchFocus = res.focus; branchStripped = res.strippedFocus
                    // "Navigate to X": the top hit is the destination, straight into the chooser.
                    if (openDirectionsOnResult) {
                        openDirectionsOnResult = false
                        (localAddrs + addressFirst(geocoded, res.places, near, ::carries)).firstOrNull()?.let { top -> host.selectPlace(top); host.routeToSelected() }
                    }
                } else {
                    openDirectionsOnResult = false
                    // Online SUCCEEDED but found nothing. Don't leave a blank screen (the "POI list just
                    // isn't showing up" report): try the on-device OSM index (it may hold a small local
                    // place Google misses), and if that's empty too, say "No results" plainly.
                    val offline = offlineSearch(q, near)
                    _state.update {
                        if (offline.isNotEmpty())
                            it.copy(results = offline, selected = if (it.pickingOrigin || it.pickingDest || it.pickingStop) it.selected else null, status = null, searching = false, offline = false)
                        else
                            it.copy(results = emptyList(), selected = if (it.pickingOrigin || it.pickingDest || it.pickingStop) it.selected else null, status = appContext.getString(R.string.mapvm_no_results, q), searching = false, offline = false)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // superseded by a newer search — don't run the fallback/error update on a dead job
            } catch (e: CalibrationNeededException) {
                _state.update { it.copy(status = appContext.getString(R.string.mapvm_search_needs_recalibration, e.message), searching = false) }
            } catch (e: Exception) {
                // Network/Google failure → fall back to the offline OSM index (POIs + address geocode, same
                // as the straight-offline branch so an address still resolves when the scrape times out).
                val offline = offlineSearch(q, near)
                if (offline.isNotEmpty()) {
                    _state.update {
                        it.copy(results = offline, selected = if (it.pickingOrigin || it.pickingDest || it.pickingStop) it.selected else null, status = null, searching = false)
                    }
                } else if (host.isConnectivityError(e)) {
                    // A dead connection: if there's a downloaded area the query just didn't match it, else
                    // point the user at the offline download instead of a raw "Unable to resolve host".
                    val haveArea = withContext(Dispatchers.IO) {
                        runCatching { offlinePoiStore.count() > 0 || addressStore.count() > 0 || addressStore.streetCount() > 0 }.getOrDefault(false)
                    }
                    val msg = if (haveArea) appContext.getString(R.string.mapvm_offline_no_match, q) else appContext.getString(R.string.mapvm_offline_no_data)
                    _state.update { it.copy(status = msg, searching = false) }
                } else {
                    _state.update { it.copy(status = appContext.getString(R.string.mapvm_search_failed_reason, e.message), searching = false) }
                }
            }
        }
    }

    /** The on-device OSM fallback for a query: matched POIs plus, when the text looks like an address,
     *  interpolated address hits (addresses first so a typed street resolves). Used both when the online
     *  scrape throws AND when it succeeds with zero results, so a small local place Google misses still
     *  surfaces instead of a blank screen. */

    /** The downloaded places archives around [near], the ones the map draws (issue: offline
     *  "restaurants" found only the OSM pack's rows, far off, while closer places were on the map). */
    private suspend fun archivePlaces(q: String, near: LatLng?, stream: Boolean = false): List<Place> {
        val at = near ?: return emptyList()
        val files = placesStore.archivesAt(at)
        if (files.isNotEmpty() || !stream) {
            return runCatching { com.lampp.nmaxconnect.feature.map.offline.PlacesArchiveSearch.search(files, at, q) }.getOrDefault(emptyList())
        }
        // Online with no download here: read the same archive the map streams, over HTTP range
        // requests (one index fetch, cached, then a few ranges of neighboring tiles).
        val url = runCatching {
            placesStore.sourcesFor(at, com.lampp.nmaxconnect.feature.map.core.config.MapLinks.placesManifest()).uris
        }.getOrDefault(emptyList())
            .firstOrNull()?.removePrefix("pmtiles://")?.takeIf { it.startsWith("https://") } ?: return emptyList()
        return runCatching {
            com.lampp.nmaxconnect.feature.map.offline.PmtilesReader.Archive.http(archiveHttp, url).use {
                com.lampp.nmaxconnect.feature.map.offline.PlacesArchiveSearch.search(it, at, q, maxRings = com.lampp.nmaxconnect.feature.map.offline.PlacesArchiveSearch.MAX_RINGS_STREAMED)
            }
        }.getOrDefault(emptyList())
    }

    /** For streamed archive reads: bounded, so a stalled range never holds a search up for long. */
    private val archiveHttp by lazy { http.newBuilder().callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build() }

    suspend fun offlineSearch(q: String, near: LatLng?): List<Place> = withContext(Dispatchers.IO) {
        val pois = runCatching { offlinePoiStore.search(q, near, extra = archivePlaces(q, near)) }.getOrDefault(emptyList())
        val addrs = if (com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore.looksLikeAddress(q))
            runCatching { addressStore.geocode(q, near) }.getOrDefault(emptyList()) else emptyList()
        (if (addrs.isNotEmpty()) addrs + pois else pois + addrs).distinctBy { it.id }
    }

    /** "Search along route": search [query] in windows spread along the route, then
     *  keep only results near the route line (ordered start→destination). Closes
     *  the directions panel to reveal the pins, but keeps the route drawn. */
    fun searchAlongRoute(query: String) {
        val full = _state.value.activeRoute?.polyline
        if (full == null || full.size < 2) { runSearch(query, _state.value.myLocation); return }
        // During a drive only the road ahead counts: places already passed used to lead the list,
        // each a few feet "along" because distances ran from where the trip started.
        val route = if (_state.value.navigating) RouteCorridor.ahead(full, _state.value.nav.traveledM) else full
        suggestJob?.cancel()
        recentStore.add(query)
        searchJob?.cancel()
        searchJob = scope.launch {
            _state.update {
                it.copy(
                    openListId = null,
                    query = query, searching = true, directionsOpen = false, suggestions = emptyList(), querySuggestions = emptyList(), localSuggestions = emptyList(),
                    resultsCollapsed = false, recents = recentStore.recent(),
                    // Stash the trip's destination: browsing stop candidates must not lose the trip.
                    // While this is set, picking a result ADDS IT AS A STOP and returns to the panel.
                    alongRouteDest = if (it.navigating) null else (it.selected ?: it.alongRouteDest),
                )
            }
            try {
                val places = kotlinx.coroutines.coroutineScope {
                    RouteCorridor.searchWindows(route)
                        .map { (at, span) -> async { dataSource.search(query, at, span).places } }
                        .awaitAll().flatten().distinctBy { it.id }
                }
                val along = RouteCorridor.alongRoute(places, route)
                // "Searched and nothing happened" has three different causes (the search came back
                // empty, the corridor filter dropped everything, or the results arrived and the
                // sheet did not show) and none of them used to leave a trace.
                android.util.Log.d(
                    "MapNavSearch",
                    "'$query' along ${route.size} points: ${places.size} results, ${along.size} in the corridor",
                )
                _state.update {
                    it.copy(
                        results = along,
                        selected = null,
                        searching = false,
                        status = if (along.isEmpty()) appContext.getString(R.string.mapvm_none_found_along_route, query) else null,
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // superseded — don't run the error update on a dead job
            } catch (e: Exception) {
                _state.update { it.copy(searching = false, status = appContext.getString(R.string.mapvm_search_failed)) }
            }
        }
    }

    fun quickSearch(category: String) {
        _state.update { it.copy(query = category) }
        search()
    }

    /** [geocoded] then [places], with the rows that are the typed address (per [carries]) pulled to
     *  the front and ordered by distance from [near]; everything else keeps Google's order. */
    private fun addressFirst(geocoded: List<Place>, places: List<Place>, near: LatLng?, carries: (Place) -> Boolean): List<Place> {
        val all = geocoded + places.filterNot { p -> geocoded.any { g -> g.name == p.name && g.location.distanceTo(p.location) < 60.0 } }
        val (hits, rest) = all.partition(carries)
        if (hits.size < 2) return hits + rest
        // The rows that agree with the WHOLE typed street (direction, street type) lead, nearest
        // first among equals: by distance alone "1451 Covell Place" came before "1451 W Covell Blvd".
        val q = lastAddressQuery
        return hits.sortedWith(
            compareByDescending<Place> { com.lampp.nmaxconnect.feature.map.core.util.AddressQuery.score(q, it.name, it.address) }
                .thenBy { if (near == null) 0.0 else it.location.distanceTo(near) },
        ) + rest
    }
    private var lastAddressQuery = "" // set by runSearch before addressFirst orders an address query

    companion object {
        /** A name match "near you" that replaces a far view's results is within this of you. */
        private const val HOME_NAME_MAX_M = 40_000.0

        /** The least window a typed street address is searched over, and how near a result has to
         *  be to count as "the address around here": about a metro area. */
        private const val ADDRESS_SEARCH_SPAN_M = 40_000.0
    }
}
