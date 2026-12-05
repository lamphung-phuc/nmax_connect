package com.lampp.nmaxconnect.feature.map

import android.app.Application
import android.content.Context
import com.lampp.nmaxconnect.BuildConfig
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.feature.map.ui.AppLocale
import com.lampp.nmaxconnect.feature.map.ui.Traffic
import com.lampp.nmaxconnect.feature.map.ui.TransitLayer
import com.lampp.nmaxconnect.feature.map.ui.Units
import com.lampp.nmaxconnect.feature.map.ui.theme.AppTheme
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

open class MapApplication : Application(), coil.ImageLoaderFactory {
    @Inject lateinit var http: okhttp3.OkHttpClient

    /** Coil with a HARD memory-cache cap. The default budget is ~25% of the app's heap CLASS,
     *  and largeHeap makes that class huge - on a 512 MB large heap Coil happily retains up to
     *  ~128 MB of decoded gallery bitmaps by design, which is most of the "rapid place churn
     *  runs into the ceiling" OOM (issue #182; measured: 3 gallery-bearing places grew the live
     *  Dalvik heap 14 -> 94 MB). 48 MB still holds a couple of screens of thumbnails + a hero
     *  or two; everything else re-decodes from Coil's disk cache, which is untouched. */
    override fun newImageLoader(): coil.ImageLoader = coil.ImageLoader.Builder(this)
        // The shared client (Google hosts go over Cronet and are counted), with Chrome's image
        // headers put on Google image requests first; Coil's own client said "okhttp/4.12.0".
        .okHttpClient {
            http.newBuilder().apply { interceptors().add(0, com.lampp.nmaxconnect.feature.map.core.net.GoogleTransport.imageHeaders) }.build()
        }
        .memoryCache {
            coil.memory.MemoryCache.Builder(this)
                .maxSizeBytes(if (com.lampp.nmaxconnect.feature.map.ui.MemoryPressure.lowRam) 16 * 1024 * 1024 else 48 * 1024 * 1024)
                .build()
        }
        .build()

    /** Apply the persisted in-app language to the Application context too (no-op when following the
     *  system), so `getString` from the ViewModel/nav-notification also localizes — resolved at launch
     *  from the saved pref (an in-session change re-reads it on next launch). */

    /**
     * Hand OS memory pressure to every holder that owns a large or native allocation (ported from
     * map-dpad, 2026-07-23). Before this existed nothing in the app implemented
     * ComponentCallbacks2, so a TRIM_MEMORY_COMPLETE released nothing at all and the OS had no
     * option but to kill us. Coil's own cache is trimmed here; everything else releases through
     * [com.lampp.nmaxconnect.feature.map.ui.MemoryPressure].
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        com.lampp.nmaxconnect.feature.map.ui.MemoryPressure.dispatch(level)
        com.lampp.nmaxconnect.feature.map.diag.TripNote.add("memory: the system asked for memory back (level $level)")
        if (com.lampp.nmaxconnect.feature.map.ui.MemoryPressure.isSevere(level)) {
            runCatching { coil.Coil.imageLoader(this).memoryCache?.clear() }
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocale.wrap(com.lampp.nmaxconnect.feature.map.ui.AdaptiveDensity.wrap(base)))
    }

    override fun onCreate() {
        super.onCreate()
        // A build's own data links (a local test server, -PobfManifestUrl= and the like), before
        // anything fetches. Blank means the compiled default in MapLinks.
        com.lampp.nmaxconnect.feature.map.core.config.MapLinks.compiled = mapOf(
            com.lampp.nmaxconnect.feature.map.core.config.MapLinks.OBF_MANIFEST to BuildConfig.OBF_MANIFEST_URL,
            com.lampp.nmaxconnect.feature.map.core.config.MapLinks.OVERLAY_MANIFEST to BuildConfig.OVERLAY_MANIFEST_URL,
            com.lampp.nmaxconnect.feature.map.core.config.MapLinks.ADDRESS_MANIFEST to BuildConfig.ADDRESS_MANIFEST_URL,
            com.lampp.nmaxconnect.feature.map.core.config.MapLinks.PLACES_MANIFEST to BuildConfig.PLACES_MANIFEST_URL,
            com.lampp.nmaxconnect.feature.map.core.config.MapLinks.CELLS_MANIFEST to BuildConfig.CELLS_MANIFEST_URL,
            com.lampp.nmaxconnect.feature.map.core.config.MapLinks.BASEMAP_MANIFEST to BuildConfig.BASEMAP_MANIFEST_URL,
            com.lampp.nmaxconnect.feature.map.core.config.MapLinks.WORLD_BASEMAP to BuildConfig.WORLD_BASEMAP_URL,
            com.lampp.nmaxconnect.feature.map.core.config.MapLinks.POI_PACK_MANIFEST to BuildConfig.POI_PACK_MANIFEST_URL,
            com.lampp.nmaxconnect.feature.map.core.config.MapLinks.ROAD_FEATURES_MANIFEST to BuildConfig.ROAD_FEATURES_MANIFEST_URL,
            com.lampp.nmaxconnect.feature.map.core.config.MapLinks.MAP_FONTS to BuildConfig.MAP_FONTS_URL,
        ).filterValues { it.isNotBlank() }
        // Device memory class first: the Coil cap and the eager-warm decisions read it.
        com.lampp.nmaxconnect.feature.map.ui.MemoryPressure.init(this)
        // Google-host requests over Chrome's network stack (Cronet), built lazily on the first one.
        // Calibration `useCronet` 0, or an engine that fails to build, leaves them on OkHttp.
        // Before Cronet opens its cache: a due rotation deletes it (Settings > Privacy).
        com.lampp.nmaxconnect.feature.map.web.SessionRotation.init(this)
        com.lampp.nmaxconnect.feature.map.web.GoogleStanding.init(this)
        com.lampp.nmaxconnect.feature.map.diag.GoogleUsageStore.init(this) // Settings > Privacy > Requests to Google
        // adb-only: `setprop debug.map.tune.feedDump 1` saves raw review-feed replies to
        // Android/data/com.lampp.nmaxconnect.feature.map/files/feeddump/ (ReviewFeedDebug). Never on otherwise.
        if (com.lampp.nmaxconnect.feature.map.ui.AppTune.localOn("feedDump")) {
            val dir = getExternalFilesDir("feeddump")
            com.lampp.nmaxconnect.feature.map.core.data.google.ReviewFeedDebug.sink = { raw ->
                dir?.let { java.io.File(it, "qv9Egd-${System.currentTimeMillis()}.txt").writeText(raw) }
            }
        }
        // adb-only: `setprop debug.map.tune.netLog 1` also opens the WebViews to Chrome's remote
        // inspector (adb forward to webview_devtools_remote_<pid>), for reading their real headers.
        if (com.lampp.nmaxconnect.feature.map.ui.AppTune.localOn("netLog")) android.webkit.WebView.setWebContentsDebuggingEnabled(true)
        // A test switch for the routes' fallbacks (ValhallaRouter.matchOff). adb only.
        com.lampp.nmaxconnect.feature.map.core.data.ValhallaRouter.matchOff = com.lampp.nmaxconnect.feature.map.ui.AppTune.localOn("noMatch")
        com.lampp.nmaxconnect.feature.map.web.SessionRotation.appJar = http.cookieJar as? com.lampp.nmaxconnect.feature.map.core.di.ResettableCookieJar
        com.lampp.nmaxconnect.feature.map.net.CronetHolder.init(this)
        com.lampp.nmaxconnect.feature.map.core.net.GoogleTransport.interceptor = com.lampp.nmaxconnect.feature.map.net.CronetTransport(http.cookieJar, com.lampp.nmaxconnect.feature.map.web.WebViewCookieJar())
        // Push the device class down to :core, which cannot read an :app holder.
        // Gates the ambient POI fan-out in GoogleMapsDataSource.
        com.lampp.nmaxconnect.feature.map.core.data.LowRamMode.enabled = com.lampp.nmaxconnect.feature.map.ui.MemoryPressure.lowRam
        com.lampp.nmaxconnect.feature.map.offline.StorageLocation.init(this)
        com.lampp.nmaxconnect.feature.map.offline.RoadNameTileSource.install(this) // street names for LineNamer (issue #478)
        Units.init(this)
        // The desktop window size Google's requests describe: picked once per install, then kept
        // (a size that changed per launch would be its own oddity). See BrowserViewport.
        run {
            val p = getSharedPreferences("map_settings", MODE_PRIVATE)
            val idx = p.getInt("browser_viewport", -1).takeIf { it >= 0 }
                ?: kotlin.random.Random.nextInt(com.lampp.nmaxconnect.feature.map.core.data.google.BrowserViewport.CHOICES.size).also {
                    p.edit().putInt("browser_viewport", it).apply()
                }
            val (w, h) = com.lampp.nmaxconnect.feature.map.core.data.google.BrowserViewport.choice(idx)
            com.lampp.nmaxconnect.feature.map.core.data.google.BrowserViewport.set(w, h)
        }
        com.lampp.nmaxconnect.feature.map.ui.Clock24.refresh(this) // the 12/24-hour clock setting (issue #357); MainActivity refreshes it on resume
        AppTheme.init(this)
        AppLocale.init(this) // resolve the app language (system default) → drives the nav-text locale
        Traffic.init(this)
        TransitLayer.init(this)
        com.lampp.nmaxconnect.feature.map.ui.SatelliteLayer.init(this) // persisted satellite-imagery toggle
        com.lampp.nmaxconnect.feature.map.ui.SpeedDisplay.init(this) // speed + limit badge on/off, phone and car (issue #625)
        com.lampp.nmaxconnect.feature.map.ui.Topography.init(this)
        CoroutineScope(Dispatchers.IO).launch {
            // The catalog regions' real boundaries (issue #599): until this lands, region picks
            // fall back to their boxes, which is what they always were.
            com.lampp.nmaxconnect.feature.map.offline.RegionPolys.ensureLoaded(this@MapApplication)
        }
        com.lampp.nmaxconnect.feature.map.ui.AppFont.init() // bundled UI font (issue #252)
        com.lampp.nmaxconnect.feature.map.ui.Buildings3d.init(this)
        com.lampp.nmaxconnect.feature.map.ui.QuickChipsPref.init(this) // which quick-category chips show, and their order (issue #779)
        com.lampp.nmaxconnect.feature.map.ui.NavNorthUp.init(this)
        com.lampp.nmaxconnect.feature.map.ui.BuildingDebug.init(this)
        com.lampp.nmaxconnect.feature.map.ui.MapPoiPrefs.init(this)
        // Mirrors into the :core flag NavEngine reads (issue #596).
        com.lampp.nmaxconnect.feature.map.ui.SpokenRoadNames.init(this)
        com.lampp.nmaxconnect.feature.map.ui.RoutePicker.init(this)
        com.lampp.nmaxconnect.feature.map.ui.VoiceSearch.init(this)
        com.lampp.nmaxconnect.feature.map.ui.MapLook.init(this) // which OpenFreeMap look the basemap loads (issue #750); before MapFonts
        com.lampp.nmaxconnect.feature.map.ui.map.MapFonts.init(this) // Roboto basemap glyphs (cached patched style + async refresh)
    }
}
