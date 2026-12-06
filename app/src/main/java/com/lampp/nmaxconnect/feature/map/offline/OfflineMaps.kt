package com.lampp.nmaxconnect.feature.map.offline

import android.content.Context
import org.json.JSONObject
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition

/**
 * Offline basemap regions, via MapLibre Native's built-in offline store (the same
 * SDK we already render with). Downloading a region pulls the keyless basemap's
 * tiles/glyphs/sprites for a bounding box + zoom range into a local SQLite store;
 * the map then renders that area with no network. On-ethos: open tiles, no Google,
 * no backend. Routing + POI search still need network (offline routing/search are
 * a heavier follow-on).
 */
object OfflineMaps {

    fun list(context: Context, onResult: (List<OfflineRegion>) -> Unit) {
        OfflineManager.getInstance(context).listOfflineRegions(
            object : OfflineManager.ListOfflineRegionsCallback {
                override fun onList(regions: Array<OfflineRegion>?) = onResult(regions?.toList().orEmpty())
                override fun onError(error: String) = onResult(emptyList())
            },
        )
    }

    fun delete(region: OfflineRegion, onDone: () -> Unit) {
        region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() = onDone()
            override fun onError(error: String) = onDone()
        })
    }

    /** Give the space back. MapLibre keeps saved areas and the browsing cache in ONE SQLite file,
     *  and deleting a region removes its rows, not the bytes: the file keeps its size until it is
     *  packed (VACUUM). A phone that had saved and deleted a few big areas showed 5 GB of "map
     *  data" with nothing left to delete (issue #601). Called after every area delete and by the
     *  delete-everything path; always completes (an error is reported as done). */
    fun packDatabase(context: Context, onDone: () -> Unit = {}) {
        runCatching {
            OfflineManager.getInstance(context).packDatabase(object : OfflineManager.FileSourceCallback {
                override fun onSuccess() = onDone()
                override fun onError(message: String) = onDone()
            })
        }.onFailure { onDone() }
    }

    /** Delete every saved area, then pack the database. */
    fun deleteAll(context: Context, onDone: () -> Unit) {
        list(context) { regions ->
            var left = regions.size
            if (left == 0) { packDatabase(context, onDone); return@list }
            regions.forEach { r -> delete(r) { if (--left == 0) packDatabase(context, onDone) } }
        }
    }

    fun nameOf(region: OfflineRegion): String =
        runCatching { JSONObject(String(region.metadata)).optString(KEY_NAME) }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: "Saved area"

    /** The saved area's tile bounds, so callers can re-fetch its offline data (POIs/addresses) for the
     *  same box. Null if the region isn't a tile-pyramid definition. */
    fun boundsOf(region: OfflineRegion): LatLngBounds? =
        (region.definition as? org.maplibre.android.offline.OfflineTilePyramidRegionDefinition)?.bounds

    private const val KEY_NAME = "name"
}
