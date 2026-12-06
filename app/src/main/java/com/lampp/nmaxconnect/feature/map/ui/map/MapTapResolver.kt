package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.data.MapDataSource
import com.lampp.nmaxconnect.feature.map.core.data.OfflinePoiStore
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Place
import com.lampp.nmaxconnect.feature.map.core.model.SavedPlace
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.CLOSED_OPEN_PLACES_CAP
import com.lampp.nmaxconnect.feature.map.ui.place.isListing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * POI tap, address label tap, transit stop tap, map long press, and open-place links cache,
 * split out of [MapViewModel].
 */
internal class MapTapResolver(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val dataSource: MapDataSource,
    private val offlinePoiStore: OfflinePoiStore,
    private val host: Host,
) {
    interface Host {
        val directionsMinimized: Boolean
        fun offerNavTapStop(p: Place)
        fun consumeAssign(sp: SavedPlace): Boolean
        fun addStop(p: Place)
        fun setDirectionsOrigin(p: Place)
        fun cancelReviews()
        fun offlineNow(): Boolean
        fun rememberRecentPlace(sp: SavedPlace)
        fun withListNote(p: Place): Place
        fun fromHere(p: Place): Place
        fun linkKept(heldId: String, at: LatLng, listing: Place)
        fun requestReviews(p: Place)
        fun fetchPhotos(p: Place)
        fun fetchPlaceDetails(p: Place)
        fun applyMapPick(shown: MapPick, place: Place)
    }

    /** Transit-station category words (English + a few common ones): a tapped stop is never taken
     *  for the listing of a business beside it. */
    private val TRANSIT_CAT = Regex(
        """station|stop|subway|metro|transit|transport|\bhub\b|\bbus\b|train|\brail\b|tram|light rail|terminal|ferry|""" +
            """bahnhof|haltestelle|gare|estaci|estaç|stazione|fermata|estação|estação|halte|stanice|""" +
            """지하철|driehoek|û|вокзал|станц|остановка|停|駅|车站|車站|""" +
            // The gaps issue #71 exposed (a Hebrew-locale stop's category is "תחנת אוטובוס" and
            // nothing here matched): Hebrew stems + the app languages that were missing entirely.
            """תחנ|אוטובוס|רכבת|מסוף|רציף|""" + // he: stop/station stem, bus, rail, terminal, platform
            """arrêt|parada|paragem|hållplats|przystanek|dworzec|зупинка|станція|megálló|állomás|pályaudvar|""" +
            """stație|statie|gară|autogară""", // ro
        RegexOption.IGNORE_CASE,
    )

    // Categories that must NOT count as transit even though a gate word matches - "Gas station" /
    // "Charging station" / "Fire station" all contain "station". Localized like the gate:
    // fuel/EV/emergency/broadcast words across the app languages.
    private val NON_TRANSIT_CAT = Regex(
        """gas|fuel|petrol|filling|gasolin|benzin|essence|carburant|paliw|бензин|заправ|азс|tank|""" +
            """station-service|servicio|serviço|servizio|加油|ガソリン|주유|דלק|""" +
            """charging|laadstation|ladestation|recharge|recarga|ricarica|зарядн|טעינה|充电|充電|benzinărie|benzinarie|încărcare|incarcare|""" +
            """fire|police|power|pumping|weigh|radio|television|\btv\b|pompiers|bomberos|feuerwehr""",
        RegexOption.IGNORE_CASE,
    )

    /** The ONE transit-category predicate: a gate word must match AND no exclusion word may. */
    fun isTransitCategory(cat: String): Boolean =
        TRANSIT_CAT.containsMatchIn(cat) && !NON_TRANSIT_CAT.containsMatchIn(cat)

    fun isTransitOrJunctionCategory(cat: String): Boolean =
        isTransitCategory(cat) || cat.lowercase() in JUNCTION_CATEGORIES

    /** The nearest LIVE transit-category listing to [at] among [results], within [radiusM]: the one
     *  predicate for "the operating stop" a tapped stop icon resolves to. */
    private fun nearestLiveStop(results: List<Place>, at: LatLng, radiusM: Double = 250.0): Place? =
        results.asSequence()
            .filter { !it.permanentlyClosed && it.location.distanceTo(at) < radiusM }
            .filter { p -> p.category?.let { isTransitCategory(it) } == true }
            .minByOrNull { it.location.distanceTo(at) }

    /** Tapped a POI on the map: show it immediately, then enrich with full
     *  details (hours, rating, …) from a search for that name nearby. */

    /** OpenMapTiles `place` classes: a tapped label of these is a settlement, whose search hit
     *  may legitimately sit kilometers from the label point (the label marks the center). */
    private val SETTLEMENT_KINDS = setOf(
        "city", "town", "village", "hamlet", "suburb", "neighbourhood", "quarter", "locality",
        "borough", "island", "islet", "state", "province", "country", "continent",
    )

    /** A tap on the open places layer (Overture tile feature): the tile's own attributes seed the
     *  sheet at once, so offline it already shows the category, address, phone and website, and the
     *  Google correlation in [onPoiTap] upgrades it to the listing when online. */
    fun onOpenPlaceTap(p: Place) = onPoiTap(p.name, p.location, p.category, seed = p)

    /** Open-places id -> the Google listing it resolved to, so a second tap on the same pin is
     *  instant. Local to the device only (a published crosswalk would redistribute Google ids).
     *  Persisted to `open_place_links.json` so the link survives a restart: a place you tapped once
     *  opens straight to its listing next week, and offline it opens to the last listing seen. */
    private val openPlaceCache = object : LinkedHashMap<String, Place>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Place>?) = size > 500
    }
    private fun openLinksFile() = java.io.File(appContext.filesDir, "open_place_links.json")
    private var openLinksPersistJob: Job? = null

    fun loadOpenPlaceLinks() {
        // Launched on Main (dispatched, so it runs after the constructor has finished initializing
        // every property below this one), with only the file work on IO: an IO launch straight from
        // init raced the constructor and hit the cache before its initializer ran (crash, 2026-09-14).
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                // AN UPDATE DROPS THE REMEMBERED LINKS (user 2026-09-18). The cache exists so a
                // second tap on the same pin is instant, but it also means a link resolved by an
                // OLDER, worse rule survives the fix for it: a supermarket that once resolved to
                // the fuel station beside it kept opening the fuel station after the ranking bug
                // was fixed, because the tap never reached the ranking again. A new build is
                // exactly the moment those answers stop being trustworthy, and re-resolving costs
                // one search on the next tap.
                val prefs = appContext.getSharedPreferences("map_settings", android.content.Context.MODE_PRIVATE)
                val seen = prefs.getInt("open_links_build", 0)
                if (seen != com.lampp.nmaxconnect.BuildConfig.VERSION_CODE) {
                    val had = openLinksFile().length()
                    openLinksFile().delete()
                    prefs.edit().putInt("open_links_build", com.lampp.nmaxconnect.BuildConfig.VERSION_CODE).apply()
                    android.util.Log.d("MapPlaces", "build changed ($seen -> ${com.lampp.nmaxconnect.BuildConfig.VERSION_CODE}), dropped $had bytes of remembered place links")
                }
                val raw = runCatching { openLinksFile().readText() }.getOrNull() ?: return@withContext emptyList()
                val arr = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: return@withContext emptyList()
                val out = ArrayList<Pair<String, Place>>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("o").takeIf { it.isNotBlank() } ?: continue
                    val p = com.lampp.nmaxconnect.feature.map.core.config.PlaceJson.decode(o.optString("p"))?.firstOrNull() ?: continue
                    out += id to p
                }
                out
            }
            val closed = withContext(Dispatchers.IO) {
                runCatching { org.json.JSONArray(closedOpenPlacesFile().readText()) }.getOrNull()
                    ?.let { a -> (0 until a.length()).mapNotNull { i -> a.optString(i).takeIf { it.isNotBlank() } }.toSet() }
                    .orEmpty()
            }
            if (closed.isNotEmpty()) _state.update { it.copy(hiddenOpenPlaceIds = closed) }
            if (loaded.isEmpty()) return@launch
            synchronized(openPlaceCache) { loaded.forEach { (id, p) -> if (id !in openPlaceCache) openPlaceCache[id] = p } }
            android.util.Log.d("MapPlaces", "open place links: loaded ${loaded.size}, closed ${closed.size}")
        }
    }

    /** Drop the remembered open-place-to-Google links. The rebaked data may have moved, renamed or
     *  merged the rows those links were keyed on, so keeping them would pin answers to places that
     *  no longer exist in that form. The closures list is NOT dropped: that is a correction, not a
     *  cache. */
    fun forgetOpenPlaceLinks(why: String) {
        synchronized(openPlaceCache) { openPlaceCache.clear() }
        openLinksFile().delete()
        android.util.Log.d("MapPlaces", "dropped remembered place links: $why")
    }

    private fun closedOpenPlacesFile() = java.io.File(appContext.filesDir, "open_place_closed.json")

    /** The tapped open place resolved to a Google listing that is permanently closed: Overture lags
     *  Google by months, so hide the pin now and remember it (the closed shops still on the map,
     *  user 2026-09-15). [seedId] is the seeded Place id ("overture:<id>"). */

    /** The map matched an open place to a permanently closed place in Google's nearby answer. */
    fun onOpenPlaceClosed(id: String) = hideClosedOpenPlace(id)

    private fun hideClosedOpenPlace(seedId: String) {
        val raw = seedId.removePrefix("overture:")
        if (raw.isBlank() || raw in _state.value.hiddenOpenPlaceIds) return
        // Capped (oldest dropped): the map matches closures automatically, the set only grew, and
        // every id rides a filter the places layers evaluate per feature (audit 2026-09-29).
        val grown = _state.value.hiddenOpenPlaceIds + raw
        val next = if (grown.size > CLOSED_OPEN_PLACES_CAP) grown.drop(grown.size - CLOSED_OPEN_PLACES_CAP).toSet() else grown
        _state.update { it.copy(hiddenOpenPlaceIds = next) }
        scope.launch(Dispatchers.IO) {
            runCatching {
                val tmp = java.io.File(appContext.filesDir, "open_place_closed.json.tmp")
                tmp.writeText(org.json.JSONArray(next.toList()).toString())
                tmp.renameTo(closedOpenPlacesFile())
            }
        }
    }

    private fun rememberOpenPlaceLink(id: String, full: Place) {
        synchronized(openPlaceCache) { openPlaceCache[id] = full }
        openLinksPersistJob?.cancel()
        openLinksPersistJob = scope.launch(Dispatchers.IO) {
            delay(2_000) // coalesce a burst of taps into one write
            val snapshot = synchronized(openPlaceCache) { openPlaceCache.entries.map { it.key to it.value } }
            val arr = org.json.JSONArray()
            snapshot.forEach { (id, p) ->
                arr.put(org.json.JSONObject().put("o", id).put("p", com.lampp.nmaxconnect.feature.map.core.config.PlaceJson.encode(listOf(p))))
            }
            runCatching {
                val tmp = java.io.File(appContext.filesDir, "open_place_links.json.tmp")
                tmp.writeText(arr.toString())
                tmp.renameTo(openLinksFile())
            }
        }
    }

    fun onPoiTap(name: String, location: LatLng, poiKind: String? = null, seed: Place? = null) {
        // Dead during a live drive: the map is carpeted with tappable POIs at nav zoom, the
        // sheet this would build can't render under nav's bottom slot, and the stale selection
        // popped up when the drive ended. In-nav picks go through the search results instead...
        // ...unless "tap places while driving" is on, where the tap OFFERS the place as a stop
        // (and only the card's button acts on it). No sheet, no selection, no Google lookup.
        if (_state.value.navigating) {
            if (com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.navTapPlaces.value) {
                val p = seed ?: Place(id = "poi:" + name.hashCode(), name = name, location = location)
                host.offerNavTapStop(p)
            }
            return
        }
        if (host.consumeAssign(SavedPlace(id = "poi:" + name.hashCode(), name = name, lat = location.lat, lng = location.lng))) return
        // Picking the route origin (or a stop) by tapping the map → adopt this POI, don't open it.
        if (_state.value.pickingStop) {
            host.addStop(Place(id = "poi:" + name.hashCode(), name = name, location = location))
            return
        }
        if (_state.value.pickingOrigin) {
            host.setDirectionsOrigin(Place(id = "poi:" + name.hashCode(), name = name, location = location))
            return
        }
        // Tapping a POI brings it to the FRONT — close the directions chooser so the place sheet
        // isn't loaded invisibly underneath it (it's gated on !directionsOpen). Google does the same.
        host.cancelReviews() // the old place's scrape holds the WebView/mutex — free it for this one
        // Capture the placeholder so the async resolve can gate on FULL equality (name AND location) — two
        // same-named POIs tapped in quick succession (a chain's two branches) otherwise let the slower
        // resolve for the first hijack the second's sheet, since the old gate matched name only (audit 2026-07-06).
        val placeholder = seed ?: Place(id = com.lampp.nmaxconnect.feature.map.core.model.LabelPlace.basemapId(name), name = name, location = location)
        // A transit STOP is usually named by its intersection ("Main St & 1st Ave"), and Google resolves
        // that bare string to the road JUNCTION, not the stop - so a tapped stop opened as an "Intersection"
        // with no board (issue #71 follow-up; verified in a live capture: "<x> & <y>" -> Intersection,
        // "<x> & <y> bus stop" -> the Stop). When the TAPPED POI's kind says transit (its class/subclass,
        // not its name, so a business called "Salt & Straw" is untouched), append a mode word to the lookup
        // so the search returns the stop. Non-transit POIs search by name exactly as before.
        // ...but only for a TRANSIT kind. The open places layer seeds the tap with Overture's
        // category ("Gas station", "Fire station", "Electric vehicle charging station"), and the
        // bare "station" below took every one of those for a stop (user 2026-09-22: a fuel
        // station never linked; its lookup searched "<name> transit stop", kept only transit
        // listings, found none, and the unlimited transit cap hid that). The same exclusion list
        // the results use for "is this a stop" decides it here.
        val transitHint = poiKind?.lowercase()?.takeUnless { NON_TRANSIT_CAT.containsMatchIn(it) || "service station" in it }?.let { k ->
            when {
                "bus" in k -> "bus stop"
                "tram" in k || "light_rail" in k -> "tram stop"
                "subway" in k || "metro" in k -> "station"
                "railway" in k || "train" in k || "rail" in k -> "station"
                "ferry" in k -> "ferry terminal"
                "station" in k || "halt" in k || "platform" in k || "stop" in k || "transit" in k -> "transit stop"
                else -> null
            }
        }
        val searchQuery = if (transitHint != null && !name.lowercase().contains(transitHint)) "$name $transitHint" else name
        // The sheet shows its loading skeleton while the tap is looked up (user 2026-09-22): only
        // when a lookup will actually run, and not for a transit stop, which usually has no photos
        // or rating to wait for.
        val willResolve = transitHint == null && !host.offlineNow() &&
            (seed == null || com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.lookupTappedPlaces.value)
        _state.update {
            it.copy(
                selected = placeholder,
                tapResolvingFor = if (willResolve) placeholder.id else null,
                sheetAlias = null,
                tapUnlinkedFor = null,
                results = emptyList(),
                center = location,
                placesHere = emptyList(),
                reviews = emptyList(),
                // Also clear the loading flag + live counter: a still-in-flight scrape for the
                // PREVIOUS place would otherwise leave its count showing under THIS one (its
                // completion update is feature-id-gated, so the stale flag never self-heals).
                reviewsLoading = false,
                reviewsFound = 0,
                loadingDetails = false,
                photosLoading = false,
                pickingOrigin = false, pickingDest = false,
                pickingStop = false,
                directionsOpen = false,
            )
        }
        // What the map's own data knows, shown while Google is asked (user 2026-09-22): a matching
        // OSM row from a downloaded place pack fills the fields the tap did not bring (a basemap
        // label brings only its name; an open-data row may lack hours the OSM row has). Google's
        // listing replaces the whole sheet when it lands; offline, this is what stays.
        scope.launch {
            val twin = offlineTwin(name, location) ?: return@launch
            _state.update { st ->
                val cur = st.selected
                if (!isPlaceholder(cur, placeholder) || cur == null) st
                else st.copy(
                    selected = cur.copy(
                        category = cur.category ?: twin.category,
                        address = cur.address ?: twin.address,
                        phone = cur.phone ?: twin.phone,
                        website = cur.website ?: twin.website,
                        hours = cur.hours.ifEmpty { twin.hours },
                    )
                )
            }
        }
        // "Look up tapped places on Google" off (Settings > Map): an open place stays on what the
        // tile carries, nothing about the tap reaches Google. Basemap taps have no seed and still
        // resolve (they have nothing else to show).
        if (seed != null && !com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.lookupTappedPlaces.value) {
            host.rememberRecentPlace(SavedPlace.of(placeholder))
            return
        }
        // Offline: no search, no reviews, no photos. An open place shows its tile
        // data, or the Google listing remembered from an earlier online tap; a basemap tap keeps
        // its name.
        if (host.offlineNow()) {
            val remembered = seed?.let { synchronized(openPlaceCache) { openPlaceCache[it.id] } }
            if (remembered != null && isPlaceholder(_state.value.selected, placeholder)) {
                _state.update { it.copy(selected = host.withListNote(remembered)) }
            }
            host.rememberRecentPlace(SavedPlace.of(remembered ?: placeholder))
            return
        }
        val uiLang = java.util.Locale.getDefault().language

        // A lookup that hangs must not leave the sheet pulsing: after a few seconds the tapped
        // label's own data shows, and a late listing still swaps in (faded) when it lands.
        fun stopResolving() = _state.update { if (it.tapResolvingFor == placeholder.id) it.copy(tapResolvingFor = null) else it }
        if (willResolve) scope.launch { delay(TAP_RESOLVE_WATCHDOG_MS); stopResolving() }
        scope.launch {
            try {
                val remembered = seed?.let { synchronized(openPlaceCache) { openPlaceCache[it.id] } }
                val tTap = android.os.SystemClock.elapsedRealtime()
                var tSearch = 0L
                val resolved = if (remembered != null) (remembered to emptyList<Place>()) else runCatching {
                    val results = dataSource.searchOnce(searchQuery, location)
                    tSearch = android.os.SystemClock.elapsedRealtime() - tTap
                    var tapWhy = "" // filled by the business branch below, printed with the tap line
                    val pick = if (transitHint != null) {
                        // Transit tap: pick the OPERATING stop, not the nearest/most-reviewed thing at the
                        // coordinate. A stop's spot usually ALSO has a road junction (Google's "Intersection")
                        // and can carry a stale PERMANENTLY-CLOSED old shelter; nearest/most-reviewed lands on
                        // those (device 2026-07-13: a suburban highway-and-boulevard corner opened a
                        // Permanently-closed old stop; the route tap-through threw you to a corner). Take the nearest LIVE
                        // transit-category listing near the tap, and SKIP the most-reviewed override (a
                        // defunct-but-reviewed shelter must not beat the live stop). No such listing -> null,
                        // so the lightweight name+location placeholder set above stays (a stop name beats a
                        // corner; there's no board without a real stop listing anyway).
                        // 250 m, not 80: the OSM icon and Google's stop listing routinely sit on different
                        // corners of the junction (a real pair measured 89 m apart, past the old 80 m cut -
                        // device 2026-07-13). Nearest-wins keeps the wide radius safe. Name-first, then a bare
                        // proximity query - OSM and Google often name the same stop differently, so the
                        // name-keyed search can miss a listing that's right at the icon.
                        nearestLiveStop(results, location)
                            ?: runCatching { dataSource.searchOnce(transitHint, location) }.getOrNull()
                                ?.let { nearestLiveStop(it, location) }
                    } else {
                        // NAME AGREEMENT with the tapped label comes FIRST (user 2026-07-14: tapping a
                        // sushi restaurant in a strip mall opened the dessert shop two doors down). We
                        // searched for the tapped POI's own name, but the pick then ignored it: in a
                        // shared building Google's per-listing pins are loose enough that a NEIGHBOR
                        // can sit nearer the tapped icon than the business the icon belongs to, and the
                        // 35 m most-reviewed override (built for co-branded DUPLICATES of one business)
                        // cemented the wrong shop whenever the neighbor was more popular. So the pick
                        // pool is the listings whose name shares the tapped name's words; only when
                        // NOTHING agrees (a renamed or closed business) does the full result set - the
                        // old behavior - apply. Within the pool, nearest still wins and the clear-
                        // dominance override still promotes the rich profile of a true duplicate
                        // (a "SpeeDee Midas" tap matches both the SpeeDee and the Midas listings).
                        // A NON-TRANSIT tap must never resolve INTO a transit stop or a road junction
                        // (user 2026-09-18: a fuel station on a corner opened as the bus stop beside
                        // it). Google lists stops and intersections as places, they sit meters from the
                        // businesses on the same corner, and the pool below falls back to "everything"
                        // when no listing agrees by name - so the nearest answer, the stop, became the
                        // place. A stop is only ever the right answer for a tap that came FROM a stop,
                        // which the transit branch above already handles.
                        val answerable = results.filterNot { p ->
                            p.category?.let { isTransitCategory(it) || it.lowercase() in JUNCTION_CATEGORIES } == true
                        }
                        // Nothing agrees by name (a renamed or closed business): the old behavior was
                        // the nearest of everything, which is how a neighbor across the road could
                        // claim the tap. Keep it, but only on the same lot; past that the tapped label's
                        // own name and point stay, which for an open-data place still has its address,
                        // phone and hours.
                        // A PERMANENTLY CLOSED listing never beats a live one (user 2026-09-19: a
                        // chain store that had moved across the road kept resolving to its old,
                        // closed listing, which then hid the open pin for good). Google keeps the
                        // closed profile beside the live one for months; the live one is the answer
                        // whenever there is one.
                        val tappedKind = PoiIcons.groupFor(name, seed?.category ?: poiKind)
                        // THE ADDRESS, where both sides have one (user 2026-09-22: "are we gating by
                        // actual address?"). Distances alone cannot tell a station from the one
                        // across the junction, 40-80 m apart; the house number can. The tapped row's
                        // number (the open-data address, or the pack twin's) against the listing's:
                        // a clash rules the listing out of every fallback that has no name match and
                        // out of name matches beyond the lot, and an agreeing number wins on the lot.
                        // Either side without a number decides nothing.
                        val tappedHouse = com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.houseNumber(
                            _state.value.selected?.takeIf { isPlaceholder(it, placeholder) }?.address ?: seed?.address,
                        )
                        fun houseClash(p: Place): Boolean {
                            val a = tappedHouse ?: return false
                            val b = com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.houseNumber(p.address) ?: return false
                            return a != b
                        }
                        fun houseAgrees(p: Place) = tappedHouse != null && com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.houseNumber(p.address) == tappedHouse
                        // Words shared by three or more of the listings around the tap are the area's
                        // (a neighborhood, a mall, a landmark), generic for the comparison.
                        val localGeneric = com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.localGeneric(results.map { it.name })
                        // Only a name match within reach of the tap counts (user 2026-09-22: a pin named
                        // for the brand on the pumps agreed with seventeen of that brand's stations
                        // miles away, which kept every nearby fallback from running while the right
                        // listing, under the seller's own name, sat 11 m from the pin; the far ones
                        // were then dropped by the distance cap and the tap linked to nothing).
                        val agreeing = answerable.filter { it.location.distanceTo(location) <= BUSINESS_TAP_CAP_M }
                            .filter { it.location.distanceTo(location) <= SAME_LOT_M || !houseClash(it) }
                            .filter { p ->
                                com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.sameBusiness(
                                    name, tappedKind, p.name, PoiIcons.groupFor(p.name, p.category),
                                    com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.cityWords(p.address) + localGeneric,
                                )
                            }
                        // A label in another script than the app's answer (a Japanese map under an
                        // English phone) gets a second search in the script's own language when
                        // nothing agreed; see crossScriptCandidates.
                        val crossScript = if (agreeing.isEmpty()) crossScriptCandidates(name, location, searchQuery, tappedKind, localGeneric, uiLang) else emptyList()
                        // The tapped kind, found BESIDE the building the name found (user 2026-09-22:
                        // an open-data fuel row named for the site, "<Station> <Pizza counter>", sat
                        // out on the highway; the name search found the pizza counter inside the
                        // station and no gas listing, and the kind rule rightly refused the pizza).
                        // A listing of the tapped KIND on the same spot is the next best thing to a name
                        // match, and costs nothing: it is already in the results.
                        val sameKindNear = if (tappedKind == "default") emptyList() else answerable.filter {
                            it.location.distanceTo(location) <= NO_NAME_MATCH_M && PoiIcons.groupFor(it.name, it.category) == tappedKind &&
                                !houseClash(it)
                        }
                        var kindRescue: List<Place> = emptyList()
                        val pool = agreeing.ifEmpty { crossScript }
                            .ifEmpty { sameKindNear }
                            .ifEmpty {
                                if (tappedKind != "default") kindRescue = kindBesideAnchor(name, location, seed?.category ?: poiKind, tappedKind, answerable)
                                    .filterNot(::houseClash)
                                kindRescue
                            }
                            .ifEmpty { answerable.filter { it.location.distanceTo(location) <= NO_NAME_MATCH_M && !houseClash(it) } }
                            .let { p -> p.filter(::houseAgrees).ifEmpty { p } }
                            .let { p -> p.filterNot { it.permanentlyClosed }.ifEmpty { p } }
                        // THE SAME NAME BEATS A NEARER ONE (user 2026-09-18: tapping a supermarket
                        // opened the brand's fuel station, and tapping it opened a counter inside the
                        // store). `nameAgrees` is deliberately loose - it has to match "SpeeDee" to
                        // "SpeeDee Midas" - so a brand's other listings all qualify, and the pick was
                        // then whichever happened to sit nearest the tapped point. A listing whose name
                        // IS the tapped name is what the tap asked for; only when none exists does the
                        // looser pool decide. Store numbers are dropped so "SHOP #1561" still counts.
                        // ...but ONLY AMONG CANDIDATES ON THE SAME LOT (device 2026-09-18). The rule
                        // exists to separate a store from its own forecourt, which are metres apart;
                        // applied to the whole result set it instead preferred a listing with the
                        // exactly-matching name ANYWHERE over the business under the finger, because a
                        // brand's listing is often its name plus a word ("Starbucks Coffee Company" is
                        // not "Starbucks" once normalized). A tap on one landed on a branch 4 km away,
                        // which the distance cap then threw out, so the tap opened NOTHING while the
                        // right listing sat 6 m from it.
                        val local = pool.filter { it.location.distanceTo(location) <= SAME_LOT_M }
                        val exact = local.filter { com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.same(name, it.name) }
                        // AND THE SAME KIND BEATS THE SAME NAME (user 2026-09-18, second report: the
                        // store still opened as the fuel station). Some brands name their forecourt
                        // listing exactly what they name the store, so the exact-name filter keeps both
                        // and the nearest one wins - and the tapped feature's point is the parcel, which
                        // can sit nearer the pumps than the doors. The tapped feature knows what KIND of
                        // place it is (the tile's own class, or the basemap's), so a candidate of that
                        // kind is preferred over one that merely shares the name: a supermarket tap
                        // takes the supermarket, a fuel tap takes the fuel.
                        val tappedGroup = PoiIcons.groupFor(name, seed?.category ?: poiKind)
                        val sameKind = exact.filter { PoiIcons.groupFor(it.name, it.category) == tappedGroup }
                            .takeIf { tappedGroup != "default" }
                            .orEmpty()
                        val ranked = sameKind.ifEmpty { exact.ifEmpty { pool } }
                        val poolNearest = ranked.minByOrNull { it.location.distanceTo(location) }
                        // Which gate emptied the pool, and what the three nearest answers actually
                        // were. Counts and distances only.
                        tapWhy = "agree=" + answerable.count { nameAgrees(name, it.name, it.address) } +
                            " near60=" + answerable.count { it.location.distanceTo(location) <= NO_NAME_MATCH_M } +
                            " cross=" + crossScript.size + " kindNear=" + sameKindNear.size + " kind=" + kindRescue.size + " pool=" + pool.size + " exact=" + exact.size +
                            " local=" + local.size + " group=" + tappedGroup + " sameKind=" + sameKind.size +
                            " house=" + (tappedHouse ?: "-") + " clash=" + answerable.count(::houseClash) +
                            " nearest=[" + answerable.sortedBy { it.location.distanceTo(location) }.take(3)
                                .joinToString("; ") { it.name + " " + "%.0f".format(it.location.distanceTo(location)) + "m/" + (it.category ?: "-") } + "]"
                        val canonical = ranked
                            .filter { it.location.distanceTo(location) < 35.0 }
                            .maxByOrNull { it.reviewCount ?: 0 }
                        if (canonical != null && poolNearest != null &&
                            (canonical.reviewCount ?: 0) >= 2 * (poolNearest.reviewCount ?: 0) + 5
                        ) canonical else poolNearest
                    }
                    // The pick must be NEAR THE TAP (issue #429): a town label for Salem, Arkansas
                    // searched "Salem" and Google's nearest answer was Salem, Massachusetts, 1191 mi
                    // away, which then opened as the place. A settlement label may resolve within a
                    // town's radius, anything else within walking distance; farther than that the
                    // tap keeps the bare label at its own coordinates instead of a stranger.
                    val maxM = when {
                        transitHint != null -> Double.MAX_VALUE
                        poiKind?.lowercase() in SETTLEMENT_KINDS -> 30_000.0
                        else -> BUSINESS_TAP_CAP_M
                    }
                    val kept = pick?.takeIf { it.location.distanceTo(location) <= maxM }
                    val preCap = pick?.let { it.name + " " + "%.0f".format(it.location.distanceTo(location)) + "m" } ?: "none"
                    // WHY A TAP DID NOT LINK (user 2026-09-18: "more and more POIs that aren't
                    // linking"). Three very different causes look identical on screen - the search
                    // came back empty (a throttled session), nothing agreed by name or sat on the same
                    // lot (a tile row whose name or point is off), or the pick was dropped for being
                    // too far - and none of them left a trace. One line, no coordinates: the name is
                    // the map's own label and the rest are counts.
                    android.util.Log.d(
                        "MapTap",
                        "tapped='" + name + "' kind=" + (seed?.category ?: poiKind) +
                            " seeded=" + (seed != null) + " results=" + results.size +
                            " answerable=" + results.count { p ->
                                p.category?.let { isTransitCategory(it) || it.lowercase() in JUNCTION_CATEGORIES } != true
                            } +
                            " " + tapWhy + " beforeCap=" + preCap +
                            " picked=" + (kept?.name ?: "NOTHING") +
                            " at=" + (kept?.let { "%.0f".format(it.location.distanceTo(location)) + "m" } ?: "-") +
                            " cap=" + maxM.toInt() + "m" +
                            " ms=" + tSearch + "/" + (android.os.SystemClock.elapsedRealtime() - tTap)
                    )
                    kept to results
                }.getOrNull()
                // Google answers with the local-script name even under hl=en (a Hebrew title over an
                // English app's Latin pin, user 2026-09-15): keep the map's own label when it is in
                // the app language's script and Google's is not (core NameScript, unit-tested).
                val full = resolved?.first?.let { f -> host.fromHere(f.copy(name = com.lampp.nmaxconnect.feature.map.core.util.NameScript.prefer(uiLang, f.name, placeholder.name))) }
                // A star or a list entry kept from this label before its listing was known takes it
                // now. Only a live listing that agrees by name: the pick's last resorts (the nearest
                // thing on the lot) are good enough to show, not to write into what the user saved.
                if (full != null && full.isListing() && !full.permanentlyClosed && nameAgrees(placeholder.name, full.name, full.address)) {
                    host.linkKept(placeholder.id, placeholder.location, full)
                }
                // Remember the listing for an instant second tap, unless the session was still on the
                // slim flavor (no review count, no hours) and would pin a stripped listing for the
                // rest of the session. A later tap then resolves it again, fuller.
                if (full != null && seed != null && (full.reviewCount != null || full.hours.isNotEmpty())) {
                    rememberOpenPlaceLink(seed.id, full)
                }
                // Hide the open pin for a closed listing ONLY when Google has no live listing of that
                // name nearby: a closure is a correction, a move is not (the same 150 m rule the
                // ambient purge uses). Before this a slow session that surfaced the old profile
                // first buried a business that was open across the street.
                if (full != null && seed != null && full.permanentlyClosed &&
                    resolved.second.none { !it.permanentlyClosed && nameAgrees(name, it.name, it.address) && it.location.distanceTo(location) <= 150.0 }
                ) hideClosedOpenPlace(seed.id)
                if (full != null && isPlaceholder(_state.value.selected, placeholder)) {
                    // One update: the listing, the end of loading and the sheet identity together, so
                    // the open sheet recomposes once, in place.
                    _state.update {
                        it.copy(
                            selected = host.withListNote(full), placesHere = othersAt(full, resolved.second),
                            tapResolvingFor = null, sheetAlias = full.id to placeholder.id,
                        )
                    }
                    host.requestReviews(full)
                    // Photos and popular times are two more Chromium page loads; a beat later, so they
                    // do not land under the sheet's open animation together with the reviews scrape.
                    launch {
                        kotlinx.coroutines.delay(com.lampp.nmaxconnect.feature.map.core.util.Jitter.around(700))
                        if (_state.value.selected?.id != full.id) return@launch
                        host.fetchPhotos(full)
                        host.fetchPlaceDetails(full) // popular times + editorial/owner, like a search-result tap
                    }
                    host.rememberRecentPlace(SavedPlace.of(full))
                }
            } finally {
                stopResolving() // nothing resolved, an error, or a cancel: the label's own data shows
                // Still the tapped label after a real lookup: Google had nothing that matched.
                if (willResolve) _state.update {
                    if (isPlaceholder(it.selected, placeholder)) it.copy(tapUnlinkedFor = placeholder.id) else it
                }
            }
        }
    }

    /** Whether [cur] is still the tapped [placeholder]: the same id at the same point. Not full
     *  equality, because the sheet's placeholder is filled in from the offline packs while the
     *  lookup runs, and the filled-in copy is still the tap's own place. */
    fun isPlaceholder(cur: Place?, placeholder: Place): Boolean =
        cur != null && cur.id == placeholder.id && cur.location == placeholder.location

    /** The downloaded place packs' row for a tapped label: within 80 m and agreeing by name. */
    private suspend fun offlineTwin(name: String, at: LatLng): Place? = withContext(Dispatchers.IO) {
        runCatching { offlinePoiStore.near(at, 80.0, limit = 12) }.getOrDefault(emptyList())
            .firstOrNull { com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.same(name, it.name) || nameAgrees(name, it.name, it.address) }
    }

    /** How long a tapped place's sheet may show its loading skeleton before the label's own data
     *  shows anyway. A healthy lookup lands in well under 2 s. */
    private val TAP_RESOLVE_WATCHDOG_MS = 6_000L

    /** Does a Google [listing] name agree with the [tapped] basemap label? Word-set overlap on
     *  normalized tokens, needing the SHORTER name's words (capped at 2) to appear in the other:
     *  "Wild Wasabi Signature" agrees with "Wild Wasabi" (2 shared) but not "Belletreats Dessert"
     *  (0); "SpeeDee Midas" agrees with both the "SpeeDee" and "Midas" listings (a co-brand's
     *  duplicate profiles both stay in the pick pool). Single-character tokens are dropped so
     *  "&"/initials can't fake agreement. */

    /** How near a listing that does NOT agree with the tapped name may be and still become the
     *  place: the same lot, not the far side of the junction. */
    private val NO_NAME_MATCH_M = 60.0

    /** How far a tapped business's listing may be from the tapped point (issue #429). */
    private val BUSINESS_TAP_CAP_M = 1_500.0

    /** How far the "a listing named exactly what I tapped wins" rule may reach. It separates a
     *  store from its own forecourt, which share a lot, so it must not be able to prefer a branch
     *  across town over the business under the finger. Wider than [NO_NAME_MATCH_M] because a big
     *  store and its pumps can sit that far apart. */
    private val SAME_LOT_M = 120.0

    /**
     * The tap resolve's kind pass, for a tapped place whose NAME is the site's rather than the
     * listing's: the open-data row for a fuel station called "<Station> <Pizza counter>" while
     * Google lists the pumps as "<Brand> <Town>". The name search then finds only the other
     * business in the same building, which the kind rule refuses, and the tap linked to nothing.
     *
     * The name still says WHERE: the nearest listing that agrees by name, on the same lot as the
     * tap, is the anchor (the tap's own point when there is none). A search for the tapped kind
     * ([kindText]: the tile's category, "Gas station", or the basemap class) around it returns the
     * candidates, and the nearest one of the same icon group within [NO_NAME_MATCH_M] of the
     * anchor is kept. One extra request, only on a tap that would otherwise not link.
     */
    private suspend fun kindBesideAnchor(name: String, location: LatLng, kindText: String?, group: String?, answerable: List<Place>): List<Place> {
        val q = kindText?.trim()?.takeIf { it.length >= 3 } ?: return emptyList()
        val anchor = answerable
            .filter { nameAgrees(name, it.name, it.address) && it.location.distanceTo(location) <= SAME_LOT_M }
            .minByOrNull { it.location.distanceTo(location) }
        val center = anchor?.location ?: location
        val hits = runCatching { dataSource.searchOnce(q, center) }.getOrDefault(emptyList())
        return hits
            .filter { p ->
                !p.permanentlyClosed && p.location.distanceTo(center) <= NO_NAME_MATCH_M &&
                    PoiIcons.groupFor(p.name, p.category) == group &&
                    p.category?.let { isTransitCategory(it) || it.lowercase() in JUNCTION_CATEGORIES } != true
            }
            .sortedBy { it.location.distanceTo(center) }
            .take(1)
    }

    /** Google categories that are map FURNITURE, never the answer to tapping a business. */
    private val JUNCTION_CATEGORIES = setOf("intersection", "junction", "crossroads", "road", "highway")

    /** The shared same-business rule (`core/util/PlaceNames`, 2026-09-21): descriptor tails, spelling
     *  variants and agreeing identifying words count, shared generic words do not. The town out of
     *  the listing's address is generic for the comparison, so "FIT House Davis" is "FIT House". */

    /**
     * The tap resolve's second pass when nothing agreed by name and the tapped label is written in
     * a script Google answers differently under the app's language: a Japanese label against an
     * English-localized reply reads "東京ミッドタウン" against "Tokyo Midtown", and no name rule
     * bridges that (Tokyo, 2026-09-22: 19% of Google's places linked to the archive under hl=en,
     * 32% under hl=ja, and the tap has only the label). The same search runs in the script's own
     * language ([NameScript.scriptLanguage]), the listings that agree are kept, and the nearest
     * one's English-localized copy is fetched by its own name so the sheet keeps the app language's
     * category and hours; the copy replaces it when the feature ids match, else the foreign
     * listing stands. Two requests at most, only on a cross-script miss.
     */
    private suspend fun crossScriptCandidates(name: String, location: LatLng, query: String, tappedKind: String?, localGeneric: Set<String>, uiLang: String): List<Place> {
        val hl = com.lampp.nmaxconnect.feature.map.core.util.NameScript.scriptLanguage(name, location.lat, location.lng) ?: return emptyList()
        if (com.lampp.nmaxconnect.feature.map.core.util.NameScript.sameLanguage(hl, uiLang)) return emptyList()
        val foreign = runCatching { dataSource.searchOnce(query, location, lang = hl) }.getOrDefault(emptyList())
        val agreeing = foreign.filter { p ->
            p.category?.let { isTransitCategory(it) || it.lowercase() in JUNCTION_CATEGORIES } != true &&
                com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.sameBusiness(
                    name, tappedKind, p.name, PoiIcons.groupFor(p.name, p.category),
                    com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.cityWords(p.address) + localGeneric,
                )
        }
        if (agreeing.isEmpty()) return emptyList()
        val best = agreeing.minByOrNull { it.location.distanceTo(location) }!!
        val localized = runCatching { dataSource.searchOnce(best.name, best.location) }.getOrDefault(emptyList())
        return agreeing.map { f -> localized.firstOrNull { it.featureId != null && it.featureId == f.featureId } ?: f }
    }

    internal fun nameAgrees(tapped: String, listing: String?, address: String? = null): Boolean =
        com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.agree(tapped, listing, com.lampp.nmaxconnect.feature.map.core.util.PlaceNames.cityWords(address))

    /** Other Google listings essentially at the same spot as [place] (within ~40 m) —
     *  e.g. a co-branded shop's duplicate profile, or a different unit at the address.
     *  Drawn from search results we already have, so it's free; empty for a place
     *  with nothing co-located. Powers the "Also here" section of the place sheet. */

    /** The street line of an address ("239 G St" out of "239 G St, Davis, CA 95616"),
     *  normalized and with any suite/unit/floor dropped, so two listings in the same
     *  building match even if one carries "Ste A". Null when there's no usable line. */
    private fun streetKey(addr: String?): String? {
        val line = addr?.substringBefore(",")?.lowercase()?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return line
            .replace(Regex("\\s+(ste|suite|unit|apt|apartment|bldg|building|fl|floor|#).*$"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .takeIf { it.isNotBlank() }
    }

    /** Other Google listings genuinely AT [place]'s address — same street line (the
     *  common case), or, when an address is missing, the same building footprint
     *  (tight radius). Pure proximity was too loose: a shop across the street is well
     *  within 40 m but is NOT "also at this location". */
    fun othersAt(place: Place, candidates: List<Place>): List<Place> {
        val key = streetKey(place.address)
        return candidates.filter { c ->
            val notSelf =
                if (c.featureId != null && place.featureId != null) c.featureId != place.featureId
                else c.name != place.name
            if (!notSelf) return@filter false
            val ck = streetKey(c.address)
            val dist = c.location.distanceTo(place.location)
            if (key != null && ck != null) ck == key && dist < 60.0 // same address + sanity radius
            else dist < 15.0 // no address to compare → same footprint only
        }.take(6)
    }

    /** Long-press the map (or a building) → drop a pin and reverse-geocode it
     *  to an address, like Google's press-and-hold. */
    fun onMapLongPress(location: LatLng) {
        // Dead during a live drive, same as onPoiTap: building/unnamed-POI taps route here too,
        // and an invisible dropped pin surfacing after the drive read as a ghost selection.
        if (_state.value.navigating) return
        // "Choose on map" is active → a long-press sets that endpoint directly (the quick half of the
        // crosshair flow) instead of dropping a destination pin.
        val pick = _state.value.pickOnMap
        if (pick != null) {
            scope.launch {
                val place = runCatching { dataSource.reverseGeocode(location) }.getOrNull()
                    ?: Place(id = "pin:${location.lat},${location.lng}", name = appContext.getString(R.string.mapvm_dropped_pin), location = location)
                host.applyMapPick(pick, place)
            }
            return
        }
        // While planning a trip, a long-press means "route THROUGH here": grab an arbitrary point and
        // add it as a via-stop (then the route reroutes through it). This is the manual way to steer a
        // route around an area/camera - Google's keyless directions and OSRM can't be told "avoid this
        // region", but a hand-placed waypoint forces the detour. The point itself is what matters, so
        // the stop sits at the exact spot pressed; the reverse-geocode only names it.
        if (_state.value.directionsOpen && !_state.value.pickingOrigin && !_state.value.pickingDest && !_state.value.pickingStop) {
            // Only when the chooser is MINIMIZED to its Start bar and the steps viewer is closed
            // (user 2026-07-15). Plain building/unnamed-POI taps funnel into this handler too, so
            // with the full picker (or the step list) covering the map, a stray tap on the visible
            // strip of map silently added a stop and rerouted the trip. Minimized, the map is the
            // primary surface and routing through a pressed point is plausibly deliberate. A
            // suppressed press does nothing at all: dropping a pin instead would load a place
            // sheet invisibly under the chooser (the ghost-selection class of bug).
            if (_state.value.showSteps || !host.directionsMinimized) return
            scope.launch {
                val geo = runCatching { dataSource.reverseGeocode(location) }.getOrNull()
                val stop = (geo ?: Place(id = "pin:${location.lat},${location.lng}", name = appContext.getString(R.string.mapvm_dropped_pin), location = location))
                    .copy(location = location)
                host.addStop(stop)
                // No flash banner: the route refetch that addStop triggers resets `status` a beat later
                // anyway (the banner blinked for a few frames, user 2026-07-13), and the stop appearing in
                // the chooser + the route redrawing through it IS the feedback.
            }
            return
        }
        host.cancelReviews() // a pin never fetches reviews — free the old scrape's WebView/mutex
        _state.update {
            it.copy(
                selected = Place(id = "pin:${location.lat},${location.lng}", name = appContext.getString(R.string.mapvm_dropped_pin), location = location),
                // Frame the PIN, not the last named place. Every other selection path sets center
                // to the picked location; this one didn't, so the sheet-lift camera re-framed on
                // the stale center (the previously selected store/home) and the map jumped THERE
                // when you dropped a pin (dpad-map user report 2026-07-16, reproduced upstream).
                center = location, centerZoom = null,
                results = emptyList(),
                resultsCollapsed = false,
                showSearchThisArea = false,
                placesHere = emptyList(),
                reviews = emptyList(),
                // A dropped pin never fetches reviews OR photos, and the previous place's in-flight
                // fetches complete behind feature-id gates that no longer match — so any stale
                // loading flag would show (shimmer tiles on a bare road / a spinning review row)
                // FOREVER. Clear them all, like the POI-tap block does.
                reviewsLoading = false,
                reviewsFound = 0,
                photosLoading = false,
                loadingDetails = false,
                pickingOrigin = false, pickingDest = false,
                pickingStop = false,
            )
        }
        scope.launch {
            val place = runCatching { dataSource.reverseGeocode(location) }.getOrNull()
            if (place != null && _state.value.selected?.location == location) {
                _state.update { it.copy(selected = place) }
            }
        }
    }

    /** Tap on a house-number LABEL (the map's own `addr:housenumber` or the address overlay's
     *  `number`). Unlike a long-press we KNOW the number the user aimed at, so we LEAD the pin with
     *  that exact number and use the reverse geocode (Nominatim) only for the street/city, since a
     *  reverse geocode can snap to a neighbor (tapped 1020, got 1040), which is exactly the "doesn't
     *  snap to the house number" complaint. Nothing here asks Google (the old "a real business at
     *  the spot wins" branch dated from Google's reverse geocode and was removed 2026-09-25). */
    fun onAddressLabelTap(number: String, location: LatLng, tileStreet: String? = null) {
        if (_state.value.navigating) return // dead during a live drive, like onPoiTap
        if (_state.value.pickOnMap != null) { onMapLongPress(location); return } // pick-mode reuses the endpoint flow
        // While planning a trip, a tapped house number behaves like any other pressed point:
        // route-through-here when the chooser is minimized, suppressed otherwise (the gate lives
        // in onMapLongPress). Selecting the address here instead set `selected` under the open
        // chooser - an invisible sheet that popped up when the chooser closed.
        if (_state.value.directionsOpen && !_state.value.pickingOrigin && !_state.value.pickingDest && !_state.value.pickingStop) {
            onMapLongPress(location); return
        }
        host.cancelReviews()
        val id = "addr:$number@${location.lat},${location.lng}"
        val immediate = Place(id = id, name = number, location = location)
        _state.update {
            it.copy(
                selected = immediate,
                results = emptyList(),
                resultsCollapsed = false,
                showSearchThisArea = false,
                placesHere = emptyList(),
                reviews = emptyList(),
                reviewsLoading = false,
                reviewsFound = 0,
                photosLoading = false,
                loadingDetails = false,
                pickingOrigin = false, pickingDest = false,
                pickingStop = false,
            )
        }
        scope.launch {
            val geo = runCatching { dataSource.reverseGeocode(location) }.getOrNull()
            val place = when {
                geo == null -> immediate.copy(address = number)
                else -> {
                    val base = geo.address ?: geo.name
                    if (base.any { it.isLetter() }) {
                        // Strip any house number the reverse-geocode led with, then prepend the tapped one.
                        val rest = base.replaceFirst(Regex("^\\s*\\d+\\S*\\s+"), "")
                        // Street veto (issue #231): the tapped number is authoritative, but the
                        // STREET came from the reverse geocode, which snaps to the nearest
                        // addressable point - around a corner that is routinely a different road,
                        // composing "right number, wrong street". When the map's own road under
                        // the label disagrees (normalized so Ave/Avenue line up), the tile street
                        // wins and the geocode keeps only the locality tail.
                        val street = rest.substringBefore(',').trim()
                        val tail = rest.substringAfter(',', "").let { t -> if (t.isBlank()) "" else ",$t" }
                        // Round two (issue #231, 2026-09-14): the veto only applies when the geocode
                        // snapped to a DIFFERENT number. When Nominatim answers with the tapped
                        // number itself, its road is that address node's own street and wins; the
                        // veto had been moving a side-street house onto the bigger road drawn
                        // beside it.
                        val geoNumber = base.trim().takeWhile { !it.isWhitespace() }
                        val sameNumber = geoNumber.equals(number.trim(), ignoreCase = true)
                        val fixed = if (
                            !sameNumber &&
                            !tileStreet.isNullOrBlank() &&
                            com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore.normalizeStreet(street) !=
                            com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore.normalizeStreet(tileStreet)
                        ) "$tileStreet$tail" else rest
                        val addr = "$number $fixed"
                        immediate.copy(name = addr.substringBefore(",").trim(), address = addr)
                    } else immediate.copy(address = number)
                }
            }
            if (_state.value.selected?.id == id) _state.update { it.copy(selected = place) }
        }
    }

    /** A tapped Transitous stop icon: open a lightweight place at the stop - no Google resolution,
     *  no name correlation. */
    fun onTransitStopTap(stop: com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.MapStop) {
        if (_state.value.navigating) return // dead during a live drive, like onPoiTap
        val placeholder = Place(
            id = "gtfs:${stop.stopId}",
            name = stop.name,
            location = com.lampp.nmaxconnect.feature.map.core.model.LatLng(stop.lat, stop.lon),
            category = "Bus stop",
        )
        host.cancelReviews()
        _state.update {
            it.copy(
                selected = placeholder,
                results = emptyList(),
                center = placeholder.location,
                placesHere = emptyList(),
                reviews = emptyList(),
                reviewsLoading = false,
                reviewsFound = 0,
                loadingDetails = false,
                photosLoading = false,
                pickingOrigin = false, pickingDest = false,
                pickingStop = false,
                directionsOpen = false,
            )
        }
    }
}
