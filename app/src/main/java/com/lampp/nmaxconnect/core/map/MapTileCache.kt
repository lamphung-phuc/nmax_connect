package com.lampp.nmaxconnect.core.map

import android.content.Context
import android.util.Log
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager

/** Sets up the SDK's network client and disk cache. */
object MapTileCache {
    private const val TAG = "MapTileCache"
    private const val CACHE_BYTES = 256L * 1024 * 1024 // SDK default is 50 MB

    // The SDK's own client allows 20 parallel requests per host; OkHttp's default is 5.
    private const val REQUESTS_PER_HOST = 20

    // Wiped once: tiles and packs of older versions are never read again.
    private const val PREFS = "map_tile_cache"
    private const val KEYLESS_DB = "open_map_db"

    fun install(context: Context, http: OkHttpClient) {
        MapLibre.getInstance(context.applicationContext) // first: the SDK's HTTP layer reads it on class init
        HttpRequestUtil.setOkHttpClient(
            http.newBuilder()
                .dispatcher(Dispatcher().apply { maxRequestsPerHost = REQUESTS_PER_HOST })
                .build(),
        )
        val offline = OfflineManager.getInstance(context)
        val setSize = {
            offline.setMaximumAmbientCacheSize(CACHE_BYTES, logOnError("ambient cache size not set"))
        }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEYLESS_DB, false)) {
            setSize()
        } else {
            offline.resetDatabase(
                logOnError("old map cache not wiped") {
                    prefs.edit().putBoolean(KEYLESS_DB, true).apply()
                    setSize()
                },
            )
        }
    }

    private fun logOnError(what: String, onSuccess: () -> Unit = {}) = object : OfflineManager.FileSourceCallback {
        override fun onSuccess() = onSuccess()
        override fun onError(message: String) {
            Log.w(TAG, "$what: $message")
        }
    }
}
