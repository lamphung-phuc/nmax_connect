package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.BASEMAP_SWAP_COOLDOWN_MS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.CONTROLS_CLUSTER_M
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.CONTROLS_MIN_ZOOM
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.CONTROLS_ONSCREEN_CAP
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.SAT_DEEP_PROBE_ZOOM
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.TRANSIT_LINES_METRO_ZOOM
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.TRANSIT_LINES_MIN_ZOOM
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.TRANSIT_LINE_CELLS_KEPT
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.TRANSIT_LINE_CELLS_PER_VIEW
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.TRANSIT_LINE_CELL_METRO_DEG
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.TRANSIT_LINE_CELL_RAIL_DEG
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.TRANSIT_STOPS_MIN_ZOOM
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Building, basemap, places and address overlays, traffic controls, road-features cover,
 * satellite imagery metadata/deep zoom and transit layers, split out of [MapViewModel].
 */
internal class MapLayersController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val overlayStore: com.lampp.nmaxconnect.feature.map.offline.OverlayTileStore,
    private val placesStore: com.lampp.nmaxconnect.feature.map.offline.PlacesTileStore,
    private val basemapStore: com.lampp.nmaxconnect.feature.map.offline.BasemapTileStore,
    private val diag: com.lampp.nmaxconnect.feature.map.core.diag.DiagLog,
    private val http: okhttp3.OkHttpClient,
    private val host: Host,
) {
    interface Host {
        val mapCenter: LatLng?
        val viewport: DoubleArray?
        val corridorControlsActive: Boolean
        fun isValidated(): Boolean
    }

    @Volatile
    private var overlayManifestCache: List<com.lampp.nmaxconnect.feature.map.offline.RoutingRegion>? = null

    /** The routing manifest's bbox `[S,W,N,E]` for region [id], from the cached manifest, or null. */
    fun routingRegionBox(id: String): DoubleArray? =
        overlayManifestCache?.firstOrNull { it.id == id }?.let { doubleArrayOf(it.s, it.w, it.n, it.e) }

    /**
     * Compute the building-footprint overlay sources for the map to render BENEATH OSM, as full `pmtiles://`
     * URIs. Downloaded regions render from their local file (offline-safe); the region covering the CURRENT
     * VIEW that isn't downloaded is STREAMED straight from its hosted `.pmtiles` over HTTP — PMTiles range
     * requests fetch only the visible tiles (a few KB), so footprints appear as you pan with **no download**
     * (the manual download is now only for going fully offline). Called on every camera-idle ([center] = the
     * view center) so the streamed region follows the map; a failed fetch when offline is harmless (MapLibre
     * just shows no tiles, and any downloaded local overlay still renders). De-duped so panning within one
     * region doesn't churn the map sources.
     */
    fun refreshBuildingOverlays(center: LatLng? = host.mapCenter ?: _state.value.myLocation) {
        scope.launch {
            val installed = overlayStore.installed() // id -> local .pmtiles File
            val uris = installed.values.map { "pmtiles://file://${it.absolutePath}" }.toMutableList()
            center?.let { c ->
                runCatching {
                    val man = overlayManifestCache
                        ?: overlayStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.overlayManifest()).also { overlayManifestCache = it }
                    // Stream the UNION of covering regions (smallest-first, capped), not just the single
                    // smallest: a neighbor's rectangular bbox can spill across an irregular border AND be
                    // smaller — Kansas's box crosses the Missouri River, covers all of NW Missouri (St Joseph)
                    // and beats Missouri's box, but kansas.pmtiles is EMPTY east of the river → no footprints
                    // (probed: the doll-museum tile has 413 features in missouri.pmtiles, 36 river-bank scraps
                    // in kansas's). With both streamed, whichever archive has the data paints; the empty one's
                    // range requests cost ~nothing. Cap 3 bounds pathological corner overlaps.
                    // With a DOWNLOADED overlay among them, the others are not streamed: a country's
                    // box reaches far over its neighbor's border, and its archive, empty there, was
                    // still asked for every tile (thousands of requests a minute while panning a
                    // downloaded state, Pixel 9 log 2026-10-05). The spill case above then needs the
                    // right region downloaded, which is what the download offers.
                    val covering = man.filter { it.covers(c.lat, c.lng) }.sortedBy { it.boxArea() }.take(3)
                    if (covering.none { it.id in installed.keys }) {
                        covering.forEach { uris.add("pmtiles://${it.url}") } // stream over HTTP range requests
                    }
                }
            }
            val distinct = uris.distinct()
            if (distinct != _state.value.buildingOverlays) _state.update { it.copy(buildingOverlays = distinct) }
        }
    }

    /** Stream the posted-speed-limit overlay covering [center] so the map can read a limit under the puck
     *  ("Speed B"). Streaming-only (no download): MapLibre range-fetches the visible tiles. De-duped so
     *  panning within one region doesn't churn the source. */
    /** The open-data places layer for [center] (beta setting): installed archives plus streamed
     *  manifest regions. Empty when the setting is off, which also hands the dots back to Google. */

    /** The installed basemap archive for [center], if any. Cheap (a folder listing), runs with the
     *  places refresh on camera idle and after every download or delete. */
    fun refreshBasemapArchive(center: LatLng? = host.mapCenter ?: _state.value.myLocation) {
        // Off the main thread: picking the archive now reads a directory page and one tile out of
        // each candidate file to see whether it actually draws the map there (issue #552). The
        // answers are memoized, so this is a handful of small reads on the first look at an area.
        basemapArchiveJob?.cancel()
        basemapArchiveJob = scope.launch(Dispatchers.IO) { pickBasemapArchive(center) }
    }

    private var basemapArchiveJob: Job? = null
    private var lastBasemapSwapMs = 0L
    private var glyphRefreshTried = false // one stale-glyph-pack refresh attempt per run

    private suspend fun pickBasemapArchive(center: LatLng?) {
        // Keep the online tile hook's list of downloaded files current (cheap, and this runs after
        // every download, delete and camera settle).
        com.lampp.nmaxconnect.feature.map.offline.LocalBasemapTiles.refresh(
            basemapStore.installed(), com.lampp.nmaxconnect.feature.map.offline.BasemapTileStore.WORLD_ID, com.lampp.nmaxconnect.feature.map.offline.BasemapTileStore.FULL_MAP_ZOOM,
        )
        val mountedNow = _state.value.basemapArchive?.removePrefix("pmtiles://file://")?.let { java.io.File(it) }
        val corners = host.viewport?.let { v -> listOf(LatLng(v[0], v[1]), LatLng(v[0], v[3]), LatLng(v[2], v[1]), LatLng(v[2], v[3])) }.orEmpty()
        // Offline the archive in use is kept while any of the view is still inside it: there is
        // nothing to stream in its place (issue #552, fourth round). "Offline" here also means a
        // network that never reached the internet (not VALIDATED): a car head unit joined to a car
        // Wi-Fi or a phone hotspot with no data reports INTERNET capability, Map called that
        // online, dropped the downloaded map for streamed tiles that could not load, and drew gray
        // with the places on top (user's stereo, 2026-09-26: roads for a moment at start, then
        // gray, the whole state downloaded).
        val validated = host.isValidated()
        val cantStream = _state.value.offline || !validated
        // ONLINE THE MAP STREAMS (user 2026-10-02): mounting a downloaded archive online swapped the
        // whole style in and out at every edge of the downloaded data, a full reload and a visible
        // flicker each time (zooming far out from inside a region did it twice). A downloaded map
        // is for when streaming cannot work.
        val file = if (!cantStream) null else basemapStore.installedFor(center, mountedNow, corners, keepMounted = true)
        // A SHALLOW archive (baked a zoom level short because the full bake would pass GitHub's
        // 2 GiB asset limit) draws as a blurred version of the same map once you are past its
        // depth, so a download made the map worse than streaming (issue #552). Online, the streamed
        // tiles win; offline it is still far better than an empty screen.
        val shallow = file != null &&
            (basemapStore.maxZoomOf(file) ?: com.lampp.nmaxconnect.feature.map.offline.BasemapTileStore.FULL_MAP_ZOOM) < com.lampp.nmaxconnect.feature.map.offline.BasemapTileStore.FULL_MAP_ZOOM
        val usable = file?.takeUnless { shallow && !cantStream }
        if (shallow) android.util.Log.i("MapBasemap", "installed basemap is shallow (max zoom < ${com.lampp.nmaxconnect.feature.map.offline.BasemapTileStore.FULL_MAP_ZOOM}); using it only offline")
        val uri = usable?.let { "pmtiles://file://${it.absolutePath}" }
        if (uri != _state.value.basemapArchive) {
            // Swapping the source re-points every basemap layer, which re-tiles and re-lays out the
            // whole map: a visible freeze. At the edge of a downloaded region the honest answer
            // genuinely changes as the view crosses the data, so without a floor on how often that
            // can happen, panning along the border stutters on every camera idle (issue #552,
            // HirschBerge). A newer camera idle cancels this job outright, so waiting here can only
            // ever delay a swap the view still wants.
            val since = android.os.SystemClock.elapsedRealtime() - lastBasemapSwapMs
            if (since < BASEMAP_SWAP_COOLDOWN_MS) kotlinx.coroutines.delay(BASEMAP_SWAP_COOLDOWN_MS - since)
            lastBasemapSwapMs = android.os.SystemClock.elapsedRealtime()
            val fonts = com.lampp.nmaxconnect.feature.map.offline.GlyphPackStore.installed(appContext)
            val why = "offline basemap for the view: ${uri?.substringAfterLast('/') ?: "none"} " +
                "(offline=${_state.value.offline} validated=$validated shallow=$shallow glyphs=$fonts)"
            android.util.Log.i("MapBasemap", why)
            diag.record("basemap", why) // so a Diagnostics export says why a map went gray
            _state.update { it.copy(basemapArchive = uri) }
            // An archive without the glyph pack (an interrupted first download) heals itself the
            // next time there is a connection: labels need the pack, and without it the tiles
            // with labels never complete offline.
            if (uri != null && !fonts) {
                scope.launch(Dispatchers.IO) { com.lampp.nmaxconnect.feature.map.offline.GlyphPackStore.ensureInstalled(appContext, http) }
            }
            // An older glyph set on disk is replaced once per run, on an unmetered validated link
            // (the pack is about 65 MB): the offline map's labels then match the online ones.
            if (fonts && validated && !glyphRefreshTried && com.lampp.nmaxconnect.feature.map.offline.GlyphPackStore.stale(appContext)) {
                val cm = appContext.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                if (cm != null && !cm.isActiveNetworkMetered) {
                    glyphRefreshTried = true
                    scope.launch(Dispatchers.IO) { com.lampp.nmaxconnect.feature.map.offline.GlyphPackStore.ensureInstalled(appContext, http, refresh = true) }
                }
            }
        }
    }

    private var placesLookedUp = false

    fun refreshPlacesOverlays(center: LatLng? = host.mapCenter ?: _state.value.myLocation) {
        refreshBasemapArchive(center)
        // "Show places on the map" is the MASTER switch and the open layer has to obey it too
        // (issue #597). It predates this layer, so it only ever cleared the ambient dots and hid
        // the OSM business icons; once the open source became the fleet default, turning the
        // switch off left the very places it is meant to hide still drawn.
        if (!com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.openPlaces || !com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.showPois.value) {
            // placesOneSet goes too: it hides the basemap's parks and temples, and with the open layer
            // off nothing else draws them (a switch to Google places mid-session left them hidden).
            if (_state.value.placesOverlays.isNotEmpty() || _state.value.placesPending || _state.value.placesOneSet) {
                _state.update { it.copy(placesOverlays = emptyList(), placesPending = false, placesOneSet = false) }
            }
            return
        }
        // Only the very first lookup is "pending": the manifest is memoized after it, so later
        // lookups answer at once and a pan never flips the OSM business icons back and forth.
        if (!placesLookedUp) _state.update { it.copy(placesPending = true) }
        scope.launch {
            val view = host.viewport?.let { doubleArrayOf(it[0], it[1], it[2], it[3]) }
            val pick = runCatching { placesStore.sourcesFor(center, com.lampp.nmaxconnect.feature.map.core.config.MapLinks.placesManifest(), view) }
                .getOrDefault(com.lampp.nmaxconnect.feature.map.offline.PmtilesRegionStore.Pick(emptyList(), 0))
            val uris = pick.uris
            placesLookedUp = true
            // ONE SET OF MAP POINTS (2026-09-22): an archive baked on or after `placesOneSetRev`
            // carries OSM's landmarks, so the basemap's copy of them hides. A calibration dial, off
            // until the world rebake has run (an older archive has no landmarks, and hiding the
            // basemap points over it would lose every park and temple).
            // Compiled default = the world rebake's rev (2026-09-24): the calibration that carries it
            // only reaches phones from main, so a build ahead of main kept the basemap's dense OSM
            // points under Manhattan and crawled below 200 ft. Older archives are still protected.
            val oneSetRev = com.lampp.nmaxconnect.feature.map.ui.AppTune.value("placesOneSetRev", 20_260_923.0).toInt()
            val oneSet = uris.isNotEmpty() && pick.rev >= oneSetRev
            if (uris != _state.value.placesOverlays || _state.value.placesPending || oneSet != _state.value.placesOneSet) {
                _state.update { it.copy(placesOverlays = uris, placesPending = false, placesOneSet = oneSet) }
            }
        }
    }

    @Volatile
    private var addressManifestCache: List<com.lampp.nmaxconnect.feature.map.offline.RoutingRegion>? = null

    /**
     * House-number (address-point) overlay, streamed for the region in view — footprints get their numbers
     * where OSM has no `addr:housenumber` (OpenAddresses data as a PMTiles of points; rendered as a
     * SymbolLayer of numbers at high zoom). Streaming-only for now (a few KB of tiles per view, no download);
     * reuses `overlayStore.manifest` (manifest-URL-agnostic) against `ADDRESS_MANIFEST_URL`. De-duped.
     */
    fun refreshAddressOverlays(center: LatLng? = host.mapCenter ?: _state.value.myLocation) {
        val c = center ?: return
        // House-number labels are browse furniture for a CAR: during drive-nav the layers are
        // hidden anyway (the declutter effect), so skip the per-viewport manifest/source churn too
        // (battery).
        if (_state.value.navigating) return
        scope.launch {
            runCatching {
                val man = addressManifestCache
                    ?: overlayStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.addressManifest()).also { addressManifestCache = it }
                // UNION of covering regions, same rule (and reason) as refreshBuildingOverlays: a spilled
                // rectangular bbox from a neighbor state (Kansas over NW Missouri) can be the smallest cover
                // while its archive is empty there — stream up to the 3 smallest covers so the one with data wins.
                val list = man.filter { it.covers(c.lat, c.lng) }
                    .sortedBy { it.boxArea() }
                    .take(3)
                    .map { "pmtiles://${it.url}" }
                if (list != _state.value.addressOverlays) _state.update { it.copy(addressOverlays = list) }
            }
        }
    }

    private var controlsJob: Job? = null
    var controlsBox: DoubleArray? = null // [s,w,n,e] of the last fetched (padded) box
    private var transitStopsBox: DoubleArray? = null
    private var transitStopsJob: Job? = null
    private val transitStopCache by lazy { com.lampp.nmaxconnect.feature.map.data.TransitStopCache(appContext) }

    fun cancelViewportControls() { controlsJob?.cancel() }

    /**
     * Traffic lights + stop signs drawn on the map (OSM `highway=traffic_signals`/`stop` via Overpass),
     * gated to close zoom (z >= [CONTROLS_MIN_ZOOM]) so they don't clutter the browse map. The controls are
     * STATIC, so we fetch a box padded 50% beyond the viewport and REUSE it while the center stays inside its
     * inner half — panning/driving through the box triggers no refetch (spares the fair-use Overpass server);
     * only nearing the box edge refetches. Single-flight + a short settle so a flick doesn't scrape.
     */
    fun refreshTrafficControls(south: Double, west: Double, north: Double, east: Double, zoom: Double) {
        // During NAV the layer is served by the per-route corridor set (issue #248): the moving camera
        // crossed the cached box edge constantly, and the refetch churn against sometimes-dead mirrors
        // blinked the icons in and out. While a corridor set is loaded (key set), viewport refreshes
        // must neither refetch NOR clear it (the nav zoom floor 15.5 sits under CONTROLS_MIN_ZOOM, so
        // the clear branch below would blank the corridor set at highway speed). A FAILED corridor
        // fetch leaves the key unset and this path keeps running as the fallback.
        if (_state.value.navigating && host.corridorControlsActive) return
        if (zoom < CONTROLS_MIN_ZOOM) {
            controlsBox = null
            controlsJob?.cancel()
            if (_state.value.trafficControls.isNotEmpty()) _state.update { it.copy(trafficControls = emptyList()) }
            return
        }
        val cLat = (south + north) / 2; val cLng = (west + east) / 2
        controlsBox?.let { b ->
            val insLat = (b[2] - b[0]) * 0.25; val insLng = (b[3] - b[1]) * 0.25
            // Still comfortably inside the cached box → the drawn set already covers the view, do nothing.
            if (cLat in (b[0] + insLat)..(b[2] - insLat) && cLng in (b[1] + insLng)..(b[3] - insLng)) return
        }
        controlsJob?.cancel()
        controlsJob = scope.launch {
            delay(350)
            // Re-check ownership AFTER the settle, not just when the job was scheduled (user
            // 2026-09-18: "stoplights and stop signs rendered that probably shouldn't be", off to
            // the side of the route). A viewport settle fires as the camera swings into the drive,
            // its 350 ms settle outlives the flip into navigation, and the write then landed on
            // top of the route-corridor set: 28 controls along the route replaced by 99 across the
            // whole padded box, most of them on streets the driver never touches.
            if (_state.value.navigating && host.corridorControlsActive) return@launch
            val padLat = (north - south) * 0.5; val padLng = (east - west) * 0.5
            val s = south - padLat; val n = north + padLat; val w = west - padLng; val e = east + padLng
            // null = FETCH FAILED (fetchControlsInBox returns null on network/non-2xx, empty list only on a
            // real empty area) or the job was canceled — either way DON'T cache the box, so the next viewport
            // retries instead of stamping a padded "no controls here" that blanks the layer until the box edge.
            // BAKED FIRST (issue #304): the region's road-features file, downloaded once and read from
            // memory. Overpass only where the manifest has no region for this spot.
            val res = when (roadFeaturesCover(s, w, n, e)) {
                MapViewModel.RoadCover.LOADED -> com.lampp.nmaxconnect.feature.map.data.RoadFeatures.controlsInBox(s, w, n, e).also {
                    android.util.Log.i("MapControls", "baked box controls=${it.size}")
                }
                MapViewModel.RoadCover.FAILED -> { android.util.Log.i("MapControls", "road-features download FAILED"); return@launch }
                MapViewModel.RoadCover.NONE -> runCatching {
                    withContext(Dispatchers.IO) {
                        com.lampp.nmaxconnect.feature.map.core.data.OverpassTrafficSignals.fetchControlsInBox(http, s, w, n, e)
                    }
                }.getOrNull() ?: run {
                    android.util.Log.i("MapControls", "fetch FAILED (all endpoints) z=${"%.1f".format(zoom)}")
                    return@launch
                }
            }
            controlsBox = doubleArrayOf(s, w, n, e)
            // Cap what's HANDED to the map (nearest to the box center wins): a dense metro's padded box can
            // carry 1000+ signals/stop signs, and MapLibre re-collides every handed symbol per drag frame —
            // the same budget-GPU lesson as the ambient-POI cap (don't hand it the whole pool). 400 covers
            // the padded box everywhere reasonable; beyond that the excess would collide off anyway.
            // ONE glyph per intersection, like Google: OSM maps a control node per APPROACH, so a
            // four-way stop arrived as four stop signs. Cluster per type at the same 30 m the
            // spoken "pass the light" counting already uses (adjacent intersections on a dense
            // grid stay separate), each cluster drawn at its centroid. Fewer allowOverlap symbols
            // is also a straight render win.
            // During a drive this path only runs when the route's own set has not loaded (its file
            // failed, or is still coming). It must still draw the route's furniture and nothing
            // else: unfiltered, every sign and light in view drew, blocks from the line, and the
            // set was re-uploaded on every pan (user drive, Pixel 9, 2026-10-05).
            val navPoly = _state.value.takeIf { it.navigating }?.activeRoute?.polyline
            val merged = withContext(Dispatchers.Default) {
                (if (navPoly != null) controlsOnRoute(navPoly, res) else res).groupBy { it.kind }.flatMap { (kind, group) ->
                    com.lampp.nmaxconnect.feature.map.core.data.MapDeclutter.cluster(group, CONTROLS_CLUSTER_M) { it.loc }
                        .map { c -> com.lampp.nmaxconnect.feature.map.core.data.TrafficControl(c.centroid, kind) }
                }
            }
            val cLat0 = (s + n) / 2; val cLng0 = (w + e) / 2
            val lngScale = kotlin.math.cos(Math.toRadians(cLat0))
            val kept = if (merged.size <= CONTROLS_ONSCREEN_CAP) merged else merged.sortedBy {
                val dLat = it.loc.lat - cLat0; val dLng = (it.loc.lng - cLng0) * lngScale
                dLat * dLat + dLng * dLng
            }.take(CONTROLS_ONSCREEN_CAP)
            // Fetch/merge visibility: like flock's diag line, "controls don't show" reports are
            // only diagnosable when the pipeline says what it actually produced.
            android.util.Log.i("MapControls", "fetched=${res.size} merged=${merged.size} kept=${kept.size}")
            if (navPoly != null) com.lampp.nmaxconnect.feature.map.diag.TripNote.add("signs: view fallback, ${kept.size} on the route of ${res.size} in view")
            _state.update { it.copy(trafficControls = kept) }
        }
    }

    private suspend fun roadFeaturesCover(s: Double, w: Double, n: Double, e: Double): MapViewModel.RoadCover =
        roadCoverOf(com.lampp.nmaxconnect.feature.map.data.RoadFeatures.ensureBox(appContext, com.lampp.nmaxconnect.feature.map.core.config.MapLinks.roadFeaturesManifest(), s, w, n, e), (s + n) / 2, (w + e) / 2)
    suspend fun roadFeaturesCoverRoute(poly: List<LatLng>): MapViewModel.RoadCover =
        roadCoverOf(com.lampp.nmaxconnect.feature.map.data.RoadFeatures.ensureAlong(appContext, com.lampp.nmaxconnect.feature.map.core.config.MapLinks.roadFeaturesManifest(), poly), poly.first().lat, poly.first().lng)
    private suspend fun roadCoverOf(ok: Boolean, lat: Double, lng: Double): MapViewModel.RoadCover =
        if (ok) MapViewModel.RoadCover.LOADED
        else if (com.lampp.nmaxconnect.feature.map.data.RoadFeatures.hasRegion(appContext, com.lampp.nmaxconnect.feature.map.core.config.MapLinks.roadFeaturesManifest(), lat, lng)) MapViewModel.RoadCover.FAILED
        else MapViewModel.RoadCover.NONE

    /** Canonical GTFS transit stops for the viewport (Transitous `map/stops`), the same area-cached,
     *  350 ms-debounced contract as the traffic-controls layer. Every ONLINE fetch also refreshes the
     *  DISK cache ([TransitStopCache]) - the offline floor: with no network, a previously visited
     *  area's stops still draw (the OSM basemap icons cover never-visited areas). Stops replace the
     *  OSM bus icons wherever this layer has coverage (MapCanvas hides poi_transit's bus class then). */
    /** The satellite attribution's capture year: while imagery is on, one small keyless Esri
     *  identify at the viewport center tells when this area was photographed (the metadata rides
     *  the same World_Imagery service the tiles come from). Area-cached like the other viewport
     *  fetches; best-effort, the attribution just shows no year until it lands. */

    /** Kick the year fetch the moment satellite flips on (the layers panel calls this) - the
     *  normal path only runs on camera idle, so the year otherwise waited for the first pan. */
    fun onSatelliteToggled() {
        imageryYearBox = null
        satDeepBox = null
        host.viewport?.let {
            refreshImageryYear(it[0], it[1], it[2], it[3])
            refreshSatDeep(it[0], it[1], it[2], it[3], it[4])
        }
    }

    private var satDeepBox: DoubleArray? = null
    private var satDeepJob: kotlinx.coroutines.Job? = null

    /** Deep-zoom satellite availability for the viewport (issue #244). The base imagery source is
     *  capped at z19 (Esri's safe global max), so past that the renderer just stretched the z19
     *  tile - the "blurry and unusable" report. Esri actually serves native z20+ in many areas and
     *  publishes per-tile availability on the same service (`tilemap`), so this probes 22→21→20 at
     *  the view center and reports the deepest level with data; where Esri tops out at 19 the map
     *  falls back to Google's imagery tiles for the deep zooms (Google upsamples rather than 404s
     *  outside cities, so the fallback never paints holes). Area-cached like the other viewport
     *  probes; a fetch failure caches nothing so the next idle retries. */
    fun refreshSatDeep(south: Double, west: Double, north: Double, east: Double, zoom: Double) {
        if (!com.lampp.nmaxconnect.feature.map.ui.SatelliteLayer.on.value) {
            satDeepBox = null
            satDeepJob?.cancel()
            if (_state.value.satDeep != 0) _state.update { it.copy(satDeep = 0) }
            return
        }
        // Only probe when close enough that deep tiles are about to matter; keep whatever the
        // last probe found while zoomed out (the deep layers gate themselves by minZoom anyway).
        if (zoom < SAT_DEEP_PROBE_ZOOM) return
        val cLat = (south + north) / 2; val cLng = (west + east) / 2
        satDeepBox?.let { b ->
            val insLat = (b[2] - b[0]) * 0.25; val insLng = (b[3] - b[1]) * 0.25
            if (cLat in (b[0] + insLat)..(b[2] - insLat) && cLng in (b[1] + insLng)..(b[3] - insLng)) return
        }
        satDeepJob?.cancel()
        satDeepJob = scope.launch {
            kotlinx.coroutines.delay(350)
            val level = withContext(Dispatchers.IO) {
                runCatching {
                    // Bottom-up: 20 first, because everywhere Esri stops at 19 (most of the
                    // world outside metros) one request settles the Google fallback, where
                    // 22-then-21-then-20 spent three sequential round trips on the blur. Only
                    // areas that DO have z20 pay for the z21/z22 checks. ensureActive between
                    // requests, or a probe canceled by the next pan keeps burning the chain.
                    var found = -1
                    for (lvl in intArrayOf(20, 21, 22)) {
                        kotlin.coroutines.coroutineContext.ensureActive()
                        if (!esriTileExists(cLat, cLng, lvl)) break
                        found = lvl
                    }
                    found
                }.getOrNull()
            } ?: return@launch // network failure: don't cache the box, retry on the next idle
            val padLat = (north - south) * 0.5; val padLng = (east - west) * 0.5
            satDeepBox = doubleArrayOf(south - padLat, west - padLng, north + padLat, east + padLng)
            if (_state.value.satDeep != level) _state.update { it.copy(satDeep = level) }
        }
    }

    /** One cell of Esri's World_Imagery `tilemap` availability index: 1 = a native tile exists at
     *  this level here. Throws on network/non-2xx so the caller can tell "no tile" from "no answer". */
    private fun esriTileExists(lat: Double, lng: Double, level: Int): Boolean {
        val n = 1 shl level
        val x = ((lng + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
        val latRad = Math.toRadians(lat)
        val y = ((1.0 - Math.log(Math.tan(latRad) + 1.0 / Math.cos(latRad)) / Math.PI) / 2.0 * n)
            .toInt().coerceIn(0, n - 1)
        val url = "https://services.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tilemap/$level/$y/$x/1/1?f=json"
        val body = http.newCall(okhttp3.Request.Builder().url(url).build()).execute()
            .use { resp -> if (resp.isSuccessful) resp.body?.string() else throw java.io.IOException("tilemap ${resp.code}") }
            ?: throw java.io.IOException("tilemap empty body")
        return org.json.JSONObject(body).optJSONArray("data")?.optInt(0, 0) == 1
    }

    private var imageryYearBox: DoubleArray? = null
    private var imageryYearJob: kotlinx.coroutines.Job? = null
    fun refreshImageryYear(south: Double, west: Double, north: Double, east: Double) {
        if (!com.lampp.nmaxconnect.feature.map.ui.SatelliteLayer.on.value) {
            imageryYearBox = null
            if (_state.value.imageryYear != null) _state.update { it.copy(imageryYear = null) }
            return
        }
        val cLat = (south + north) / 2; val cLng = (west + east) / 2
        imageryYearBox?.let { b -> if (cLat in b[0]..b[2] && cLng in b[1]..b[3]) return }
        imageryYearJob?.cancel()
        imageryYearJob = scope.launch {
            val year = withContext(Dispatchers.IO) {
                runCatching {
                    val url = "https://services.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/identify" +
                        "?geometry=$cLng,$cLat&geometryType=esriGeometryPoint&sr=4326&layers=top&tolerance=1" +
                        "&mapExtent=$west,$south,$east,$north&imageDisplay=400,400,96&returnGeometry=false&f=json"
                    val body = http.newCall(okhttp3.Request.Builder().url(url).build()).execute()
                        .use { if (it.isSuccessful) it.body?.string() else null } ?: return@runCatching null
                    val results = org.json.JSONObject(body).optJSONArray("results") ?: return@runCatching null
                    (0 until results.length()).firstNotNullOfOrNull { i ->
                        results.getJSONObject(i).optJSONObject("attributes")
                            ?.optString("DATE (YYYYMMDD)")?.takeIf { d -> d.length >= 4 }?.take(4)
                    }
                }.getOrNull()
            }
            // Cache the area only on SUCCESS - caching a failed/empty identify latched "no
            // year" for the whole box and nothing ever retried (year vanished after one blip,
            // user 2026-07-14). On failure the box stays null, so the next camera idle retries.
            if (year != null) imageryYearBox = doubleArrayOf(south, west, north, east)
            _state.update { it.copy(imageryYear = year) }
        }
    }

    // Transit lines come in GRID CELLS (discussion #648): one request for the whole padded view
    // was megabytes over a city at subway level, a zoom-out's bigger box timed out, and the failure
    // kept the old box's lines, which read as lines only inside a square. A cell is fetched once
    // per service zoom and kept (LRU); a view shows the union of its cells, so a zoom-out fetches
    // only the cells it adds. Every fetched cell is also kept on the phone (TransitLineCache): a
    // cell seen before is drawn from there before any request, and is fetched again only once it
    // is a week old.
    private val transitLineCells = object : LinkedHashMap<String, com.lampp.nmaxconnect.feature.map.core.data.transit.TransitLineCache.Cell>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, com.lampp.nmaxconnect.feature.map.core.data.transit.TransitLineCache.Cell>?) = size > TRANSIT_LINE_CELLS_KEPT
    }
    private val transitLineCache by lazy {
        com.lampp.nmaxconnect.feature.map.core.data.transit.TransitLineCache({ java.io.File(appContext.filesDir, "transit_lines") })
    }
    private var transitLinesKey: String? = null
    private var transitLinesJob: Job? = null

    fun refreshTransitLines(south: Double, west: Double, north: Double, east: Double, zoom: Double) {
        val off = !com.lampp.nmaxconnect.feature.map.ui.TransitLayer.on.value || zoom < TRANSIT_LINES_MIN_ZOOM ||
            _state.value.navigating
        if (off) {
            transitLinesKey = null
            transitLinesJob?.cancel()
            if (_state.value.transitLines.isNotEmpty()) _state.update { it.copy(transitLines = emptyList()) }
            return
        }
        val apiZoom = if (zoom >= TRANSIT_LINES_METRO_ZOOM) 12 else 8
        val cell = if (apiZoom == 12) TRANSIT_LINE_CELL_METRO_DEG else TRANSIT_LINE_CELL_RAIL_DEG
        val padLat = (north - south) * 0.25; val padLng = (east - west) * 0.25
        val i0 = kotlin.math.floor((south - padLat) / cell).toInt(); val i1 = kotlin.math.floor((north + padLat) / cell).toInt()
        val j0 = kotlin.math.floor((west - padLng) / cell).toInt(); val j1 = kotlin.math.floor((east + padLng) / cell).toInt()
        val ci = (i0 + i1) / 2.0; val cj = (j0 + j1) / 2.0
        // Nearest cells first, and no more than a view's worth: a zoomed-out view over a whole
        // region would otherwise ask for hundreds.
        val cells = (i0..i1).flatMap { i -> (j0..j1).map { j -> i to j } }
            .sortedBy { (i, j) -> (i - ci) * (i - ci) + (j - cj) * (j - cj) }
            .take(TRANSIT_LINE_CELLS_PER_VIEW)
        val key = "$apiZoom:" + cells.joinToString(",") { "${it.first}/${it.second}" }
        if (key == transitLinesKey) return
        transitLinesKey = key
        transitLinesJob?.cancel()
        transitLinesJob = scope.launch {
            delay(500)
            fun cellKey(c: Pair<Int, Int>) = "$apiZoom:${c.first}:${c.second}"
            fun publish() {
                // A line crossing a cell edge comes back from both cells, whole: drop the copies.
                val seen = HashSet<String>()
                val lines = cells.flatMap { transitLineCells[cellKey(it)]?.lines.orEmpty() }.filter { l ->
                    seen.add("${l.points.first()}|${l.points.last()}|${l.points.size}|${l.colors}")
                }
                _state.update { it.copy(transitLines = lines) }
            }
            publish()
            val t0 = System.currentTimeMillis()
            // Cells kept on the phone from an earlier look: on the map before any request.
            val unread = cells.filter { transitLineCells[cellKey(it)] == null }
            val kept = if (unread.isEmpty()) emptyList() else withContext(Dispatchers.IO) {
                unread.mapNotNull { c -> transitLineCache.read(cellKey(c))?.let { cellKey(c) to it } }
            }
            if (kept.isNotEmpty()) {
                kept.forEach { (k, v) -> transitLineCells[k] = v }
                publish()
            }
            // "Use less data" shows what is kept and asks for nothing.
            if (com.lampp.nmaxconnect.feature.map.core.data.LowDataMode.enabled) return@launch
            var fetched = 0; var failed = 0
            // Three at a time, nearest first; each lands on the map as it arrives. A cell with
            // nothing kept, and a kept one past a week old, which stays on the map meanwhile.
            val gate = kotlinx.coroutines.sync.Semaphore(3)
            cells.filter { c -> transitLineCells[cellKey(c)].let { it == null || !transitLineCache.isFresh(it) } }.map { c ->
                launch {
                    val lines = gate.withPermit {
                        val s0 = c.first * cell; val w0 = c.second * cell
                        withContext(Dispatchers.IO) {
                            runCatching {
                                com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.linesInBox(transitLinesHttp, s0, w0, s0 + cell, w0 + cell, apiZoom)
                            }.getOrNull()
                                ?.let { transitLineCache.write(cellKey(c), it) }
                        }
                    }
                    if (lines == null) {
                        // Nothing to show for it: the next settle asks again. An old kept cell
                        // stays as it is and is tried again when the view next changes.
                        if (transitLineCells[cellKey(c)] == null) failed++
                        return@launch
                    }
                    transitLineCells[cellKey(c)] = lines
                    fetched++
                    publish()
                }
            }.joinAll()
            if (failed > 0) transitLinesKey = null
            android.util.Log.i("MapTransit", "lines: ${cells.size} cells (kept ${kept.size}, fetched $fetched, failed $failed, service zoom $apiZoom) in ${System.currentTimeMillis() - t0} ms")
        }
    }

    /** A city's routes answer is megabytes: the shared client's 12 s call cap would cut it off. */
    private val transitLinesHttp by lazy { http.newBuilder().callTimeout(40, java.util.concurrent.TimeUnit.SECONDS).build() }

    fun refreshTransitStops(south: Double, west: Double, north: Double, east: Double, zoom: Double) {
        // No stop icons during turn-by-turn (user drive 2026-07-14) - the layer hides in the nav
        // declutter effect, and skipping the fetch here saves the per-viewport Transitous calls a
        // whole drive would otherwise fire at nav zoom.
        if (_state.value.navigating) return
        // Transit-stop toggle (user 2026-07-15): treat "off" like zoomed-out - clear + skip.
        if (!com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.showTransit.value || zoom < TRANSIT_STOPS_MIN_ZOOM) {
            transitStopsBox = null
            transitStopsJob?.cancel()
            if (_state.value.transitStops.isNotEmpty()) _state.update { it.copy(transitStops = emptyList()) }
            return
        }
        val cLat = (south + north) / 2; val cLng = (west + east) / 2
        transitStopsBox?.let { b ->
            val insLat = (b[2] - b[0]) * 0.25; val insLng = (b[3] - b[1]) * 0.25
            if (cLat in (b[0] + insLat)..(b[2] - insLat) && cLng in (b[1] + insLng)..(b[3] - insLng)) return
        }
        transitStopsJob?.cancel()
        transitStopsJob = scope.launch {
            delay(350)
            val padLat = (north - south) * 0.5; val padLng = (east - west) * 0.5
            val s0 = south - padLat; val n0 = north + padLat; val w0 = west - padLng; val e0 = east + padLng
            val live = withContext(Dispatchers.IO) {
                runCatching { com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.stopsInBox(http, s0, w0, n0, e0) }.getOrNull()
            }
            val stops = if (live != null) {
                withContext(Dispatchers.IO) { runCatching { transitStopCache.store(s0, w0, n0, e0, live) } }
                live
            } else {
                // Offline / fetch failed: the disk cache is the floor. Null there too -> keep whatever
                // is drawn (don't blank the layer on a blip) and leave the box unset so we retry.
                withContext(Dispatchers.IO) { runCatching { transitStopCache.lookup(s0, w0, n0, e0) }.getOrNull() } ?: return@launch
            }
            transitStopsBox = doubleArrayOf(s0, w0, n0, e0)
            // One icon per station: bays collapse onto their parent (the board queries the parent
            // anyway), and a same-named directional pair folds into ONE icon at its midpoint whose
            // board carries both directions (Transitous.mergeDirectionalPairs; user 2026-07-13 -
            // the two curbs reading as a doubled stop). Direction-suffixed names differ, so a
            // "NB Station"/"SB Station" pair naturally stays separate.
            // (The icon stands for the whole station, so it carries every mode its bays have: the
            // stop filter in Settings asks "does anything of this kind stop here".)
            val deduped = stops.groupBy {
                it.parentId ?: it.stopId
            }.map { (_, group) -> group.first().copy(modes = group.flatMap { it.modes }.distinct()) }
            _state.update { it.copy(transitStops = com.lampp.nmaxconnect.feature.map.core.data.transit.Transitous.mergeDirectionalPairs(deduped)) }
        }
    }
}
