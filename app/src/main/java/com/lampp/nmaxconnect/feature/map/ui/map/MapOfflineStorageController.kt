package com.lampp.nmaxconnect.feature.map.ui.map

import android.content.Context
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.ui.map.MapViewModel.Companion.CELLS_DOWNLOAD_ID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Offline storage, grid cells and download launch/cancel/queue, split out of
 * [MapViewModel].
 */
internal class MapOfflineStorageController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val _state: MutableStateFlow<MapUiState>,
    private val poiPackStore: com.lampp.nmaxconnect.feature.map.offline.PoiPackStore,
    private val obfStore: com.lampp.nmaxconnect.feature.map.offline.ObfStore,
    private val overlayStore: com.lampp.nmaxconnect.feature.map.offline.OverlayTileStore,
    private val placesStore: com.lampp.nmaxconnect.feature.map.offline.PlacesTileStore,
    private val basemapStore: com.lampp.nmaxconnect.feature.map.offline.BasemapTileStore,
    private val cellStore: com.lampp.nmaxconnect.feature.map.offline.CellStore,
    private val routeEngine: com.lampp.nmaxconnect.feature.map.core.data.RouteEngine,
    private val host: Host,
) {
    interface Host {
        fun flashStatus(msg: String, millis: Long = 4500L)
        fun showStatus(msg: String, voiceAction: Boolean = false)
        fun placeCacheDir(): java.io.File
        fun refreshPlacesOverlays()
        fun refreshBasemapArchive()
        fun downloadRoutingGraph(region: com.lampp.nmaxconnect.feature.map.offline.RoutingRegion)
    }

    /** Launch a long download OUTSIDE viewModelScope so it survives the UI (issue #212): the work
     *  rides the app-lifetime [com.lampp.nmaxconnect.feature.map.download.DownloadWork] scope and [com.lampp.nmaxconnect.feature.map.download.DownloadService]
     *  holds a dataSync foreground service (quiet notification) for its duration - backgrounding or
     *  swiping the app away no longer kills an in-flight voice/region/update download. Progress
     *  writes to a cleared ViewModel's state are inert; installed-ness is derived from disk at the
     *  next init, so a download that outlives the UI still lands. */
    fun downloadLaunch(label: String, block: suspend () -> Unit) {
        com.lampp.nmaxconnect.feature.map.download.DownloadWork.scope.launch {
            com.lampp.nmaxconnect.feature.map.download.DownloadService.begin(appContext, label)
            try {
                block()
            } finally {
                com.lampp.nmaxconnect.feature.map.download.DownloadService.end(appContext, label)
            }
        }
    }

    // Per-kind cancel flags (user 2026-07-23: every download gets a Cancel). The store loops poll
    // these per chunk (`active` param) and abort into their normal failure cleanup; the flag is
    // reset at the START of each download so a stale cancel can't kill the next one. Canceled
    // downloads suppress the "failed" toast - the card disappearing IS the feedback.
    val regionCancel = java.util.concurrent.atomic.AtomicBoolean(false)

    fun cancelRegionDownload() {
        regionQueue.clear()
        _state.update { it.copy(regionQueueLeft = 0, regionQueueTotal = 0) }
        regionCancel.set(true) // covers the graph AND its chained place pack
    }

    /** The pieces of a split country waiting their turn: [downloadRoutingGraphs] fills it, the end
     *  of each region download pops the next. One download at a time keeps the progress card and
     *  the cancel button honest. */
    private val regionQueue = ArrayDeque<com.lampp.nmaxconnect.feature.map.offline.RoutingRegion>()

    /** Download every region in [regions] that is not installed yet, one after another (a whole
     *  country from its state or province pieces). */
    fun downloadRoutingGraphs(regions: List<com.lampp.nmaxconnect.feature.map.offline.RoutingRegion>) {
        if (_state.value.routingDownloadingId != null) return
        val todo = regions.filter { it.id !in _state.value.routingInstalledIds }
        if (todo.isEmpty()) return
        regionQueue.clear()
        regionQueue.addAll(todo.drop(1))
        _state.update { it.copy(regionQueueLeft = regionQueue.size, regionQueueTotal = todo.size) }
        host.downloadRoutingGraph(todo.first())
    }

    fun startNextQueuedRegion() {
        val next = if (regionCancel.get()) null else regionQueue.removeFirstOrNull()
        if (next == null) {
            regionQueue.clear()
            _state.update { it.copy(regionQueueLeft = 0, regionQueueTotal = 0) }
            return
        }
        _state.update { it.copy(regionQueueLeft = regionQueue.size) }
        host.downloadRoutingGraph(next)
    }

    suspend fun offlineStorageBreakdown(): MapViewModel.OfflineStorage = kotlinx.coroutines.withContext(Dispatchers.IO) {
        fun mbOf(f: java.io.File): Int = when {
            !f.exists() -> 0
            f.isFile -> (f.length() / (1024 * 1024)).toInt()
            else -> (f.walkBottomUp().filter { it.isFile }.sumOf { it.length() } / (1024 * 1024)).toInt()
        }
        val files = appContext.filesDir
        val data = com.lampp.nmaxconnect.feature.map.offline.StorageLocation.root(appContext)
        MapViewModel.OfflineStorage(
            // MapLibre keeps saved areas AND the browsing cache in one database (.mapbox);
            // the downloaded building/address overlays are map data too, and so are the label
            // glyph pack the offline basemap needs (~200 MB) and the baked road features.
            mapsMb = mbOf(java.io.File(files, ".mapbox")) + mbOf(java.io.File(files, "mbgl-offline.db")) +
                mbOf(java.io.File(data, "overlays")) + mbOf(java.io.File(data, "basemap")) +
                mbOf(java.io.File(data, "glyphs")) + mbOf(java.io.File(files, "roadfeatures")),
            routingMb = mbOf(java.io.File(data, "obf")),
            // The packs AND the places archives a region download pulls: both are the place data
            // behind the map's businesses, and leaving the archives out of the only storage screen
            // made a few hundred MB invisible.
            placesMb = mbOf(java.io.File(data, "poipacks")) + mbOf(java.io.File(data, "places")),
        )
    }

    /** Everything downloaded for offline use, gone (issue #601): every saved area, every region's
     *  routing, place pack, places and basemap archives, the building and address overlays (which
     *  ride along with an area save and had NO delete path of their own), the road features, any
     *  legacy graph tree, the basemap's label glyph pack, and the browsing cache; then MapLibre's database is PACKED so the file
     *  actually shrinks. Files a per-region delete could not reach (an archive whose id left the
     *  catalog when a country was re-split) go too: after the stores have deleted what they know,
     *  every remaining file under their folders is swept, keeping only the index files. Voices and
     *  speech models are not offline map data and are left alone. */

    /** Move downloaded regions to [target] (StorageLocation.INTERNAL / SD, issue #613). Every open
     *  file is let go first (routing readers, place packs, the map's archive sources); nothing is
     *  deleted until every file has copied, and MapLibre moves its saved-area database itself. */
    fun moveOfflineStorage(target: String) {
        val loc = com.lampp.nmaxconnect.feature.map.offline.StorageLocation
        val s = _state.value
        if (s.storageMovePct != null) return
        if (s.routingDownloadingId != null || s.poiPackDownloadingId != null || s.regionUpdatingId != null || s.navigating) {
            host.flashStatus(appContext.getString(R.string.settings_storage_busy)); return
        }
        val from = loc.root(appContext)
        val to = loc.rootFor(appContext, target) ?: run { host.flashStatus(appContext.getString(R.string.settings_storage_no_card)); return }
        if (from.absolutePath == to.absolutePath) { loc.set(appContext, target); return }
        regionCancel.set(false)
        _state.update { it.copy(storageMovePct = 0) }
        downloadLaunch(appContext.getString(R.string.settings_storage)) {
            var ok = false
            try {
                val need = kotlinx.coroutines.withContext(Dispatchers.IO) { loc.sizeOf(from) }
                if (to.usableSpace < need + 64L * 1024 * 1024) {
                    host.flashStatus(appContext.getString(R.string.settings_storage_no_space, (need / (1024 * 1024)).toInt()))
                    return@downloadLaunch
                }
                (routeEngine as? com.lampp.nmaxconnect.feature.map.core.data.ObfRouteEngine)?.shutdown()
                com.lampp.nmaxconnect.feature.map.core.data.OfflinePacks.reload(emptyList())
                _state.update {
                    it.copy(placesOverlays = emptyList(), basemapArchive = null, buildingOverlays = emptyList(), addressOverlays = emptyList())
                }
                delay(600) // let the map drop its archive sources
                ok = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    loc.move(from, to, active = { !regionCancel.get() }) { pct ->
                        _state.update { st -> if (st.storageMovePct == pct) st else st.copy(storageMovePct = pct) }
                    }
                }
                if (ok) {
                    loc.set(appContext, target)
                    // MapLibre's path change opens a new database and carries nothing over, so its
                    // saved areas move in two steps: park it in a temp folder (which closes the old
                    // file), copy the file, then open it at the destination.
                    suspend fun setPath(path: String) = kotlinx.coroutines.withTimeoutOrNull(60_000) {
                        kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
                            val done = { if (cont.isActive) cont.resumeWith(Result.success(Unit)) }
                            org.maplibre.android.storage.FileSource.setResourcesCachePath(
                                appContext, path,
                                object : org.maplibre.android.storage.FileSource.ResourcesCachePathChangeCallback {
                                    override fun onSuccess(path: String) = done()
                                    override fun onError(message: String) { android.util.Log.w("MapStorage", "map database: $message"); done() }
                                }
                            )
                        }
                    }
                    val oldDb = java.io.File(org.maplibre.android.storage.FileSource.getResourcesCachePath(appContext), "mbgl-offline.db")
                    val park = java.io.File(appContext.cacheDir, "mbgl-park").apply { mkdirs() }
                    setPath(park.absolutePath)
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        runCatching {
                            if (oldDb.isFile && oldDb.parentFile?.absolutePath != to.absolutePath) {
                                val newDb = java.io.File(to, "mbgl-offline.db")
                                oldDb.copyTo(newDb, overwrite = true)
                                if (newDb.length() == oldDb.length()) oldDb.delete()
                            }
                        }
                    }
                    setPath(to.absolutePath)
                    kotlinx.coroutines.withContext(Dispatchers.IO) { park.deleteRecursively() }
                }
                host.flashStatus(appContext.getString(if (ok) R.string.settings_storage_moved else R.string.settings_storage_failed))
            } finally {
                _state.update { it.copy(storageMovePct = null) }
                poiPackStore.registerPacks()
                (routeEngine as? com.lampp.nmaxconnect.feature.map.core.data.ObfRouteEngine)?.shutdown()
                _state.update { it.copy(routingInstalledIds = obfStore.installedIds(), poiPackInstalledIds = poiPackStore.installedIds()) }
                host.refreshPlacesOverlays()
                host.refreshBasemapArchive()
                android.util.Log.d("MapStorage", "move to $target ${if (ok) "done" else "not done"}")
            }
        }
    }

    fun cancelStorageMove() = regionCancel.set(true)

    fun deleteAllOfflineData() {
        scope.launch {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { com.lampp.nmaxconnect.feature.map.core.data.PlaceCache.clear(host.placeCacheDir()) }
                runCatching { obfStore.installedIds().forEach { obfStore.delete(it) } }
                runCatching { poiPackStore.installedIds().forEach { poiPackStore.delete(it) } }
                runCatching { placesStore.installedIds().forEach { placesStore.delete(it) } }
                runCatching { basemapStore.installedIds().forEach { basemapStore.delete(it) } }
                runCatching { overlayStore.installedIds().forEach { overlayStore.delete(it) } }
                val keep = setOf("index.json", "revs.json", "dead.json")
                runCatching { cellStore.clearIndex() }
                for (folder in listOf("obf", "poipacks", "places", "basemap", "overlays", "roadfeatures", "graphs", "cells", "fuelgb")) {
                    val base = if (folder in com.lampp.nmaxconnect.feature.map.offline.StorageLocation.FOLDERS) com.lampp.nmaxconnect.feature.map.offline.StorageLocation.root(appContext) else appContext.filesDir
                    java.io.File(base, folder).listFiles()?.forEach { f ->
                        if (f.name !in keep) runCatching { if (f.isDirectory) f.deleteRecursively() else f.delete() }
                    }
                }
                // The label glyph pack only serves the offline basemap, which is gone now; it comes
                // back with the next basemap download (and heals itself if one is ever installed
                // without it).
                runCatching { com.lampp.nmaxconnect.feature.map.offline.GlyphPackStore.delete(appContext) }
            }
            (routeEngine as? com.lampp.nmaxconnect.feature.map.core.data.ObfRouteEngine)?.shutdown()
            kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
                com.lampp.nmaxconnect.feature.map.offline.OfflineMaps.deleteAll(appContext) { if (cont.isActive) cont.resumeWith(Result.success(Unit)) }
            }
            clearMapCache(flash = false)
            kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
                com.lampp.nmaxconnect.feature.map.offline.OfflineMaps.packDatabase(appContext) { if (cont.isActive) cont.resumeWith(Result.success(Unit)) }
            }
            _state.update {
                it.copy(
                    routingInstalledIds = obfStore.installedIds(), poiPackInstalledIds = poiPackStore.installedIds(), cellsInstalled = emptyList(),
                    placesOverlays = emptyList(), basemapArchive = null, buildingOverlays = emptyList(), addressOverlays = emptyList(),
                )
            }
            host.refreshPlacesOverlays()
            host.flashStatus(appContext.getString(R.string.mapvm_offline_all_deleted))
        }
    }

    /** Clear MapLibre's ambient (browsing) tile cache. Saved offline areas are untouched -
     *  clearAmbientCache only drops the cache the map filled while browsing. Packs the database
     *  after, so the cleared bytes leave the file (issue #601). */
    suspend fun clearMapCache(flash: Boolean = true): Unit = kotlinx.coroutines.withContext(Dispatchers.Main) {
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            runCatching {
                org.maplibre.android.offline.OfflineManager.getInstance(appContext).clearAmbientCache(
                    object : org.maplibre.android.offline.OfflineManager.FileSourceCallback {
                        override fun onSuccess() { if (cont.isActive) cont.resumeWith(Result.success(Unit)) }
                        override fun onError(message: String) { if (cont.isActive) cont.resumeWith(Result.success(Unit)) }
                    },
                )
            }.onFailure { if (cont.isActive) cont.resumeWith(Result.success(Unit)) }
        }
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            com.lampp.nmaxconnect.feature.map.offline.OfflineMaps.packDatabase(appContext) { if (cont.isActive) cont.resumeWith(Result.success(Unit)) }
        }
        if (flash) host.flashStatus(appContext.getString(R.string.settings_map_cache_cleared))
    }

    /**
     * Pull [cells] one after another under the region download card (SPEC 7.6): each zip installs
     * its obf, place pack and places slice into the same stores a region download fills, so
     * routing, offline search and the places layer pick them up with no further step. The map of
     * the framed area is the picker's own tile save; the cells add directions and places for it.
     * Cancel is the card's; a canceled or failed cell leaves the ones before it installed.
     */
    fun downloadCells(cells: List<com.lampp.nmaxconnect.feature.map.offline.CellStore.Cell>) {
        if (_state.value.routingDownloadingId != null) return
        val name = cells.first().regionName
        regionCancel.set(false)
        _state.update { it.copy(routingDownloadingId = CELLS_DOWNLOAD_ID, routingDownloadPct = 0, regionDownloadName = name) }
        downloadLaunch(name) {
            var got = 0
            try {
                for ((i, cell) in cells.withIndex()) {
                    if (regionCancel.get()) break
                    _state.update {
                        it.copy(routingDownloadPct = 0, regionDownloadName = appContext.getString(R.string.mapvm_cells_progress, name, i + 1, cells.size))
                    }
                    val ok = cellStore.download(cell, active = { !regionCancel.get() }) { pct -> _state.update { it.copy(routingDownloadPct = pct) } }
                    if (ok) got++ else if (!regionCancel.get()) break
                }
            } finally {
                poiPackStore.registerPacks()
                (routeEngine as? com.lampp.nmaxconnect.feature.map.core.data.ObfRouteEngine)?.shutdown() // re-read the region index with the new cells
                _state.update {
                    it.copy(
                        routingDownloadingId = null, regionDownloadName = null,
                        routingInstalledIds = obfStore.installedIds(), poiPackInstalledIds = poiPackStore.installedIds(),
                        cellsInstalled = cellStore.installed(),
                    )
                }
                host.refreshPlacesOverlays()
                android.util.Log.i("MapRegion", "cells $name: $got of ${cells.size} canceled=${regionCancel.get()}")
                if (!regionCancel.get()) {
                    host.showStatus(appContext.getString(if (got == cells.size) R.string.mapvm_cells_ready else R.string.mapvm_cells_incomplete, name))
                }
            }
        }
    }

    /** Remove every grid cell of [regionId] (Offline maps > Downloaded). */
    fun deleteCellRegion(regionId: String) {
        scope.launch {
            kotlinx.coroutines.withContext(Dispatchers.IO) { cellStore.deleteRegion(regionId) }
            (routeEngine as? com.lampp.nmaxconnect.feature.map.core.data.ObfRouteEngine)?.shutdown()
            _state.update {
                it.copy(routingInstalledIds = obfStore.installedIds(), poiPackInstalledIds = poiPackStore.installedIds(), cellsInstalled = cellStore.installed())
            }
            host.refreshPlacesOverlays()
            host.showStatus(appContext.getString(R.string.mapvm_offline_routing_removed))
        }
    }

    /** The whole planet at low zoom, fetched once alongside the first offline download (about
     *  11 MB). It is the floor under the basemap pick: away from a saved region, losing the
     *  network draws a coarse world instead of an empty screen. Best effort and silent - it is an
     *  improvement on nothing, so failing to get it changes nothing. */
    suspend fun ensureWorldBasemap() {
        runCatching { basemapStore.ensureWorld(com.lampp.nmaxconnect.feature.map.core.config.MapLinks.worldBasemap()) }
    }
}
