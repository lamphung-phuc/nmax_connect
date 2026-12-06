package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.feature.map.core.data.MapDataSource
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.AMBIENT_ONSCREEN_CAP
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.CIVIC_GROUPS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.ambientCap
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Ambient browse POIs, their in-memory and disk LRU cache, neighbor prefetch and POI preference
 * refresh, split out of [MapViewModel].
 */
internal class MapAmbientController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val dataSource: MapDataSource,
    private val host: Host,
) {
    interface Host {
        val viewport: DoubleArray?
        val mapCenter: LatLng?
        fun offlineNow(): Boolean
        fun refreshPlacesOverlays()
    }

    /** Re-evaluate the ambient POIs for whatever the map is currently showing. Used when returning to
     *  the bare map without a camera move (e.g. closing a place). No-op if there's no viewport yet, and
     *  [maybeLoadAmbientPois] keeps its own gates (skips while results/nav/a place are up, only refetches
     *  on a real pan/zoom). */

    /** Ambient pool minus parks/schools/civic when that toggle is off (user 2026-07-15) -
     *  filtered IN STATE (not display-side) so the map layer's tap indices stay aligned with
     *  state.ambientPois. */
    private fun civicFiltered(list: List<com.lampp.nmaxconnect.feature.map.core.model.Place>): List<com.lampp.nmaxconnect.feature.map.core.model.Place> =
        if (com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.showCivic.value) list
        else list.filter { PoiIcons.groupFor(it.name, it.category) !in CIVIC_GROUPS }

    /** POI prefs changed in Settings: drop the current pool/stops and re-resolve for the view,
     *  so toggles act immediately instead of on the next pan. */
    fun onPoiPrefsChanged() {
        lastAmbientCenter = null
        if (!com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.showTransit.value && _state.value.transitStops.isNotEmpty()) {
            _state.update { it.copy(transitStops = emptyList()) }
        }
        refreshAmbientForCurrentView()
        // The open places layer is driven by its own state, so the switch has to reach it here or
        // it would only take effect on the next camera idle (issue #597).
        host.refreshPlacesOverlays()
    }

    fun refreshAmbientForCurrentView() {
        val vp = host.viewport ?: return
        val c = host.mapCenter ?: LatLng((vp[0] + vp[2]) / 2, (vp[1] + vp[3]) / 2)
        val radius = c.distanceTo(LatLng(vp[2], vp[3]))
        maybeLoadAmbientPois(c, vp[4], radius)
    }

    private var ambientJob: Job? = null
    private var lastAmbientCenter: LatLng? = null
    private var lastAmbientSpan = 9000.0 // span of the last completed ambient fetch (m)
    private var lastAmbientZoom = 0.0

    // LRU (most-recent last, cap 16) of recent ambient fetches — revisiting ANY of the last ~16 areas
    // repaints POIs INSTANTLY (the ~2 s Google floor only hits genuinely-new areas), with no empty-map
    // gap or OSM-POI "small then pop bigger" flash. Entries expire after 30 min so a closed shop doesn't
    // linger all session. Entries carry the fetch SPAN so the hit test knows how far the data reaches.
    private data class AmbientEntry(
        val center: LatLng,
        val spanM: Double,
        val places: List<com.lampp.nmaxconnect.feature.map.core.model.Place>,
        val atMs: Long,
    )
    private val ambientCache = ArrayDeque<AmbientEntry>()

    // How long a completed fetch is served AS-IS for views it covers (no refetch). Short on
    // purpose: it only needs to absorb the tap-a-POI-and-close camera shift, not stand in for
    // the moved-gate's refresh loop.
    private val AMBIENT_FRESH_MS = 3 * 60_000L

    private fun cacheAmbient(center: LatLng, spanM: Double, places: List<com.lampp.nmaxconnect.feature.map.core.model.Place>) {
        ambientCache.removeAll { it.center.distanceTo(center) < 400.0 } // replace a near-duplicate area
        ambientCache.addLast(AmbientEntry(center, spanM, places, android.os.SystemClock.elapsedRealtime()))
        while (ambientCache.size > 32) ambientCache.removeFirst()
        persistAmbientCache()
    }

    // ---- Ambient cache on DISK: browsed areas paint instantly for WEEKS, online or not. ----
    // Slim rows via :core's AmbientDiskCache codec (the app stays out of kotlinx.serialization),
    // newest 32 areas x 200 places (~1 MB), debounced writes; entries older than 14 days drop at
    // load. WRITE-THROUGH: caching never skips a fetch the moved-gate would make - the store is
    // populated as a side effect of normal browsing and every live result overwrites its area, so
    // being online keeps it current for free. It only DECIDES anything when the network can't
    // answer (cold launch, offline): then the dots come from here, and the live layer (the place
    // sheet's details fetch) remains the truth for hours / closed status when tapped.
    private fun ambientDiskFile() = java.io.File(appContext.filesDir, "ambient_cache.json")
    private var ambientPersistJob: Job? = null

    private fun persistAmbientCache() {
        ambientPersistJob?.cancel()
        // Snapshot on the caller (main) thread: the deque is main-only, and reading it from
        // the IO worker raced cacheAmbient's mutations (a prefetch landing while a persist
        // read = ConcurrentModificationException; review 2026-07-11).
        val snapshot = ambientCache.toList()
        ambientPersistJob = scope.launch(Dispatchers.IO) {
            delay(2000) // debounce a pan session into one write
            val nowElapsed = android.os.SystemClock.elapsedRealtime()
            val nowWall = System.currentTimeMillis()
            val entries = snapshot.takeLast(32).map { e ->
                com.lampp.nmaxconnect.feature.map.core.data.AmbientCachedArea(
                    e.center.lat, e.center.lng, nowWall - (nowElapsed - e.atMs),
                    e.places.take(200).map { com.lampp.nmaxconnect.feature.map.core.data.AmbientCachedPlace.of(it) },
                    spanM = e.spanM,
                )
            }
            runCatching {
                val tmp = java.io.File(appContext.filesDir, "ambient_cache.json.tmp")
                tmp.writeText(com.lampp.nmaxconnect.feature.map.core.data.AmbientDiskCache.encode(entries))
                tmp.renameTo(ambientDiskFile())
            }.onSuccess {
                android.util.Log.d("MapAmbient", "persisted ${entries.size} areas, ${entries.sumOf { it.places.size }} places")
            }.onFailure { android.util.Log.d("MapAmbient", "persist FAILED: $it") }
        }
    }

    fun loadAmbientCacheFromDisk() {
        scope.launch(Dispatchers.IO) {
            val entries = runCatching { ambientDiskFile().readText() }.getOrNull()
                ?.let { com.lampp.nmaxconnect.feature.map.core.data.AmbientDiskCache.decode(it) } ?: run {
                android.util.Log.d("MapAmbient", "disk load: no file / decode failed")
                return@launch
            }
            val nowWall = System.currentTimeMillis()
            val nowElapsed = android.os.SystemClock.elapsedRealtime()
            // places.isNotEmpty(): drop areas an offline empty-success poisoned before the
            // empty-pool guard existed - a blank area can only ever paint a blank map.
            val fresh = entries.filter { it.places.isNotEmpty() && nowWall - it.atWallMs < 14 * 24 * 3600_000L }
            android.util.Log.d("MapAmbient", "disk load: ${entries.size} areas, ${fresh.size} fresh")
            if (fresh.isEmpty()) return@launch
            val loaded = fresh.map { e ->
                // Backdated past the fresh-skip window: disk entries repaint instantly but MUST
                // NOT satisfy the fresh-and-covering no-refetch path - they are paint-then-refine
                // (a day-old pool trusted for even 3 minutes would hide the slim-flavor heal and
                // any overnight closures on the first view).
                AmbientEntry(LatLng(e.lat, e.lng), e.spanM, e.places.map { it.toPlace() }, nowElapsed - AMBIENT_FRESH_MS)
            }
            // Main-thread hop: the cache deque is only ever touched from the main dispatcher.
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (ambientCache.isEmpty()) loaded.forEach { ambientCache.addLast(it) }
            }
        }
    }

    /** Freshest non-stale cached fetch whose center is within ~900 m of [center], re-centered so its
     *  distances are correct for the new view. Null if nothing recent+near is cached. */
    private fun cachedAmbientNear(center: LatLng): AmbientEntry? {
        val now = android.os.SystemClock.elapsedRealtime()
        // SPAN-AWARE hit: a fetch covers spanM around its center (3.5-9 km), so any view whose
        // center sits well inside that area can repaint from it. The old fixed 900 m radius
        // missed most legitimate revisits (zoom-out-and-back, pan-away-and-return) and forced
        // a full ~2-4 s Google refetch - the P9 "POIs don't stick around" report (2026-07-11).
        return ambientCache
            .filter { it.places.isNotEmpty() && now - it.atMs < 30 * 60_000L && it.center.distanceTo(center) < it.spanM * 0.45 }
            .minByOrNull { it.center.distanceTo(center) }
    }

    /** Warm the ambient LRU for the four neighboring view-sized areas (N/S/E/W at ~0.9 of the
     *  span) so a pan in any direction repaints instantly from cache. Gated HARD: bare map only,
     *  UNMETERED network only (this is real extra traffic: 4 more fan-outs), skips areas already
     *  cached, sequential (never bursts 52 parallel requests at Google), one round per fetch. */
    private var prefetchJob: Job? = null
    private fun prefetchAmbientNeighbors(center: LatLng, span: Double, zoom: Double) {
        if (zoom < 14.5) return // wide views cover the neighbors already
        // Google-only mode only (2026-09-23): four neighbors x the category fan-out is ~60 requests
        // to Google per settle for areas nobody has panned to yet. With Map's own places layer
        // drawing (Map data, Both) the neighbors already paint instantly from the archive.
        if (com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.openPlaces) return
        val cm = appContext.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return
        if (!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            val dLat = span * 0.9 / 111_320.0
            val dLng = dLat / kotlin.math.cos(Math.toRadians(center.lat)).coerceAtLeast(0.2)
            val neighbors = listOf(
                LatLng(center.lat + dLat, center.lng), LatLng(center.lat - dLat, center.lng),
                LatLng(center.lat, center.lng + dLng), LatLng(center.lat, center.lng - dLng),
            )
            for (n in neighbors) {
                delay(com.lampp.nmaxconnect.feature.map.core.util.Jitter.around(700)) // spread the extra load; a real pan cancels via ambientJob's own churn
                val cur = _state.value
                if (cur.navigating || cur.results.isNotEmpty() || cur.selected != null) return@launch
                if (cachedAmbientNear(n) != null) continue
                val res = runCatching { dataSource.nearbyPlaces(n, span) }.getOrNull() ?: continue
                if (res.isNotEmpty()) cacheAmbient(n, span, res)
            }
        }
    }

    /**
     * Ambient Google POIs: on a bare, zoomed-in browse map, fetch the prominent Google places for
     * the visible area and show them as category dots — so Google-only spots (not in the OSM
     * basemap) appear without searching. The query viewport TRACKS the map zoom (zoom in → tighter
     * box → denser, more local results, like Google), and the dots are CLEARED when you zoom out
     * past neighborhood level (they'd be sparse + cluttered over a huge area). Tightly gated:
     * bare map only (no results / open place / nav / replay), debounced, re-queried on a real pan
     * OR zoom change.
     */
    fun maybeLoadAmbientPois(center: LatLng, zoom: Double, viewRadiusMeters: Double = 0.0, settled: Boolean = false) {
        val s = _state.value
        // "Both" places setting with the open layer covering the view: Google is a top-up, not the
        // paint, so nothing (not even the cache) goes on the map until the view has properly
        // settled. One fetch at the end of a pan across town instead of one per flick, and by
        // then the open tiles are loaded, which the map needs to drop the overlap.
        if (!settled && com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.openPlaces && s.placesOverlays.isNotEmpty() && com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.showPois.value) {
            ambientJob?.cancel()
            ambientJob = scope.launch {
                delay(1500)
                maybeLoadAmbientPois(center, zoom, viewRadiusMeters, settled = true)
            }
            return
        }
        // "Show places on the map" master switch (user 2026-07-15): off = clean basemap, only
        // searched results draw. Clear whatever is up so flipping the toggle acts immediately.
        // The open places layer owns the dots where it covers the view (2026-09-14): no Google
        // fan-out at all, the map draws the baked tiles, Google is asked only when a place is tapped.
        // In the "both" setting the layer still draws the map, and the fan-out below runs once the
        // view has properly settled to fill in what the open data lacks (the map drops the overlap).
        if (!com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.showPois.value || (com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.openPlacesOnly && s.placesOverlays.isNotEmpty())) {
            ambientJob?.cancel()
            lastAmbientCenter = null
            com.lampp.nmaxconnect.feature.map.ui.map.AmbientStability.reset()
            if (s.ambientPois.isNotEmpty() || s.ambientCoversView) {
                _state.update { it.copy(ambientPois = emptyList(), ambientCoversView = false) }
            }
            return
        }
        if (s.navigating || s.results.isNotEmpty() || s.selected != null) return
        // Zoomed out past neighborhood level → drop the dots (and let the OSM POIs come back).
        if (zoom < 14.0) {
            ambientJob?.cancel()
            lastAmbientCenter = null
            com.lampp.nmaxconnect.feature.map.ui.map.AmbientStability.reset()
            if (s.ambientPois.isNotEmpty() || s.ambientCoversView) {
                _state.update { it.copy(ambientPois = emptyList(), ambientCoversView = false) }
            }
            return
        }
        // Coverage check EVERY settle (cheap): the OSM basemap POIs hide only while the view is
        // truly inside the fetched ambient area — outside it they stay, so the map is never
        // iconless past the fetch's ~3.5-9 km span. Fresh fetches below re-tighten this.
        run {
            val covers = s.ambientPois.isNotEmpty() &&
                (lastAmbientCenter?.let { it.distanceTo(center) < lastAmbientSpan * 0.35 } == true) &&
                viewRadiusMeters <= lastAmbientSpan * 0.55
            if (covers != s.ambientCoversView) _state.update { it.copy(ambientCoversView = covers) }
        }
        // Re-query only on a real pan or a real zoom change (not every settle).
        val moved = lastAmbientCenter?.let { it.distanceTo(center) >= 180.0 } ?: true
        val zoomed = abs(zoom - lastAmbientZoom) >= 0.8
        if (!moved && !zoomed && s.ambientPois.isNotEmpty()) return
        // A real pan or zoom: the view the painted ranking was frozen for is gone, so rank the new
        // one from scratch (AmbientStability).
        com.lampp.nmaxconnect.feature.map.ui.map.AmbientStability.reset()
        ambientJob?.cancel()
        prefetchJob?.cancel() // the old neighborhood's warm-up is moot once the view moved
        // Span ≈ viewport height: ~9 km at z14 down to ~3.5 km zoomed in (kept ≥3.5 km — tighter
        // than that returns FEWER local hits, per the live calibration).
        val span = (9000.0 / 2.0.pow(zoom - 14.0)).coerceIn(3500.0, 9000.0)
        // Any recent nearby fetch cached (e.g. an area you already visited this session)? Repaint it
        // INSTANTLY so there's no empty→OSM-POI flash→ambient "small then pop bigger" while the network
        // fetch below runs; the fetch then refines it. UNCONDITIONAL on purpose (2026-07-11): the old
        // empty-only gate meant panning BACK to a cached area kept the PREVIOUS area's dots (non-empty,
        // but filtered to nothing in this view) and never consulted the cache - a bare map for the whole
        // refetch, the P9 "tap a POI / pan back and everything is gone" report. The hit is by definition
        // the best-known data for THIS center; the fetch below still refines it.
        cachedAmbientNear(center)?.let { entry ->
            val cached = entry.places.map { it.copy(distanceMeters = center.distanceTo(it.location)) }
            _state.update {
                it.copy(ambientPois = withRecentlyViewed(civicFiltered(keepAmbientForView(cached, viewRadiusMeters, zoom))), ambientClosed = cached.filter { p -> p.permanentlyClosed })
            }
            // A FRESH fetch that still COVERS this view is served as-is, no network refetch
            // (user 2026-07-15): tapping a POI shifts the camera enough to trip the moved-gate,
            // so closing the sheet re-fetched the SAME area seconds later - and Google's ranking
            // jitters between identical requests, so the replace randomly swapped/dropped a few
            // icons ("the ones around it disappear then reload"). Same-area data seconds apart
            // is not fresher, just different. Coverage = the ambientCoversView predicate; the
            // window is short so lingering somewhere still refreshes on the next real pan.
            val fresh = android.os.SystemClock.elapsedRealtime() - entry.atMs < AMBIENT_FRESH_MS
            val covers = entry.center.distanceTo(center) < entry.spanM * 0.35 &&
                viewRadiusMeters <= entry.spanM * 0.55
            if (fresh && covers) {
                lastAmbientCenter = entry.center
                lastAmbientZoom = zoom
                lastAmbientSpan = entry.spanM
                if (!_state.value.ambientCoversView) _state.update { it.copy(ambientCoversView = true) }
                return
            }
        }
        // OFFLINE the fan-out is thirteen requests that cannot succeed. The cache repaint above
        // still runs, so an area visited earlier keeps its dots; only the network is skipped.
        // Cleanly offline these fail fast and cost little, but the case that actually burns the
        // radio is a FLAKY link, where every one of them hangs to the call timeout.
        if (host.offlineNow()) return
        ambientJob = scope.launch {
            delay(300) // brief settle so a flick doesn't scrape — but snappy
            // PROGRESSIVE paint: the fan-out streams its accumulated pool as category terms
            // land, so first dots show ~1 s in instead of waiting for the slowest request
            // (the tail was most of the perceived wait; user 2026-07-11). Each partial passes
            // the same bare-map gates as the final.
            fun bareMap(): Boolean {
                val cur = _state.value
                return !(
                    cur.navigating || cur.results.isNotEmpty() || cur.selected != null
                    )
            }
            // A canceled fetch's SLOW straggler must not paint: the fan-out children have no
            // suspension point between the blocking HTTP call and the merge, so they outlive
            // cancel() long enough to fire onPartial for the OLD center - and the moved-gate
            // would then hold the wrong dots on screen (review 2026-07-11). Gate every paint
            // on this launch still being the live one.
            val self = kotlin.coroutines.coroutineContext[Job]
            fun live() = self?.isActive == true
            val res = runCatching {
                dataSource.nearbyPlaces(center, span) { partial ->
                    if (live() && bareMap()) {
                        _state.update { cur ->
                            // A partial never SHRINKS what's painted: after a cache repaint the
                            // early pool is leaner than the rich cached set, and letting it
                            // replace blinked most dots off then back (2026-07-11). The final
                            // ranked pool below always replaces outright.
                            val kept = keepAmbientForView(partial, viewRadiusMeters, zoom)
                            if (kept.size >= cur.ambientPois.size) cur.copy(ambientPois = withRecentlyViewed(civicFiltered(kept))) else cur
                        }
                    }
                }
            }.getOrNull()
            // STALE-IF-ERROR: a thrown fetch is null, but OFFLINE usually is not - each fan-out
            // term swallows its network error into an empty list, so no-network comes back as an
            // EMPTY SUCCESS. Both mean the same thing here: Google did not answer. Treat them
            // identically, because caching/painting the empty "result" poisoned the durable store
            // with a blank area and wiped the painted dots (device-caught 2026-07-17: the store
            // dropped 1800 -> 1600 places after one airplane-mode pan). Serve the freshest
            // covering store entry regardless of age if nothing is painted - week-old dots beat a
            // bare map, and the sheet's live details fetch stays the truth for anything actually
            // opened. lastAmbientCenter stays unset so the next settle retries the network.
            if (res.isNullOrEmpty()) {
                if (live() && bareMap() && _state.value.ambientPois.isEmpty()) {
                    val hit = ambientCache
                        .filter { it.places.isNotEmpty() && it.center.distanceTo(center) < it.spanM * 0.45 }
                        .maxByOrNull { it.atMs }
                    android.util.Log.d("MapAmbient", "no answer (null/empty); stale-if-error hit=${hit != null} cacheSize=${ambientCache.size}")
                    hit?.let { e ->
                        val rec = e.places.map { p -> p.copy(distanceMeters = center.distanceTo(p.location)) }
                        _state.update { it.copy(ambientPois = withRecentlyViewed(civicFiltered(keepAmbientForView(rec, viewRadiusMeters, zoom)))) }
                    }
                }
                return@launch
            }
            if (!live()) return@launch
            lastAmbientCenter = center
            lastAmbientZoom = zoom
            lastAmbientSpan = span
            cacheAmbient(center, span, res)
            // Re-check we're still on the bare map — the user may have searched/opened a place while we fetched.
            if (!bareMap()) return@launch
            // A completed live fan-out is definitive proof of connectivity - heal a stale offline
            // flag here too (same rule the search path applies).
            _state.update {
                it.copy(ambientPois = withRecentlyViewed(civicFiltered(keepAmbientForView(res, viewRadiusMeters, zoom))), ambientClosed = res.filter { p -> p.permanentlyClosed }, ambientCoversView = true, offline = false)
            }
            // Idle now: quietly warm the four NEIGHBOR areas into the LRU so panning one screen
            // over paints instantly (unmetered connections only - it's ~4 extra fan-outs).
            prefetchAmbientNeighbors(center, span, zoom)
        }
    }

    /** The place the user just had OPEN (sheet since dismissed), pinned into ambient paints for a couple of minutes so
     *  the tapped icon can't vanish on back-out. The zoom-tiered cap made this visible: the
     *  close-triggered repaint re-cuts to top-N by prominence and Google's ranking jitters between
     *  identical requests, so a mid-tier place near the cap boundary randomly lost its slot. */
    var recentlyViewed: com.lampp.nmaxconnect.feature.map.core.model.Place? = null
    var recentlyViewedAtMs = 0L

    /** A live details fetch confirmed [p] permanently closed: flip the flag on every cached copy
     *  (same name+150m identity the selected-copy drop uses) and prune it from the painted set,
     *  then persist - so the dead dot stays gone across repaints AND restarts, not just until the
     *  next cache paint resurrects it. */
    fun markClosedInAmbient(p: com.lampp.nmaxconnect.feature.map.core.model.Place) {
        fun matches(o: com.lampp.nmaxconnect.feature.map.core.model.Place) =
            o.name.equals(p.name, ignoreCase = true) && o.location.distanceTo(p.location) < 150.0
        var changed = false
        for (i in ambientCache.indices) {
            val e = ambientCache[i]
            if (e.places.none { matches(it) && !it.permanentlyClosed }) continue
            ambientCache[i] = e.copy(places = e.places.map { if (matches(it)) it.copy(permanentlyClosed = true) else it })
            changed = true
        }
        if (changed) persistAmbientCache()
        if (_state.value.ambientPois.any { matches(it) }) {
            _state.update { st -> st.copy(ambientPois = st.ambientPois.filterNot { matches(it) }) }
        }
    }

    private fun withRecentlyViewed(kept: List<com.lampp.nmaxconnect.feature.map.core.model.Place>): List<com.lampp.nmaxconnect.feature.map.core.model.Place> {
        val p = recentlyViewed ?: return kept
        if (android.os.SystemClock.elapsedRealtime() - recentlyViewedAtMs > 120_000L) {
            recentlyViewed = null
            return kept
        }
        // Same identity match the selected-copy drop uses (name + ~150 m) - if a copy survived the
        // cut there's nothing to add. One extra symbol past the cap is nothing to the layer.
        if (kept.any { it.name.equals(p.name, ignoreCase = true) && it.location.distanceTo(p.location) < 150.0 }) return kept
        return kept + p
    }

    /** The on-screen ambient set the map layer renders: POIs NEAR the view (a prominence-weighted
     *  keep-radius - anchors survive farther off-center, like Google) capped at [AMBIENT_ONSCREEN_CAP]
     *  so a budget GPU isn't colliding the whole ~3.5 km pool each drag frame. Off-screen POIs can't
     *  paint anyway. Preserves `res`'s prominence order (the ambient layer's collision key = index),
     *  so the anchor store still beats its in-store tenant. */
    private fun keepAmbientForView(res: List<com.lampp.nmaxconnect.feature.map.core.model.Place>, viewRadiusMeters: Double, zoom: Double): List<com.lampp.nmaxconnect.feature.map.core.model.Place> =
        res.asSequence()
            .filterNot { p -> p.permanentlyClosed }
            .filter { p ->
                if (viewRadiusMeters <= 0.0) return@filter true
                val reach = viewRadiusMeters * (1.25 + 0.35 * (com.lampp.nmaxconnect.feature.map.ui.map.AmbientStability.prominenceOf(p) / 8.0).coerceIn(0.0, 1.0))
                (p.distanceMeters ?: 0.0) <= reach
            }
            // Re-rank with the prominence each place was PAINTED with (AmbientStability): the pool
            // arrives ranked on whatever review counts this request carried, and a settled view is
            // painted several times, so the cap and the collision order used to shuffle under a
            // user who had not moved. New places still sort into place on their own value.
            .sortedWith(
                compareByDescending<com.lampp.nmaxconnect.feature.map.core.model.Place> {
                    com.lampp.nmaxconnect.feature.map.ui.map.AmbientStability.prominenceOf(it)
                }
                    .thenBy { it.distanceMeters ?: Double.MAX_VALUE },
            )
            .take(ambientCap(zoom))
            .toList()
            .also { com.lampp.nmaxconnect.feature.map.ui.map.AmbientStability.remember(it) }
}
