package com.lampp.nmaxconnect.core.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.MainThread
import com.lampp.nmaxconnect.BuildConfig
import com.lampp.nmaxconnect.core.di.IoDispatcher
import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.navigation.Congestion
import com.lampp.nmaxconnect.core.navigation.haversine
import com.lampp.nmaxconnect.core.protocol.tft.DisplayModel
import com.lampp.nmaxconnect.core.settings.DashCardDesign
import com.lampp.nmaxconnect.core.settings.DashLook
import com.lampp.nmaxconnect.core.settings.DashMapType
import com.lampp.nmaxconnect.core.settings.PUCK_EDGE
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The dash map the rider would see riding Phố Đào Tấn past no. 56 toward Nguyễn Khánh Toàn: [SCALE] times finer than
 * the dash so the preview stays sharp, and [EXTENT] frames wide and tall round the rider, so the rider's arrow can
 * slide anywhere over it with no blank edge. Light and dark are fixed pictures in assets/dash_preview, with and without
 * traffic (a slow and a jammed stretch on the route, so the switch shows what it does, offline too); satellite, Google's
 * imagery that the app can't ship, is drawn once by the streamer's own [DashMapRenderer] and kept on disk ([DashPictures]).
 */
object DashPreviewMap {
    private val cache = mutableMapOf<Any, Frame>()

    /** [complete]: every tile drawn, so pictures made from it are worth keeping; [arrow]: the map draws its own. */
    class Frame(val bitmap: Bitmap, val complete: Boolean, val arrow: Boolean = false)
    private val oneAtATime = Mutex() // the preview and its thumbnails ask for the same frame together

    /** Null when the map can't draw in time (no network, no cached tiles): the preview keeps its sketch. */
    @MainThread
    suspend fun get(
        context: Context,
        display: DisplayModel,
        mapDark: Boolean,
        look: DashLook,
    ): Frame? = oneAtATime.withLock {
        val mapLook = look.copy(cardStyle = DashLook().cardStyle, zoomButtons = DashLook().zoomButtons)
        val key = Triple(display, mapDark, mapLook)
        cache[key]?.let { return@withLock it }
        if (look.cardDesign == DashCardDesign.WAZE) {
            // Waze's map at the same spot, its arrow at the centre (debug WazePreviewReceiver); falls back to OSM's
            val asset = if (mapDark) "dash_preview/waze-dark.jpg" else "dash_preview/waze-light.jpg"
            DashPictures.asset(context, asset)?.let { return@withLock Frame(it, complete = true, arrow = true) }
        }
        if (look.mapType != DashMapType.SATELLITE) {
            // made by [render] with the default look on IXWW22, the MapLibre logo corner painted over; the -traffic
            // ones add [JAMS] from a traffic render (Google's own traffic lines left out, so the jams stand out)
            val asset = "dash_preview/map-${if (mapDark) "dark" else "light"}${if (look.traffic) "-traffic" else ""}.jpg"
            return@withLock DashPictures.asset(context, asset)?.let { Frame(it, complete = true) }
        }
        render(context, display, mapDark, mapLook)
    }

    /** [mapLook] drawn by the streamer's renderer, from disk when kept; null when it can't draw in time. */
    private suspend fun render(context: Context, display: DisplayModel, mapDark: Boolean, mapLook: DashLook): Frame? {
        val key = Triple(display, mapDark, mapLook)
        val name = "map-$key"
        DashPictures.load(context, name)?.let { return Frame(it, complete = true).also { cache[key] = it } }
        // AUTO and satellite follow sunDark, which the preview takes from the app's own light or dark.
        val renderer = DashMapRenderer(context, display, sunDark = mapDark, pixelScale = SCALE, extent = EXTENT)
        return try {
            renderer.setLook(mapLook)
            renderer.moveCamera(CAMERA)
            renderer.setRoute(ROUTE, passed = PASSED, jams = if (mapLook.traffic) JAMS else emptyList())
            withTimeoutOrNull(TIMEOUT_MS) {
                var frame = renderer.mapFrame()
                while (frame == null) {
                    delay(POLL_MS)
                    frame = renderer.mapFrame()
                }
                frame
            }?.let { bitmap ->
                // an offline frame with missing tiles is shown but never kept, so the next look tries again
                Frame(bitmap, renderer.fullyDrawn).also {
                    if (it.complete) {
                        cache[key] = it
                        DashPictures.save(context, name, bitmap, quality = MAP_QUALITY)
                    }
                }
            }
        } finally {
            renderer.close()
        }
    }

    // Valhalla motorcycle route (2026-11-09): Linh Lang onto Đào Tấn, west to Nguyễn Khánh Toàn, then north.
    private val ROUTE = listOf(
        21.032361 to 105.809565, 21.032487 to 105.809122, 21.032586 to 105.808738, 21.032668 to 105.808428,
        21.032834 to 105.807836, 21.032877 to 105.807701, 21.032934 to 105.807528, 21.032991 to 105.80737,
        21.033093 to 105.807138, 21.033261 to 105.806816, 21.03343 to 105.806554, 21.033657 to 105.806238,
        21.033758 to 105.806087, 21.034064 to 105.805679, 21.03432 to 105.805398, 21.034552 to 105.805065,
        21.034854 to 105.804672, 21.035 to 105.804477, 21.035433 to 105.803929, 21.036012 to 105.803182,
        21.036364 to 105.802735, 21.03661 to 105.802423, 21.036988 to 105.801946, 21.037399 to 105.802292,
    ).map { (lat, lng) -> GeoPoint(lat, lng) }
    private fun List<GeoPoint>.length(to: Int) = (1..to).sumOf { haversine(this[it - 1], this[it]) }
    private const val RIDER_AT = 4 // in front of no. 56, by Ngõ 58
    private val PASSED = ROUTE.length(RIDER_AT) / ROUTE.length(ROUTE.lastIndex)

    // ~40-140 m ahead slow, then jammed to ~270 m: both in view of the rider
    private val JAMS = listOf(
        DashJam(PASSED + 0.04, PASSED + 0.14, Congestion.MODERATE),
        DashJam(PASSED + 0.14, PASSED + 0.27, Congestion.HEAVY),
    )
    private val CAMERA = DashCamera(ROUTE[RIDER_AT].lat, ROUTE[RIDER_AT].lng, bearing = 292.0, zoom = 16.5, tilt = 45.0)
    private const val TIMEOUT_MS = 15_000L
    private const val POLL_MS = 200L
    private const val MAP_QUALITY = 90

    /** Device pixels per dash pixel: sharp on phones up to ~1200 px across the preview. */
    const val SCALE = 2.5f

    /** The arrow keeps [PUCK_EDGE] from each edge, so the map reaches that far past the frame on every side. */
    const val EXTENT = 2 * (1 - PUCK_EDGE)
}

/**
 * Preview pictures kept as JPEGs in the cache folder: the satellite map and the layout thumbnails. Names are hashed from
 * what was drawn, so a changed look or layout is a new file; an app update starts afresh (the drawing may have changed).
 */
object DashPictures {
    private val memory = LruCache<String, Bitmap>(MEMORY_ITEMS)

    suspend fun load(context: Context, name: String): Bitmap? {
        memory.get(name)?.let { return it }
        val file = file(context, name)
        return withContext(io(context)) {
            file.takeIf { it.exists() }?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
        }?.also { memory.put(name, it) }
    }

    /** A picture shipped in assets, decoded once. */
    suspend fun asset(context: Context, path: String): Bitmap? {
        val name = "asset:$path"
        memory.get(name)?.let { return it }
        return withContext(io(context)) {
            runCatching { context.assets.open(path).use(BitmapFactory::decodeStream) }.getOrNull()
        }?.also { memory.put(name, it) }
    }

    suspend fun save(context: Context, name: String, bitmap: Bitmap, quality: Int = THUMB_QUALITY) {
        memory.put(name, bitmap)
        val file = file(context, name)
        withContext(io(context)) {
            runCatching {
                file.parentFile?.mkdirs()
                val soft = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
                file.outputStream().use { soft.compress(Bitmap.CompressFormat.JPEG, quality, it) }
                prune(file.parentFile)
            }
        }
    }

    /** Drops other versions' files and keeps the [MAX_FILES] newest. */
    private fun prune(dir: File?) {
        val files = dir?.listFiles() ?: return
        val (mine, old) = files.partition { it.name.startsWith(PREFIX) }
        old.forEach(File::delete)
        mine.sortedByDescending(File::lastModified).drop(MAX_FILES).forEach(File::delete)
    }

    private fun file(context: Context, name: String) =
        File(context.cacheDir, "dash_preview/$PREFIX${name.hashCode().toUInt()}-${name.length}.jpg")

    private fun io(context: Context) = EntryPointAccessors.fromApplication(context, Io::class.java).io()

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    internal interface Io {
        @IoDispatcher
        fun io(): CoroutineDispatcher
    }

    // ".2": drops the thumbnails saved over the last look's map (DashPreview.rememberPreviewMap) on builds of one version
    private val PREFIX = "v${BuildConfig.VERSION_CODE}.2-"
    private const val MEMORY_ITEMS = 32
    private const val MAX_FILES = 64
    private const val THUMB_QUALITY = 90
}
