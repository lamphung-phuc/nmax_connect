package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.core.data.OfflinePoiStore
import com.lampp.nmaxconnect.feature.map.core.data.OverpassPois
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.AUTO_PATCH_DELAY_MS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.AUTO_PATCH_EVERY_MS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.AUTO_PATCH_POLL_MS
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.GEOCODE_PAD_DEG
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.KEY_AUTO_PATCH_AT
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Offline regions, POI packs and automatic region patches, split out of [MapViewModel].
 */
internal class MapOfflineRegionsController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val regionCatalog: com.lampp.nmaxconnect.feature.map.offline.RegionCatalog,
    private val poiPackStore: com.lampp.nmaxconnect.feature.map.offline.PoiPackStore,
    private val obfStore: com.lampp.nmaxconnect.feature.map.offline.ObfStore,
    private val placesStore: com.lampp.nmaxconnect.feature.map.offline.PlacesTileStore,
    private val basemapStore: com.lampp.nmaxconnect.feature.map.offline.BasemapTileStore,
    private val cellStore: com.lampp.nmaxconnect.feature.map.offline.CellStore,
    private val offlinePoiStore: OfflinePoiStore,
    private val addressStore: com.lampp.nmaxconnect.feature.map.core.data.OfflineAddressStore,
    private val routeEngine: com.lampp.nmaxconnect.feature.map.core.data.RouteEngine,
    private val diag: com.lampp.nmaxconnect.feature.map.core.diag.DiagLog,
    private val http: okhttp3.OkHttpClient,
    private val host: Host,
) {
    interface Host {
        val regionCancel: java.util.concurrent.atomic.AtomicBoolean
        fun isValidated(): Boolean
        fun downloadLaunch(label: String, block: suspend () -> Unit)
        fun downloadCells(cells: List<com.lampp.nmaxconnect.feature.map.offline.CellStore.Cell>)
        fun forgetOpenPlaceLinks(why: String)
        fun refreshPlacesOverlays()
        fun refreshBasemapArchive()
        fun showStatus(msg: String, voiceAction: Boolean = false)
        suspend fun ensureWorldBasemap()
        fun startNextQueuedRegion()
        fun routingRegionBox(id: String): DoubleArray?
    }

    private val settingsPrefs = appContext.getSharedPreferences("map_settings", Context.MODE_PRIVATE)

    init { scheduleAutoRegionPatches() }

    /**
     * "Update downloaded regions" doing what it says (2026-09-22). The setting used to decide only
     * whether the Update BUTTON could use a patch; nothing ever updated on its own, whatever the
     * row read. Now, when the setting allows the current connection, a minute after start and at
     * most once a day, every installed places or basemap archive and place pack whose manifest
     * publishes a patch FROM the installed revision takes it, quietly. Patches only: a full
     * re-download is never automatic on any setting (a region is hundreds of megabytes), and the
     * routing files publish no patches, so they stay on the Update button. Skipped mid-drive.
     */
    private fun scheduleAutoRegionPatches() {
        scope.launch {
            delay(AUTO_PATCH_DELAY_MS)
            while (true) {
                maybeAutoPatch("timer")
                delay(AUTO_PATCH_POLL_MS)
            }
        }
    }

    private var autoPatchJob: Job? = null

    /** One auto-patch pass: at start, every [AUTO_PATCH_POLL_MS] while the process lives (a head
     *  unit never restarts the app), and when a validated network appears. The daily gate is
     *  stamped only after the manifests were actually read, so a pass on a dead link retries. */
    fun maybeAutoPatch(reason: String) {
        if (autoPatchJob?.isActive == true) return
        autoPatchJob = scope.launch {
            if (!com.lampp.nmaxconnect.feature.map.ui.RegionUpdates.allowedNow(appContext) || !host.isValidated() || _state.value.navigating) return@launch
            val now = System.currentTimeMillis()
            if (now - settingsPrefs.getLong(KEY_AUTO_PATCH_AT, 0L) < AUTO_PATCH_EVERY_MS) return@launch
            val note: (String) -> Unit = { line ->
                com.lampp.nmaxconnect.feature.map.ui.RegionUpdates.lastResult.value = line
                diag.record("delta", "auto ($reason): $line")
                android.util.Log.d("MapDelta", "auto ($reason): $line")
            }
            var read = false
            val due = withContext(Dispatchers.IO) {
                listOf(placesStore to com.lampp.nmaxconnect.feature.map.core.config.MapLinks.placesManifest(), basemapStore to com.lampp.nmaxconnect.feature.map.core.config.MapLinks.basemapManifest())
                    .flatMap { (store, url) ->
                        runCatching { store.manifest(url).also { if (it.isNotEmpty()) read = true } }
                            .map { store.updatable(it) }.getOrDefault(emptyList())
                            .filter { r -> r.delta != null && store.installedRev(r.id) == r.delta.fromRev }
                            .map { store to it }
                    }
            }
            val packs = withContext(Dispatchers.IO) {
                runCatching {
                    poiPackStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.poiPackManifest()).also { if (it.isNotEmpty()) read = true }
                }
                    .getOrDefault(emptyList())
                    .filter { p ->
                        p.id in poiPackStore.installedIds() && p.deltaUrl != null && p.rev > poiPackStore.installedRev(p.id) &&
                            p.deltaFromRev == poiPackStore.installedRev(p.id)
                    }
            }
            // Grid cells with a newer bake come whole again (a cell is a few MB), under the same setting.
            val cells = withContext(Dispatchers.IO) { runCatching { newerCells() }.getOrDefault(emptyMap()).values.flatten() }
            if (!read) { note("manifests unreachable, will retry"); return@launch }
            settingsPrefs.edit().putLong(KEY_AUTO_PATCH_AT, now).apply()
            if (due.isEmpty() && packs.isEmpty() && cells.isEmpty()) { note("nothing to patch"); return@launch }
            if (cells.isNotEmpty()) { note("${cells.size} cell(s) have a newer bake"); host.downloadCells(cells) }
            host.downloadLaunch(appContext.getString(R.string.settings_region_updates)) {
                for ((store, r) in due) {
                    if (_state.value.navigating) break
                    if (store.updateWithDelta(r, onProgress = { }, log = note)) host.forgetOpenPlaceLinks("${r.id} patched")
                }
                for (p in packs) {
                    if (_state.value.navigating) break
                    // A shared parent pack updates through any installed piece it serves.
                    (
                        _state.value.routingRegions.firstOrNull { it.id == p.id }
                            ?: _state.value.routingRegions.firstOrNull { r -> r.id in obfStore.installedIds() && com.lampp.nmaxconnect.feature.map.offline.RegionPacks.packFor(r, listOf(p)) != null }
                        )
                        ?.let { downloadPoiPack(it, update = true) }
                }
                host.refreshPlacesOverlays()
                host.refreshBasemapArchive()
                if (_state.value.routingRegions.isNotEmpty()) refreshRegionUpdates()
            }
        }
    }

    /** Every places archive that belongs to [region]: the ones whose box center falls inside it. The
     *  places catalog is cut finer than the older routing catalog (German states, French regions,
     *  Brazil's five regions), so a whole-country download on that catalog pulls all its pieces, and
     *  a state or province download on the finer catalog pulls just its own. Best-effort and silent. */

    /** The places or basemap archives a region download pulls: the archive with the region's own id,
     *  else every piece whose center lies inside [region] (a country baked in pieces); a region with
     *  no piece of its own inside (a small country inside a bigger box)
     *  still gets the smallest archive covering its center. */
    private fun archivesFor(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion, regions: List<com.lampp.nmaxconnect.feature.map.offline.PmtilesRegionStore.Region>): List<com.lampp.nmaxconnect.feature.map.offline.PmtilesRegionStore.Region> {
        // The bakes share region ids, so the matching archive is the answer. The center rule alone
        // also pulled every archive whose center fell in the region's buffered box: a Northern
        // California download took the whole-state places file, a city test bake and Nevada's
        // places and map (1.5 GB for an 800 MB region, 2026-09-17).
        regions.firstOrNull { it.id == region.id }?.let { return listOf(it) }
        val inside = regions.filter { p -> region.covers((p.s + p.n) / 2, (p.w + p.e) / 2) }
        return inside.ifEmpty {
            listOfNotNull(regions.filter { it.covers((region.s + region.n) / 2, (region.w + region.e) / 2) }.minByOrNull { it.area() })
        }
    }

    /** What a region download adds on top of the routing file and place pack: the places archive
     *  (when that setting is on) and the offline map, in MB, per routing region id. The Offline
     *  page and the routing offer add it to their size, which used to show routing and search only
     *  (a Northern California download read 126 MB and installed about 800). */
    suspend fun regionExtrasMb(routing: List<com.lampp.nmaxconnect.feature.map.offline.RoutingRegion>): Map<String, Int> {
        val places = if (com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.placesWithDownloads.value) {
            runCatching { placesStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.placesManifest()) }.getOrDefault(emptyList())
        } else emptyList()
        val maps = runCatching {
            basemapStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.basemapManifest())
        }.getOrDefault(emptyList())
        return routing.associate { r ->
            r.id to ((archivesFor(r, places) + archivesFor(r, maps)).sumOf { it.sizeMb }).toInt()
        }
    }

    /** Reflect what's installed + fetch the obf region catalog. */
    fun refreshRoutingRegions() {
        _state.update { it.copy(routingInstalledIds = obfStore.installedIds()) }
        scope.launch {
            val regions = regionCatalog.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.obfManifest())
            _state.update { it.copy(routingRegions = regions) }
            val extras = regionExtrasMb(regions)
            _state.update { it.copy(regionExtrasMb = extras) }
            // The pack catalog too (revs + deltas) — Settings compares it against the installed pack
            // revisions to offer "Update places" on stale regions.
            refreshRegionUpdates()
            val packs = poiPackStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.poiPackManifest())
            _state.update {
                it.copy(
                    poiPackRegions = packs,
                    poiPackInstalledRevs = poiPackStore.installedIds().associateWith { id -> poiPackStore.installedRev(id) },
                )
            }
        }
    }

    /** Download + install [region]'s obf for fully-offline routing in that area, then the
     *  region's PLACE pack (whole-region POIs + addresses) so search/geocoding covers it offline too. */
    fun downloadRoutingGraph(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion) {
        if (_state.value.routingDownloadingId != null) return
        host.regionCancel.set(false)
        _state.update { it.copy(routingDownloadingId = region.id, routingDownloadPct = 0, regionDownloadName = region.name) }
        host.downloadLaunch(region.name) {
            val ok = obfStore.download(region, active = { !host.regionCancel.get() }) { pct ->
                _state.update { it.copy(routingDownloadPct = pct) }
            }
            if (ok) obfStore.writeRev(region.id, region.rev)
            _state.update {
                it.copy(routingDownloadingId = null, routingInstalledIds = obfStore.installedIds())
            }
            // Success is announced once the WHOLE region is in (below); canceled stays quiet.
            if (!ok && !host.regionCancel.get()) host.showStatus(appContext.getString(R.string.mapvm_offline_routing_failed))
            // The rest of the region, in ONE flow under one card (2026-09-23): the place pack, the
            // Map places file (Settings > Offline maps toggle, on by default) and the map itself.
            // They used to run as separate silent jobs after the pack's "ready" line, so the card
            // went away while the map, the biggest piece, was still downloading: a user turned
            // Wi-Fi off at "places ready" and got a gray map. "Ready" is said once, at the end.
            if (ok) {
                val packOk = !host.regionCancel.get() && downloadPoiPack(region, chained = true)
                val placesOk = !com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.placesWithDownloads.value ||
                    (
                        !host.regionCancel.get() && fetchRegionArchives(region, placesStore, com.lampp.nmaxconnect.feature.map.core.config.MapLinks.placesManifest(), 1).also {
                            if (it) host.refreshPlacesOverlays()
                        }
                        )
                val mapOk = !host.regionCancel.get() && fetchRegionArchives(region, basemapStore, com.lampp.nmaxconnect.feature.map.core.config.MapLinks.basemapManifest(), 2)
                android.util.Log.i("MapRegion", "${region.id}: pack=$packOk places=$placesOk map=$mapOk canceled=${host.regionCancel.get()}")
                // The whole region now holds everything its grid cells did (SPEC 7.6.5): drop them,
                // or offline search answers from both packs and lists every place twice.
                // Only once the region's own files are really on the phone: both steps above also
                // answer "complete" when nothing is published for the region, when its pack is a
                // big shared one that does not ride along, and when a manifest could not be read.
                if (packOk && placesOk && cellStore.installed().any { it.regionId == region.id } && regionPlacesInstalled(region)) {
                    kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { cellStore.deleteRegion(region.id) } }
                    _state.update { it.copy(cellsInstalled = cellStore.installed()) }
                }
                if (mapOk) {
                    com.lampp.nmaxconnect.feature.map.offline.GlyphPackStore.ensureInstalled(appContext, http)
                    host.ensureWorldBasemap()
                    host.refreshBasemapArchive()
                }
                _state.update { it.copy(regionDownloadName = null, regionFileStep = null) }
                if (!host.regionCancel.get()) {
                    host.showStatus(
                        if (packOk && placesOk && mapOk) appContext.getString(R.string.mapvm_region_ready, region.name)
                        else appContext.getString(R.string.mapvm_region_incomplete, region.name),
                    )
                }
                refreshRegionUpdates()
            } else _state.update { it.copy(regionDownloadName = null) }
            // A "download all" batch continues with the next piece (the queue is empty otherwise).
            host.startNextQueuedRegion()
        }
    }

    /** Pull [region]'s offline place pack (best-effort — regions without a pack just skip). The pack
     *  catalog shares the routing catalog's region ids, so the graph's region row looks itself up.
     *  With [update] set, an installed pack is refreshed: by row-level DELTA when the manifest offers
     *  one matching the installed revision (a few MB), else by full re-download. */
    private suspend fun downloadPoiPack(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion, update: Boolean = false, chained: Boolean = false): Boolean {
        // The region's own pack, or its parent's for a split country or state (RegionPacks). A big
        // shared parent does not ride along with a region download; "Get places" asks for it.
        val pack = com.lampp.nmaxconnect.feature.map.offline.RegionPacks.packFor(region, poiPackStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.poiPackManifest()), poiPackStore.installedIds())
        val installed = pack != null && pack.id in poiPackStore.installedIds()
        if (pack == null || (installed && !update) || (chained && !com.lampp.nmaxconnect.feature.map.offline.RegionPacks.autoWith(region, pack))) {
            if (!chained) _state.update { it.copy(regionDownloadName = null) }
            return true // nothing published for this region, or already here: nothing missing
        }
        _state.update { it.copy(poiPackDownloadingId = pack.id, poiPackDownloadPct = 0, updateStage = 0, regionDownloadName = region.name) }
        val canDelta = installed && pack.deltaUrl != null && poiPackStore.installedRev(pack.id) == pack.deltaFromRev
        var ok = false
        if (canDelta) {
            val t0 = android.os.SystemClock.elapsedRealtime()
            ok = poiPackStore.applyDelta(
                pack,
                onApply = { _state.update { it.copy(updateStage = 1) } },
                onFail = { why -> diag.record("delta", "place pack ${pack.id}: update not applied ($why), downloading the whole pack") },
            ) { pct -> _state.update { it.copy(poiPackDownloadPct = pct) } }
            if (ok) diag.record("delta", "place pack ${pack.id}: update applied in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
        }
        if (!ok && !host.regionCancel.get()) { // no delta path (or it failed) → full download replaces the pack
            _state.update { it.copy(updateStage = if (canDelta) 2 else 0, poiPackDownloadPct = 0) }
            ok = poiPackStore.download(pack, active = { !host.regionCancel.get() }) { pct -> _state.update { it.copy(poiPackDownloadPct = pct) } }
        }
        _state.update {
            it.copy(
                poiPackDownloadingId = null, updateStage = 0, regionDownloadName = if (chained) it.regionDownloadName else null,
                poiPackInstalledIds = poiPackStore.installedIds(),
                poiPackInstalledRevs = poiPackStore.installedIds().associateWith { id -> poiPackStore.installedRev(id) },
            )
        }
        // In a region download the one "ready" line comes at the very end (downloadRoutingGraph).
        if (ok && !chained) host.showStatus(appContext.getString(R.string.mapvm_poipack_ready, region.name))
        return ok
    }

    /** The region's place pack is installed, and its places archives too when those ride along. */
    private suspend fun regionPlacesInstalled(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion): Boolean {
        val pack = runCatching {
            com.lampp.nmaxconnect.feature.map.offline.RegionPacks.packFor(region, poiPackStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.poiPackManifest()), poiPackStore.installedIds())
        }.getOrNull()
        if (pack == null || pack.id !in poiPackStore.installedIds()) return false
        if (!com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.placesWithDownloads.value) return true
        val picks =
            archivesFor(
                region,
                runCatching {
                    placesStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.placesManifest())
                }.getOrDefault(emptyList())
            )
        return picks.isNotEmpty() && picks.all { it.id in placesStore.installedIds() }
    }

    /** The region's places or map archives that are not installed yet, downloaded one by one with
     *  the region card showing [step] (1 places file, 2 map) and the percent; stops on cancel.
     *  True when everything the region needs from [store] is installed afterwards. */
    private suspend fun fetchRegionArchives(
        region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion,
        store: com.lampp.nmaxconnect.feature.map.offline.PmtilesRegionStore,
        manifestUrl: String,
        step: Int,
    ): Boolean {
        val picks = archivesFor(region, runCatching { store.manifest(manifestUrl) }.getOrDefault(emptyList()))
        var ok = true
        for (p in picks) {
            if (host.regionCancel.get()) return false
            if (p.id in store.installedIds()) continue
            _state.update { it.copy(regionFileStep = step, regionFilePct = 0, regionDownloadName = it.regionDownloadName ?: region.name) }
            val got = store.download(p, active = { !host.regionCancel.get() }) { pct -> _state.update { it.copy(regionFilePct = pct) } }
            if (!got) ok = false
        }
        _state.update { it.copy(regionFileStep = null) }
        return ok // no archive published for the region counts as complete: there is nothing to finish
    }

    /** Which installed pieces of each region have a newer bake in their manifests: the routing obf
     *  (rev on the catalog row), the places archives and the basemap archives whose box centers sit
     *  inside the region. Runs with the catalog refresh (Offline maps open) and after an update. */
    private suspend fun refreshRegionUpdates() {
        val regions = _state.value.routingRegions
        val placesAll = runCatching {
            placesStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.placesManifest())
        }.getOrDefault(emptyList())
        val mapsAll = runCatching {
            basemapStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.basemapManifest())
        }.getOrDefault(emptyList())
        val places = placesStore.updatable(placesAll)
        val maps = basemapStore.updatable(mapsAll)
        val out = HashMap<String, MutableList<String>>()
        for (r in regions) {
            if (r.id !in _state.value.routingInstalledIds) continue
            val kinds = ArrayList<String>()
            if (r.rev > obfStore.installedRev(r.id) && obfStore.installedRev(r.id) > 0) kinds += "routing"
            fun inside(s: Double, w: Double, n: Double, e: Double) = r.covers((s + n) / 2, (w + e) / 2)
            // A piece that never arrived counts as an update too (2026-09-23): a region download cut
            // short before its map (Wi-Fi off, the app killed) left a gray map with no way to fetch it.
            val placesMissing = com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.placesWithDownloads.value &&
                archivesFor(r, placesAll).any { it.id !in placesStore.installedIds() }
            val mapMissing = archivesFor(r, mapsAll).any { it.id !in basemapStore.installedIds() }
            if (placesMissing || places.any { inside(it.s, it.w, it.n, it.e) }) kinds += "places"
            if (mapMissing || maps.any { inside(it.s, it.w, it.n, it.e) }) kinds += "map"
            if (kinds.isNotEmpty()) out[r.id] = kinds
        }
        _state.update { it.copy(regionUpdates = out) }
    }

    /** Installed grid cells whose manifest rev is newer than the installed one, by region
     *  (SPEC 7.6.5). A cell is small, so its update is the whole zip again. */
    private suspend fun newerCells(): Map<String, List<com.lampp.nmaxconnect.feature.map.offline.CellStore.Cell>> {
        val installed = cellStore.installed()
        if (installed.isEmpty()) return emptyMap()
        val byId = cellStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.cellsManifest()).associateBy { it.id }
        return installed.mapNotNull { c -> byId[c.id]?.takeIf { it.rev > c.rev } }.groupBy { it.regionId }
    }

    /**
     * Bring one archive up to the manifest's revision: the published delta when there is one that
     * fits what is installed, the whole file otherwise.
     *
     * Every attempt is recorded (diagnostics ring, kind "delta", plus logcat MapDelta) with what
     * it cost and why it fell back, because the failure worth seeing is not a crash: it is a region
     * that silently downloads itself whole every week while a patch sits published beside it.
     */
    private suspend fun refreshArchive(
        store: com.lampp.nmaxconnect.feature.map.offline.PmtilesRegionStore,
        region: com.lampp.nmaxconnect.feature.map.offline.PmtilesRegionStore.Region,
        step: Int? = null, // 1 = places, 2 = map: shown on the map card and the region's row
    ) {
        val progress: (Int) -> Unit = { pct -> _state.update { it.copy(regionFileStep = step ?: it.regionFileStep, regionFilePct = pct) } }
        val note: (String) -> Unit = { line ->
            com.lampp.nmaxconnect.feature.map.ui.RegionUpdates.lastResult.value = line
            diag.record("delta", line)
            android.util.Log.d("MapDelta", line)
        }
        // A tapped Update always tries the patch first; the update setting only governs automatic ones.
        _state.update { it.copy(updateStage = 0, regionFileStep = step ?: it.regionFileStep, regionFilePct = 0) }
        if (region.delta != null) {
            val done = store.updateWithDelta(region, onProgress = progress, log = note, onApply = { _state.update { it.copy(updateStage = 1) } })
            if (done) { _state.update { it.copy(updateStage = 0) }; host.forgetOpenPlaceLinks("${region.id} updated"); return }
            // The patch did not apply (the note above says why): the whole file, and the card says so.
            _state.update { it.copy(updateStage = 2, regionFilePct = 0) }
        }
        val size = region.sizeMb
        // Over the installed copy, never after deleting it: a failed download keeps the region.
        val ok = store.download(region, replace = true, active = { !host.regionCancel.get() }, onProgress = progress)
        if (ok) host.forgetOpenPlaceLinks("${region.id} redownloaded")
        _state.update { it.copy(updateStage = 0) }
        note("${region.id}: full download of ${"%.0f".format(size)} MB ${if (ok) "done" else "FAILED"}")
    }

    /** Refresh everything installed for [region] that has a newer bake: the place pack (delta when
     *  offered), then every places and basemap archive inside the region, then the routing obf. One
     *  tap on the row's Update button; the progress card shows the region's name throughout. */
    fun updateRegion(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion) {
        if (_state.value.poiPackDownloadingId != null || _state.value.routingDownloadingId != null || _state.value.regionUpdatingId != null) return
        host.regionCancel.set(false)
        _state.update { it.copy(regionUpdatingId = region.id, regionDownloadName = region.name, regionFilePct = 0) }
        host.downloadLaunch(region.name) { updateRegionNow(region) }
    }

    /** Every installed region with a newer bake of its pack, places, map or routing file: the
     *  rows' own Update test, for [updateAllRegions] (issue #801). */
    fun regionsWithUpdates(s: MapUiState = _state.value): List<com.lampp.nmaxconnect.feature.map.offline.RoutingRegion> =
        s.routingRegions.filter { r ->
            r.id in s.routingInstalledIds && (
                s.regionUpdates.containsKey(r.id) ||
                    packFor(r)?.let { p -> p.id in s.poiPackInstalledIds && p.rev > (s.poiPackInstalledRevs[p.id] ?: 0) } == true
                )
        }

    @Volatile private var updatingAll = false

    /** The rows' Update for every region that has one, in turn under one download card (issue
     *  #801). Cancel stops after the region in hand. */
    fun updateAllRegions() {
        if (_state.value.poiPackDownloadingId != null || _state.value.routingDownloadingId != null || _state.value.regionUpdatingId != null) return
        val regions = regionsWithUpdates()
        if (regions.isEmpty()) return
        host.regionCancel.set(false)
        updatingAll = true
        _state.update { it.copy(regionUpdatingId = regions.first().id, regionDownloadName = regions.first().name, regionFilePct = 0) }
        host.downloadLaunch(appContext.getString(R.string.settings_region_updates)) {
            try {
                for (region in regions) {
                    if (host.regionCancel.get()) break
                    _state.update { it.copy(regionUpdatingId = region.id, regionDownloadName = region.name, regionFilePct = 0) }
                    updateRegionNow(region)
                }
            } finally {
                updatingAll = false
                _state.update { it.copy(regionDownloadName = null, regionFileStep = null, regionUpdatingId = null, updateStage = 0) }
                refreshRegionUpdates()
            }
        }
    }

    /** One region's update, the body of [updateRegion]: the pack, then the places, the map and
     *  the routing file, each only when newer, with the row's state along the way. */
    private suspend fun updateRegionNow(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion) {
        try {
            val kinds = _state.value.regionUpdates[region.id].orEmpty()
            val packRegion = packFor(region) // its own pack or its parent's
            if (packRegion != null && packRegion.id in poiPackStore.installedIds() && packRegion.rev > poiPackStore.installedRev(packRegion.id)) {
                downloadPoiPack(region, update = true)
            }
            fun inside(s: Double, w: Double, n: Double, e: Double) = region.covers((s + n) / 2, (w + e) / 2)
            if ("places" in kinds) {
                placesStore.updatable(placesStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.placesManifest()))
                    .filter { inside(it.s, it.w, it.n, it.e) }
                    .forEach { if (!host.regionCancel.get()) refreshArchive(placesStore, it, step = 1) }
                if (com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.placesWithDownloads.value && !host.regionCancel.get()) {
                    fetchRegionArchives(region, placesStore, com.lampp.nmaxconnect.feature.map.core.config.MapLinks.placesManifest(), 1)
                }
                host.refreshPlacesOverlays()
            }
            if ("map" in kinds) {
                basemapStore.updatable(basemapStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.basemapManifest()))
                    .filter { inside(it.s, it.w, it.n, it.e) }
                    .forEach { if (!host.regionCancel.get()) refreshArchive(basemapStore, it, step = 2) }
                if (!host.regionCancel.get() && fetchRegionArchives(region, basemapStore, com.lampp.nmaxconnect.feature.map.core.config.MapLinks.basemapManifest(), 2)) {
                    com.lampp.nmaxconnect.feature.map.offline.GlyphPackStore.ensureInstalled(appContext, http)
                    host.ensureWorldBasemap()
                }
                host.refreshBasemapArchive()
            }
            if ("routing" in kinds && !host.regionCancel.get()) {
                _state.update { it.copy(routingDownloadingId = region.id, routingDownloadPct = 0, regionDownloadName = region.name) }
                val ok = obfStore.download(region, active = { !host.regionCancel.get() }) { pct -> _state.update { it.copy(routingDownloadPct = pct) } }
                if (ok) obfStore.writeRev(region.id, region.rev)
                _state.update { it.copy(routingDownloadingId = null, routingInstalledIds = obfStore.installedIds()) }
            }
        } finally {
            // In an Update all the next region's id follows at once; the run's own end clears it.
            _state.update {
                it.copy(regionDownloadName = null, regionFileStep = null, regionUpdatingId = if (updatingAll) it.regionUpdatingId else null, updateStage = 0)
            }
            refreshRegionUpdates()
        }
    }

    /** The newest bake installed for [region], its routing file's or its place pack's, as the
     *  catalog's revision (a yyyymmdd date), 0 when nothing is installed (issue #801). */
    fun regionInstalledRev(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion): Int {
        val pack = packFor(region)?.let { p -> _state.value.poiPackInstalledRevs[p.id] ?: 0 } ?: 0
        return maxOf(obfStore.installedRev(region.id), pack)
    }

    /** [region]'s place pack from the cached catalog: its own, or its parent's (RegionPacks). */
    fun packFor(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion): com.lampp.nmaxconnect.feature.map.offline.RoutingRegion? =
        com.lampp.nmaxconnect.feature.map.offline.RegionPacks.packFor(region, _state.value.poiPackRegions, _state.value.poiPackInstalledIds)

    /** The pack a download of [region] brings along by itself, for its size estimate. */
    fun autoPackFor(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion): com.lampp.nmaxconnect.feature.map.offline.RoutingRegion? =
        packFor(region)?.takeIf {
            com.lampp.nmaxconnect.feature.map.offline.RegionPacks.autoWith(region, it) && it.id !in _state.value.poiPackInstalledIds
        }

    /** Settings "Get places" / "Update places" on an installed routing region — pulls or refreshes just
     *  the place pack. Says so when the region has no pack published yet (the catalog builds out region
     *  by region), instead of silently doing nothing. */
    fun downloadPoiPackFor(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion, update: Boolean = false) {
        if (_state.value.poiPackDownloadingId != null || _state.value.routingDownloadingId != null) return
        host.regionCancel.set(false)
        host.downloadLaunch(region.name) {
            val available = com.lampp.nmaxconnect.feature.map.offline.RegionPacks.packFor(region, poiPackStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.poiPackManifest())) != null
            if (!available) {
                host.showStatus(appContext.getString(R.string.mapvm_poipack_unavailable, region.name))
                return@downloadLaunch
            }
            downloadPoiPack(region, update = update)
        }
    }

    fun deleteRoutingGraph(id: String) {
        obfStore.delete(id)
        // The place pack rides with the region: remove them together. A shared parent pack stays
        // while another installed piece of the same country or state still uses it.
        val region = _state.value.routingRegions.firstOrNull { it.id == id }
        val pack = region?.let { packFor(it) }
        val packId = pack?.id ?: id
        val stillUsed = pack != null && _state.value.routingRegions.any { r ->
            r.id != id && r.id in obfStore.installedIds() && packFor(r)?.id == packId
        }
        if (!stillUsed) poiPackStore.delete(packId)
        runCatching { cellStore.deleteRegion(id) } // and any grid cells of it (their places slices sit inside its box anyway)
        // The open places archives that came with this region go too: any whose bbox center sits
        // inside the region's box, plus a same-id archive.
        runCatching {
            val box = host.routingRegionBox(id)
            (listOf(id) + (box?.let { placesStore.idsInside(it[0], it[1], it[2], it[3]) } ?: emptyList()))
                .distinct().forEach { placesStore.delete(it) }
            (listOf(id) + (box?.let { basemapStore.idsInside(it[0], it[1], it[2], it[3]) } ?: emptyList()))
                .distinct().forEach { basemapStore.delete(it) }
        }
        host.refreshPlacesOverlays()
        (routeEngine as? com.lampp.nmaxconnect.feature.map.core.data.ObfRouteEngine)?.shutdown() // drop cached readers for the removed region
        _state.update {
            it.copy(routingInstalledIds = obfStore.installedIds(), poiPackInstalledIds = poiPackStore.installedIds(), cellsInstalled = cellStore.installed())
        }
        host.showStatus(appContext.getString(R.string.mapvm_offline_routing_removed))
    }

    /** When a map region is downloaded for offline use, also pull its POIs from
     *  OSM/Overpass into the on-device index so search works there with no signal. */
    fun downloadOfflinePois(south: Double, west: Double, north: Double, east: Double) {
        host.downloadLaunch(appContext.getString(R.string.download_label_offline_places)) {
            // PACK FIRST (issue #304, 2026-09-13). The place pack for the region that contains this
            // area is built on CI from a Geofabrik extract and already holds every POI, address and
            // street the Overpass queries below used to fetch live, for the whole region rather
            // than a 15 km box. Saving an area also pulls the region's graph, and the graph's
            // completion pulls its pack, so where a pack exists in the catalog the public Overpass
            // servers are not asked at all. The live path survives only for an area no pack
            // covers, which after the world catalog is nowhere Geofabrik publishes.
            val cLat0 = (south + north) / 2.0
            val cLng0 = (west + east) / 2.0
            // The ROUTING region holding the area, then its pack through RegionPacks (its own or its
            // parent's). A box test on the pack catalog alone named packs that do not hold the
            // area: Andorra's center sits in Spain's box, and Spain's pack has no Andorra in it.
            val region = runCatching {
                regionCatalog.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.obfManifest())
            }.getOrDefault(emptyList())
                .filter { it.covers(cLat0, cLng0) }
                .minByOrNull { it.boxArea() }
            val packs = runCatching {
                poiPackStore.manifest(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.poiPackManifest())
            }.getOrDefault(emptyList())
            val pack = region?.let { com.lampp.nmaxconnect.feature.map.offline.RegionPacks.packFor(it, packs, poiPackStore.installedIds()) }
            if (region != null && pack != null) {
                when {
                    pack.id in poiPackStore.installedIds() -> Unit // already searchable offline
                    // A big shared parent pack is never pulled without asking: say where to get it.
                    !com.lampp.nmaxconnect.feature.map.offline.RegionPacks.autoWith(region, pack) ->
                        host.showStatus(appContext.getString(R.string.mapvm_area_pack_big, pack.name.substringBefore(" (").trim()))
                    // Region installed before packs existed (or the pack download failed): fetch it now.
                    region.id in obfStore.installedIds() -> downloadPoiPackFor(region)
                    // Otherwise the region download this save triggered brings the pack with it.
                    else -> host.showStatus(appContext.getString(R.string.mapvm_area_uses_pack, pack.name))
                }
                return@downloadLaunch
            }
            val pois = withContext(Dispatchers.IO) { OverpassPois.fetch(http, south, west, north, east) }
            if (pois.isNotEmpty()) {
                withContext(Dispatchers.IO) { offlinePoiStore.add(pois) }
                host.showStatus(appContext.getString(R.string.mapvm_saved_places_offline, pois.size))
            }
            // Also pull the address data so offline search can GEOCODE an arbitrary typed address and route
            // to it. Geocoding wants coverage well beyond the few blocks of tiles on screen, so this fetch
            // is PADDED to a ~15 km minimum span around the viewport center — a downloaded area then routes
            // to an address across the whole metro, not just what was visible. Two OSM sources:
            //   • addr:housenumber points → house-precise where mapped,
            //   • named road centerlines → street-level fallback where OSM has the road but no house numbers
            //     (the reality in new US suburbs — houses are thin, streets are complete).
            // Big bodies, so the no-call-timeout client (the shared 12 s scrape cap would abort mid-read).
            val cLat = (south + north) / 2.0
            val cLng = (west + east) / 2.0
            val aS = minOf(south, cLat - GEOCODE_PAD_DEG)
            val aN = maxOf(north, cLat + GEOCODE_PAD_DEG)
            val aW = minOf(west, cLng - GEOCODE_PAD_DEG)
            val aE = maxOf(east, cLng + GEOCODE_PAD_DEG)
            val addrs = withContext(Dispatchers.IO) {
                runCatching { OverpassPois.fetchAddresses(offlineDownloadHttp, aS, aW, aN, aE) }.getOrDefault(emptyList())
            }
            if (addrs.isNotEmpty()) withContext(Dispatchers.IO) { addressStore.add(addrs) }
            val streets = withContext(Dispatchers.IO) {
                runCatching { OverpassPois.fetchStreets(offlineDownloadHttp, aS, aW, aN, aE) }.getOrDefault(emptyList())
            }
            if (streets.isNotEmpty()) withContext(Dispatchers.IO) { addressStore.addStreets(streets) }
            // One combined notice: N addresses over M streets are now routable offline.
            val streetNames = streets.map { it.street }.distinct().size
            if (addrs.isNotEmpty() || streets.isNotEmpty()) {
                host.showStatus(appContext.getString(R.string.mapvm_saved_addresses_offline, addrs.size, streetNames))
            }
        }
    }

    /** How many offline address+street rows are indexed. Settings uses this to decide whether to nudge a
     *  user whose SAVED areas predate the geocoder (they have tiles/POIs but no address data). */
    fun offlineAddressCount(cb: (Int) -> Unit) {
        scope.launch {
            val n = withContext(Dispatchers.IO) {
                runCatching { addressStore.count() + addressStore.streetCount() }.getOrDefault(0)
            }
            cb(n)
        }
    }

    /** Re-fetch offline POIs + the address/street index for every already-saved map area, so areas
     *  downloaded before the geocoder existed become address-searchable without the user hunting each one
     *  down. Each area runs the same padded fetch as a fresh download. */
    fun refreshOfflineDataForSavedAreas() {
        com.lampp.nmaxconnect.feature.map.offline.OfflineMaps.list(appContext) { regions ->
            regions.forEach { r ->
                com.lampp.nmaxconnect.feature.map.offline.OfflineMaps.boundsOf(r)?.let { b ->
                    downloadOfflinePois(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast)
                }
            }
        }
    }

    /** OkHttp with the scrape-bounding call-timeout removed (see the offline-download rule) — for the
     *  large Overpass address body only; the shared [http] stays for the small POI fetch. */
    private val offlineDownloadHttp by lazy {
        http.newBuilder()
            .callTimeout(java.time.Duration.ZERO)
            .readTimeout(java.time.Duration.ofSeconds(120))
            .build()
    }
}
