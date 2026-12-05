package com.lampp.nmaxconnect.core.map

import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.MainThread
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import com.lampp.nmaxconnect.BuildConfig
import com.lampp.nmaxconnect.R
import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.navigation.Congestion
import com.lampp.nmaxconnect.core.navigation.TileRoad
import com.lampp.nmaxconnect.core.navigation.bearingDegrees
import com.lampp.nmaxconnect.core.navigation.projectOnSegment
import com.lampp.nmaxconnect.core.protocol.tft.DisplayModel
import com.lampp.nmaxconnect.core.settings.DashLook
import com.lampp.nmaxconnect.core.settings.DashMapType
import com.lampp.nmaxconnect.core.settings.DashSpot
import com.lampp.nmaxconnect.core.settings.PUCK_CENTRE
import com.lampp.nmaxconnect.feature.map.ui.map.applyDashLayers
import com.lampp.nmaxconnect.feature.map.ui.map.applyMapLook
import com.lampp.nmaxconnect.ui.theme.TrafficColors
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Geometry
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.Point

object MapStyle {
    private const val DAY = "https://tiles.openfreemap.org/styles/liberty"
    private const val NIGHT = "https://tiles.openfreemap.org/styles/fiord"

    const val SOURCE = "openmaptiles"

    fun url(dark: Boolean) = if (dark) NIGHT else DAY
}

/** OpenFreeMap labels prefer `name_en`; riders here read the Vietnamese name ("Đào Tấn", not "Dao Tan Street"). */
fun Style.useLocalNames() {
    val labels = setOf("transportation_name", "place", "poi", "water_name", "waterway", "aerodrome_label")
    layers.filterIsInstance<SymbolLayer>()
        .filter { it.sourceLayer in labels && "shield" !in it.id }
        .forEach { it.setProperties(PropertyFactory.textField(Expression.coalesce(Expression.get("name"), Expression.get("name_en")))) }
}

data class DashCamera(val lat: Double, val lng: Double, val bearing: Double, val zoom: Double, val tilt: Double)

/** A jam on the route line, as fractions (0..1) of its length. */
data class DashJam(val from: Double, val to: Double, val level: Congestion)

/**
 * The route line's colours along its length: from each fraction on, a jam level or plain route (null). Before the
 * first stop the line is hidden (the ridden part, under the grey passed line); none at all hides it all ([passed] = 1).
 * Positions strictly increase, as a `step` expression needs.
 */
internal fun routeColorStops(passed: Double, jams: List<DashJam>): List<Pair<Double, Congestion?>> {
    if (passed >= 1.0) return emptyList()
    var covered = passed.coerceAtLeast(0.0)
    val out = mutableListOf<Pair<Double, Congestion?>>(covered to null)
    for (jam in jams.sortedBy { it.from }) {
        val from = maxOf(jam.from, covered)
        if (jam.to <= from) continue
        if (from == out.last().first) out[out.lastIndex] = from to jam.level else out += from to jam.level
        out += jam.to to null
        covered = jam.to
    }
    return out
}

/**
 * Renders a MapView offscreen at the dash resolution, the way Garmin StreetCross does:
 * private VirtualDisplay → Presentation hosting the MapView → ImageReader → bitmap → JPEG.
 *
 * Create and drive it on the main thread; [captureJpeg] is safe from any thread.
 */
class DashMapRenderer @MainThread constructor(
    private val context: Context,
    private val display: DisplayModel,
    /** Night by the sun; the map follows it on AUTO (and satellite's labels do). */
    private var sunDark: Boolean,
    /** The preview's sharp map: this many device pixels per dash pixel, the same map drawn finer. */
    pixelScale: Float = 1f,
    /** The preview's map reaches this many frames wide and tall round the rider, so its arrow can slide over it. */
    extent: Float = 1f,
) : DashFrameSource, Closeable {
    private val width = (display.width * extent * pixelScale).roundToInt()
    private val height = (display.height * extent * pixelScale).roundToInt()
    private val densityDpi = (DASH_DENSITY_DPI * pixelScale).roundToInt()
    private var look = DashLook()
    private val captureThread = HandlerThread("dash-capture").apply { start() }
    private val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
    private val virtualDisplay: VirtualDisplay
    private val presentation: Presentation
    private val mapView: MapView
    private var map: MapLibreMap? = null
    private var pendingCamera: DashCamera? = null
    private var lastCamera: DashCamera? = null

    @Volatile private var puck = PUCK_CENTRE
    private var route: List<GeoPoint>? = null
    private var passed = 0.0
    private var jams: List<DashJam> = emptyList()
    private var alternates: List<DashAlternate> = emptyList()

    private val hud = DashHud()

    @Volatile private var hasPosition = false

    @Volatile private var mapReady = false

    /** Every tile drawn at least once (not just the offline fallback), so a frame is worth keeping on disk. */
    @Volatile var fullyDrawn = false
        private set

    @Volatile private var cards = DashCards(
        palette = DashPalette.of(context, look.cardStyle, cardsDark(), look.cardDesign),
        tachLabels = DashTachometer.Labels.of(context),
    )

    private val lock = Any()
    private var scratch: Bitmap? = null // ImageReader rows may be wider than the display (row stride padding)
    private val frame: Bitmap = createBitmap(width, height)
    private val frameCanvas = Canvas(frame)
    private val frameIds = MutableStateFlow(0L)

    /** Id of the latest composed frame (0 before the first); the stream waits on it instead of polling. */
    override val frames: StateFlow<Long> = frameIds
    private var jpegFrameId = -1L
    private val captureHandler = Handler(captureThread.looper)
    private val composePending = AtomicBoolean(false)
    private var jpeg: ByteArray? = null
    private val jpegOut = ByteArrayOutputStream(64 * 1024)

    /** JPEG quality of the next encoded frame; the debug screen tries others. */
    @Volatile var jpegQuality = JPEG_QUALITY

    // The encode works on its own copy, so the main thread's card updates don't wait out a JPEG compress.
    private val encodeLock = Any()
    private val encodeFrame: Bitmap = createBitmap(width, height)
    private val encodeCanvas = Canvas(encodeFrame)

    /** Road line layer ids of the current style; rebuilt after a style load or a layer change. */
    private var roadLayerIds: Array<String>? = null

    init {
        MapLibre.getInstance(context.applicationContext)
        virtualDisplay = context.getSystemService(DisplayManager::class.java).createVirtualDisplay(
            "nmax-dash",
            width,
            height,
            densityDpi,
            reader.surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION,
        )
        presentation = Presentation(context, virtualDisplay.display)
        mapView = MapView(
            presentation.context,
            MapLibreMapOptions.createFromAttributes(presentation.context).compassEnabled(false).textureMode(true),
        )
        // The dash takes ~7 frames/s (one in flight, ACK-paced), but each GPS fix's 1 s camera ease drew at the display rate.
        mapView.setMaximumFps(MAX_FPS)
        presentation.setContentView(mapView)
        mapView.onCreate(null)
        presentation.show()
        mapView.onStart()
        mapView.onResume()
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.setAllGesturesEnabled(false)
            m.setStyle(Style.Builder().fromUri(MapStyle.url(false))) { style ->
                dress(style)
                // tiles that never finish (offline) mustn't hold the stream back
                mapView.postDelayed({ mapReady = true }, READY_FALLBACK_MS)
            }
            pendingCamera?.let(::moveCamera)
        }
        mapView.addOnDidFinishRenderingMapListener { fully ->
            if (fully) {
                mapReady = true
                fullyDrawn = true
            }
        }
        reader.setOnImageAvailableListener({ r -> r.acquireLatestImage()?.use(::copyFrame) }, captureHandler)
    }

    /** [durationMs] > 0 eases there (smooth between 1 Hz GPS fixes); 0 jumps. */
    @MainThread
    fun moveCamera(camera: DashCamera, durationMs: Int = 0) {
        hasPosition = true
        lastCamera = camera
        val m = map ?: run { pendingCamera = camera; return }
        // the target sits at the padded area's centre, so padding one side by the rest moves it to the puck's spot
        val w = width.toDouble()
        val h = height.toDouble()
        val (px, py) = puck.x * w to puck.y * h
        val update = CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder()
                .target(LatLng(camera.lat, camera.lng))
                .bearing(camera.bearing)
                .zoom(camera.zoom)
                .tilt(camera.tilt)
                .padding(maxOf(0.0, 2 * px - w), maxOf(0.0, 2 * py - h), maxOf(0.0, w - 2 * px), maxOf(0.0, h - 2 * py))
                .build(),
        )
        if (durationMs > 0) m.easeCamera(update, durationMs) else m.moveCamera(update)
    }

    /** Where the rider's arrow sits ([DashSpot] of the frame); the camera's focal point moves there. */
    @MainThread
    fun setPuck(spot: DashSpot) {
        if (spot == puck) return
        puck = spot
        lastCamera?.let(::moveCamera)
        requestCompose()
    }

    /** Roads drawn within a few pixels of [point]; empty before the map is up or below z13 (no `oneway` there). */
    @MainThread
    fun roadsAt(point: GeoPoint): List<TileRoad> {
        val m = map
        val style = m?.style ?: return emptyList()
        val p = m.projection.toScreenLocation(LatLng(point.lat, point.lng))
        val box = RectF(p.x - ROAD_HIT_PX, p.y - ROAD_HIT_PX, p.x + ROAD_HIT_PX, p.y + ROAD_HIT_PX)
        val roadLayers = roadLayerIds
            ?: style.layers.filterIsInstance<LineLayer>().filter { it.sourceLayer == "transportation" }.map { it.id }.toTypedArray()
                .also { roadLayerIds = it }
        val lines = m.queryRenderedFeatures(box, *roadLayers).mapNotNull { f ->
            if (!f.hasProperty("class")) return@mapNotNull null
            val oneway = f.hasProperty("oneway") && f.getNumberProperty("oneway").toInt() != 0
            val (offset, bearing) = nearestSegment(point, f.geometry())
            TileRoad(f.getStringProperty("class"), oneway, "", offset, bearing)
        }
        // OpenMapTiles keeps names in their own layer; its lines are drawn only as labels, so read the source.
        val named = style.getSourceAs<VectorSource>(MapStyle.SOURCE)
            ?.querySourceFeatures(arrayOf("transportation_name"), Expression.has("name")).orEmpty()
            .mapNotNull { f ->
                val (offset, bearing) = nearestSegment(point, f.geometry())
                if (offset > NAME_HIT_M || !f.hasProperty("class")) return@mapNotNull null
                val roadClass = f.getStringProperty("class")
                TileRoad(roadClass, lines.any { it.roadClass == roadClass && it.oneway }, f.getStringProperty("name"), offset, bearing)
            }
        return named + lines
    }

    /** Distance (m) from [p] to the feature's line and that segment's bearing; (∞, null) for non-lines. */
    private fun nearestSegment(p: GeoPoint, geometry: Geometry?): Pair<Double, Double?> {
        val lines = when (geometry) {
            is LineString -> listOf(geometry.coordinates())
            is MultiLineString -> geometry.coordinates()
            else -> emptyList()
        }
        var bestD = Double.POSITIVE_INFINITY
        var bestBearing: Double? = null
        for (line in lines) {
            if (line.size < 2) continue
            var a = GeoPoint(line[0].latitude(), line[0].longitude())
            for (i in 1 until line.size) {
                val b = GeoPoint(line[i].latitude(), line[i].longitude())
                val (_, d) = projectOnSegment(p, a, b)
                if (d < bestD) {
                    bestD = d
                    bestBearing = bearingDegrees(a, b)
                }
                a = b
            }
        }
        return bestD to bestBearing
    }

    @MainThread
    fun setDark(dark: Boolean) {
        val before = mapDark()
        sunDark = dark
        if (mapDark() != before) reload()
        updatePalette()
    }

    /** The rider's map base, map details and card colours; the style reloads only when the base changes. */
    @MainThread
    fun setLook(next: DashLook) {
        if (next == look) return
        val before = mapDark()
        look = next
        if (mapDark() != before) reload() else map?.style?.takeIf { it.isFullyLoaded }?.let(::applyLayers)
        updatePalette()
    }

    private fun mapDark() = when (look.mapType) {
        DashMapType.LIGHT -> false
        DashMapType.DARK -> true
        DashMapType.AUTO, DashMapType.SATELLITE -> sunDark
    }

    /** Cards on AUTO go dark over a dark map or over satellite imagery. */
    private fun cardsDark() = look.mapType == DashMapType.SATELLITE || mapDark()

    private fun updatePalette() {
        val palette = DashPalette.of(context, look.cardStyle, cardsDark(), look.cardDesign)
        updateCards { it.copy(palette = palette) }
    }

    private fun reload() {
        map?.setStyle(Style.Builder().fromUri(MapStyle.url(false))) { style -> dress(style) }
    }

    /** The app's look, day and night, both painted over Liberty; names stay Vietnamese whatever the phone's language. */
    private fun dress(style: Style) {
        roadLayerIds = null
        applyMapLook(presentation.context, style, mapDark())
        style.useLocalNames()
        applyLayers(style)
        drawRoute(style)
    }

    private fun applyLayers(style: Style) {
        roadLayerIds = null
        applyDashLayers(
            style,
            satellite = look.mapType == DashMapType.SATELLITE,
            traffic = look.traffic,
        )
    }

    /**
     * Route line on the map; null clears it. The line is uploaded only when [points] changes; the first [passed]
     * fraction of it greys out and [jams] colour the rest, both moved by a line gradient. Survives style changes.
     */
    @MainThread
    fun setRoute(points: List<GeoPoint>?, passed: Double = 0.0, jams: List<DashJam> = emptyList()) {
        val changed = points !== route
        if (!changed && passed == this.passed && jams == this.jams) return
        route = points
        this.passed = passed
        this.jams = jams
        val style = map?.style?.takeIf { it.isFullyLoaded } ?: return
        if (changed) {
            drawLine(style, PASSED_ID, PASSED_COLOR, route)
            drawLine(style, ROUTE_ID, ROUTE_COLOR, route, lineMetrics = true)
        }
        paintRoute(style)
    }

    private fun paintRoute(style: Style) {
        val stops = routeColorStops(passed, jams)
        style.getLayer(ROUTE_ID)?.setProperties(PropertyFactory.lineGradient(steps(stops.map { (at, level) -> at to colorOf(level) })))
        val casing = stops.firstOrNull()?.let { listOf(it.first to CASING_INT) }.orEmpty()
        style.getLayer("$ROUTE_ID-casing")?.setProperties(PropertyFactory.lineGradient(steps(casing)))
    }

    private fun colorOf(level: Congestion?): Int = when (level) {
        null, Congestion.LOW -> ROUTE_INT
        Congestion.MODERATE -> TrafficColors.Moderate.toArgb()
        Congestion.HEAVY -> TrafficColors.Heavy.toArgb()
        Congestion.SEVERE -> TrafficColors.Severe.toArgb()
    }

    /** Hidden before the first stop; MapLibre rejects a `step` with no stop, so an empty one hides the whole line. */
    private fun steps(stops: List<Pair<Double, Int>>): Expression {
        val all = stops.ifEmpty { listOf(1.0 to android.graphics.Color.TRANSPARENT) }
        val args = all.map { (at, color) -> Expression.stop(at, Expression.color(color)) }.toTypedArray()
        return Expression.step(Expression.lineProgress(), Expression.color(android.graphics.Color.TRANSPARENT), *args)
    }

    /** The trip's other routes, under the route line, each with its time against it; empty clears them. Survives style changes. */
    @MainThread
    fun setAlternates(alts: List<DashAlternate>) {
        if (alts == alternates) return
        alternates = alts
        map?.style?.takeIf { it.isFullyLoaded }?.let(::drawAlternates)
    }

    private fun drawAlternates(style: Style) {
        val lines = FeatureCollection.fromFeatures(
            alternates.filter { it.line.size >= 2 }.map { a ->
                Feature.fromGeometry(LineString.fromLngLats(a.line.map { Point.fromLngLat(it.lng, it.lat) }))
            },
        )
        val labels = FeatureCollection.fromFeatures(
            alternates.mapNotNull { a ->
                a.labelAt?.let { Feature.fromGeometry(Point.fromLngLat(it.lng, it.lat)).apply { addStringProperty(LABEL, a.label) } }
            },
        )
        style.getSourceAs<GeoJsonSource>(ALT_ID)?.let { src ->
            src.setGeoJson(lines)
            style.getSourceAs<GeoJsonSource>(ALT_LABEL_ID)?.setGeoJson(labels)
            return
        }
        if (alternates.isEmpty()) return
        style.addSource(GeoJsonSource(ALT_ID, lines))
        style.addSource(GeoJsonSource(ALT_LABEL_ID, labels))
        val casing = LineLayer("$ALT_ID-casing", ALT_ID).withProperties(
            PropertyFactory.lineColor(ALT_CASING_COLOR),
            PropertyFactory.lineWidth(ALT_WIDTH + 2 * CASING_WIDTH),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        val fill = LineLayer(ALT_ID, ALT_ID).withProperties(
            PropertyFactory.lineColor(ALT_COLOR),
            PropertyFactory.lineWidth(ALT_WIDTH),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        // under the route, which may be drawn already
        val under = "$PASSED_ID-casing".takeIf { style.getLayer(it) != null }
        if (under != null) style.addLayerBelow(casing, under) else style.addLayer(casing)
        style.addLayerAbove(fill, casing.id)
        style.addLayer(
            SymbolLayer(ALT_LABEL_ID, ALT_LABEL_ID).withProperties(
                PropertyFactory.textField(Expression.get(LABEL)),
                PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
                PropertyFactory.textSize(ALT_LABEL_SIZE),
                PropertyFactory.textColor(ALT_LABEL_COLOR),
                PropertyFactory.textHaloColor(ALT_LABEL_HALO),
                PropertyFactory.textHaloWidth(2f),
                PropertyFactory.textAllowOverlap(true),
                PropertyFactory.textIgnorePlacement(true),
            ),
        )
    }

    /** Cards drawn over the map (turn, stats, speed); the frame is redrawn only when they change. */
    @MainThread
    fun updateCards(change: (DashCards) -> DashCards) {
        val next = change(cards)
        if (next == cards) return
        cards = next
        requestCompose()
    }

    /** Several card changes per fix collapse into one compose, off the main thread. */
    private fun requestCompose() {
        if (composePending.getAndSet(true)) return
        captureHandler.post { if (composePending.getAndSet(false)) synchronized(lock) { composeFrame() } }
    }

    private fun drawRoute(style: Style) {
        drawAlternates(style) // first, so it stays under the route
        drawLine(style, PASSED_ID, PASSED_COLOR, route) // added first, so it stays under the blue line
        drawLine(style, ROUTE_ID, ROUTE_COLOR, route, lineMetrics = true)
        paintRoute(style)
    }

    private fun drawLine(style: Style, id: String, color: String, points: List<GeoPoint>?, lineMetrics: Boolean = false) {
        val line = points?.takeIf { it.size >= 2 }?.let { pts -> LineString.fromLngLats(pts.map { Point.fromLngLat(it.lng, it.lat) }) }
        val source = style.getSourceAs<GeoJsonSource>(id)
        when {
            source == null && line == null -> Unit
            source == null -> {
                style.addSource(GeoJsonSource(id, line, GeoJsonOptions().withLineMetrics(lineMetrics)))
                // Dark edge so the route stands out from the coloured traffic roads, as Google draws it.
                style.addLayer(
                    LineLayer("$id-casing", id).withProperties(
                        PropertyFactory.lineColor(CASING_COLOR),
                        PropertyFactory.lineWidth(ROUTE_WIDTH + 2 * CASING_WIDTH),
                        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    ),
                )
                style.addLayer(
                    LineLayer(id, id).withProperties(
                        PropertyFactory.lineColor(color),
                        PropertyFactory.lineWidth(ROUTE_WIDTH),
                        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    ),
                )
            }
            line == null -> source.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
            else -> source.setGeoJson(line)
        }
    }

    /**
     * The map alone (no puck or cards) once it has fully drawn, cropped to the dash; null until then. A still map
     * draws no new frames, so this asks for one when the first full draw came before the stream was let through.
     */
    @MainThread
    fun mapFrame(): Bitmap? {
        if (!mapReady) return null
        val frame = synchronized(lock) {
            scratch?.takeIf { frameIds.value > 0 }?.let { Bitmap.createBitmap(it, 0, 0, width, height) }
        }
        if (frame == null) map?.triggerRepaint()
        return frame
    }

    /** Latest rendered frame as JPEG, re-encoded only when the map drew something new; null before the first frame. */
    override fun captureJpeg(): ByteArray? = synchronized(encodeLock) {
        val id = synchronized(lock) {
            val latest = frameIds.value
            if (latest == 0L) return null
            if (latest != jpegFrameId) encodeCanvas.drawBitmap(frame, 0f, 0f, null)
            latest
        }
        if (id != jpegFrameId) {
            jpegOut.reset()
            encodeFrame.compress(Bitmap.CompressFormat.JPEG, jpegQuality, jpegOut)
            jpeg = jpegOut.toByteArray()
            jpegFrameId = id
        }
        jpeg
    }

    private fun copyFrame(image: android.media.Image) {
        if (!mapReady) return // frames before the first full render are a blank map
        val plane = image.planes[0]
        val rowPixels = plane.rowStride / plane.pixelStride
        synchronized(lock) {
            val src = scratch?.takeIf { it.width == rowPixels } ?: createBitmap(rowPixels, height).also { scratch = it }
            src.copyPixelsFromBuffer(plane.buffer)
            composePending.set(false) // this compose already draws the latest cards
            composeFrame()
        }
    }

    /** Map + overlays into [frame]; caller holds [lock]. */
    private fun composeFrame() {
        val src = scratch ?: return
        frameCanvas.drawBitmap(src, 0f, 0f, null)
        if (hasPosition) hud.drawPuck(frameCanvas, puck)
        hud.drawCards(frameCanvas, cards)
        frameIds.value++
    }

    @MainThread
    override fun close() {
        mapView.onPause()
        mapView.onStop()
        mapView.onDestroy()
        presentation.dismiss()
        virtualDisplay.release()
        // Let an in-flight copyFrame finish first: reading an Image whose reader is closed throws on the capture thread.
        reader.setOnImageAvailableListener(null, null)
        captureThread.quitSafely()
        captureThread.join()
        reader.close()
    }

    private companion object {
        const val JPEG_QUALITY = 30 // the BT link is the bottleneck; q30 reached 8-10 fps on the bike (2026-12-05)

        // shortcut: mdpi keeps map labels readable on the ~4" dash; tune after seeing it on the bike.
        const val DASH_DENSITY_DPI = 160
        const val ROUTE_ID = "nmax-route" // source and layer
        const val PASSED_ID = "nmax-route-passed"
        const val ROUTE_COLOR = "#6AE4FB" // Google Maps dark-mode route; map layer paint, not app UI: the dash has no Material theme
        const val CASING_COLOR = "#1F5C80"
        val ROUTE_INT = android.graphics.Color.parseColor(ROUTE_COLOR)
        val CASING_INT = android.graphics.Color.parseColor(CASING_COLOR)
        const val PASSED_COLOR = "#9AA0A6"
        const val ALT_ID = "nmax-route-alt"
        const val ALT_LABEL_ID = "nmax-route-alt-label"
        const val LABEL = "label"
        const val ALT_COLOR = "#7FA9F0" // the phone's alternate blue (MapScreen altColor, light map)
        const val ALT_CASING_COLOR = "#3566C4"
        const val ALT_WIDTH = 7f
        const val ALT_LABEL_SIZE = 14f
        const val ALT_LABEL_COLOR = "#202124"
        const val ALT_LABEL_HALO = "#FFFFFF"
        const val ROUTE_WIDTH = 10f
        const val CASING_WIDTH = 1.5f
        const val READY_FALLBACK_MS = 3_000L
        const val MAX_FPS = 15
        const val NAME_HIT_M = 20.0
        const val ROAD_HIT_PX = 6f // ~25 m at the dash's z15: GPS error, not the next street over
    }
}

/** One of the trip's other routes on the dash: its [line], and its time against the route ([label]) at [labelAt]. */
data class DashAlternate(val line: List<GeoPoint>, val label: String, val labelAt: GeoPoint?)
