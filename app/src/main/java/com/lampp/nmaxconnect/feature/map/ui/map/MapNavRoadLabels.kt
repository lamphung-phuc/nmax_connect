package com.lampp.nmaxconnect.feature.map.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

internal const val NAV_ROADLABEL_LAYER = "map-nav-roadlabels"
internal const val NAV_ROADLABEL_MINOR_LAYER = "map-nav-roadlabels-minor"

// The cross-street bubbles are POINTS we compute (2026-09-16): one per crossing street, placed a
// short way up that street from where it meets the route. Line-center placement on the basemap's
// road-name lines put a bubble at the middle of the street's piece in the tile, often a block or
// more from the route ("I want them near our actual path", user drive 2026-09-16).
internal const val NAV_XLABEL_SRC = "map-nav-xlabels-src"
internal const val NAV_XLABEL_AT_PROP = "atM" // the callout's distance along the route; passed ones are filtered out

// A passed callout rides the map down the screen until its tail reaches the nav bar (or it leaves
// the side of the screen), then fades over NAV_XLABEL_FADE_MS (2026-09-25, user: bubbles vanished
// too early and all at once; the old filter dropped each one 12 m BEFORE its crossing, on a 2 s
// tick). NAV_XLABEL_DROP_BEHIND_M is only the backstop for a callout the projection never judges
// off screen. The fade layer is filled NAV_XLABEL_HANDOFF_MS before the main layer lets go, so the
// two overlap for a beat instead of leaving a gap (the first cut flickered: the main layer dropped
// the bubble, then the fade layer drew it again a few frames later).
private const val NAV_XLABEL_DROP_BEHIND_M = 600.0
private const val NAV_XLABEL_FADE_MS = 1_200L
private const val NAV_XLABEL_HANDOFF_MS = 250L
internal const val NAV_XLABEL_TICK_MS = 80L
private const val NAV_XLABEL_FADE_SRC = "map-nav-xlabels-fade-src"
internal const val NAV_ROADLABEL_FADE_LAYER = "map-nav-roadlabels-fade"
internal var navLabelFeatures: List<Feature> = emptyList() // the uploaded callouts, for the fade hand-off
private val navLabelFading = ArrayList<Pair<Feature, Long>>() // callouts fading out, with their start time
private var navLabelFadeAlpha = -1f
private var navLabelCutAt = -1e12 // the main layers show callouts with atM above this
private var navLabelPendingCut = -1e12 // handed to the fade layer, main layer lets go at [navLabelPendingAt]
private var navLabelPendingAt = 0L
private val navLabelHanded = ArrayList<Pair<String, Double>>() // (name, atM) already handed off this drive
private const val NAV_XLABEL_OFFSET_M = 35.0

// Tried in turn until the bubble clears the route. The rungs are close together on purpose: the
// clearance a given step buys depends on the angle the street crosses at, and a coarse ladder
// overshot a perpendicular street by a whole block to win a few meters.
private val NAV_XLABEL_OFFSETS = doubleArrayOf(1.0, 1.4, 1.8, 2.4, 3.0)

// CLEARANCE IS MEASURED TO THE BUBBLE'S ANCHOR, WHICH IS THE TIP OF ITS TAIL - the chip body sits
// above that point and is far wider than it, so the gap on screen is always smaller than the number
// here, and more so with the camera tilted. 30 m measured clear still drew chips over the blue line
// (user drive 2026-09-19). These are deliberately a walk-back and not a reset: the callouts were
// moved close to the route on purpose in 2026-09-16, because line-center placement had been putting
// them a block away, and the fix for overlap is a few more meters, not the old behavior.
private const val NAV_XLABEL_CLEAR_M = 44.0
private const val NAV_XLABEL_AVOID_M = 30.0 // a callout anchor no nearer a drawn light, stop sign or camera
private const val NAV_XLABEL_MIN_CLEAR_M = 26.0 // below this the bubble would sit on the driven road

/** The Google-style nav road-name BUBBLE: a rounded chip with a pointer tail at the bottom,
 *  registered as a STRETCHABLE style image (stretch zones skip the corners AND the tail so
 *  icon-text-fit can widen the body around any street name without smearing either). One
 *  bitmap per theme; addImage with the same id replaces, so a theme flip just re-registers. */

/** A route time bubble: the nav callout's chip-with-tail in a given fill, registered stretchable
 *  with the same zones so icon-text-fit widens it around any label. */
internal fun addRouteBubbleImage(st: Style, id: String, fill: Int, edge: Int, d: Float) {
    val w = (46 * d).toInt(); val bodyH = 26 * d; val h = (bodyH + 7 * d).toInt(); val r = 8 * d
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val inset = 0.8f * d
    val cx = w / 2f
    val p = android.graphics.Path().apply {
        addRoundRect(android.graphics.RectF(inset, inset, w - inset, bodyH), r, r, android.graphics.Path.Direction.CW)
    }
    val tail = android.graphics.Path().apply {
        moveTo(cx - 5.5f * d, bodyH - 2 * d); lineTo(cx + 5.5f * d, bodyH - 2 * d); lineTo(cx, h - inset); close()
    }
    p.op(tail, android.graphics.Path.Op.UNION)
    c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = fill })
    c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.1f * d; color = edge })
    st.addImage(
        id, bmp,
        listOf(
            org.maplibre.android.maps.ImageStretches(r + d, cx - 7 * d),
            org.maplibre.android.maps.ImageStretches(cx + 7 * d, w - r - d),
        ),
        listOf(org.maplibre.android.maps.ImageStretches(r + d, bodyH - r - d)),
        org.maplibre.android.maps.ImageContent(8 * d, 4 * d, w - 8 * d, bodyH - 4 * d),
    )
}

private fun navBubbleBitmap(dark: Boolean, d: Float, green: Boolean = false, blue: Boolean = false): android.graphics.Bitmap {
    val w = (46 * d).toInt()
    val body = 26 * d
    val h = (body + 7 * d).toInt() // + tail
    val r = 8 * d
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val inset = 0.8f * d
    val rect = android.graphics.RectF(inset, inset, w - inset, body)
    val cx = w / 2f
    // One united path (chip + tail) so the outline strokes the whole teardrop cleanly.
    val p = android.graphics.Path().apply { addRoundRect(rect, r, r, android.graphics.Path.Direction.CW) }
    val tail = android.graphics.Path().apply {
        moveTo(cx - 5.5f * d, body - 2 * d); lineTo(cx + 5.5f * d, body - 2 * d)
        lineTo(cx, h - inset); close()
    }
    p.op(tail, android.graphics.Path.Op.UNION)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = when {
            // The exit callout wears the green of the signs on the road.
            green -> 0xFF14713C.toInt()
            // The turn callout wears the route's blue.
            blue -> 0xFF1A66D9.toInt()
            dark -> 0xFF3D4B63.toInt()
            else -> 0xFFFFFFFF.toInt()
        }
    }
    val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * d
        color = when {
            green -> 0xFFE8F5EC.toInt()
            blue -> 0xFFE8F0FE.toInt()
            dark -> 0xFF6B7C96.toInt()
            else -> 0xFFAEB7C2.toInt()
        }
    }
    c.drawPath(p, fill)
    c.drawPath(p, edge)
    return bmp
}

private const val NAV_BUBBLE_IMG = "map-nav-bubble"
private const val NAV_EXIT_BUBBLE_IMG = "map-nav-exit-bubble"
internal const val NAV_EXIT_SRC = "map-nav-exit-src"
private const val NAV_EXIT_LAYER = "map-nav-exit"
internal const val NAV_SHIELD_SRC = "map-nav-shields-src"
private const val NAV_SHIELD_LAYER = "map-nav-shields" // "map-nav-": kept through turns, hidden in the overview

/** The route shield layer: the basemap's shield images (RoadShields.install), upright, under the
 *  signs and the callouts so those win a collision. */
internal fun ensureNavShieldLayer(style: Style) {
    if (style.getSource(NAV_SHIELD_SRC) == null) style.addSource(GeoJsonSource(NAV_SHIELD_SRC))
    if (style.getLayer(NAV_SHIELD_LAYER) != null) return
    val layer = SymbolLayer(NAV_SHIELD_LAYER, NAV_SHIELD_SRC).withProperties(
        PropertyFactory.iconImage(Expression.get("icon")),
        PropertyFactory.iconSize(1f),
        PropertyFactory.textField(Expression.get("text")),
        PropertyFactory.textSize(11f),
        PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
        PropertyFactory.textHaloWidth(0f),
        PropertyFactory.textColor(
            Expression.switchCase(Expression.get("light"), Expression.color(android.graphics.Color.WHITE), Expression.color(0xFF202124.toInt())),
        ),
        // The Interstate's number sits in the blue, under the red band (as on the basemap's).
        PropertyFactory.textOffset(
            Expression.switchCase(Expression.get("light"), Expression.literal(arrayOf(0f, 0.22f)), Expression.literal(arrayOf(0f, 0f))),
        ),
        PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
        PropertyFactory.textRotationAlignment(Property.TEXT_ROTATION_ALIGNMENT_VIEWPORT),
        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
        PropertyFactory.textPitchAlignment(Property.TEXT_PITCH_ALIGNMENT_VIEWPORT),
        PropertyFactory.iconPadding(6f),
        PropertyFactory.iconOptional(false),
        PropertyFactory.textOptional(false),
    ).apply { minZoom = 11f }
    val below = listOf(CONTROLS_LAYER, NAV_ROADLABEL_LAYER, NAV_TURN_LAYER).firstOrNull { style.getLayer(it) != null }
    if (below != null) style.addLayerBelow(layer, below) else style.addLayer(layer)
}

private const val NAV_TURN_BUBBLE_IMG = "map-nav-turn-bubble"
internal const val NAV_TURN_SRC = "map-nav-turn-src"
private const val NAV_TURN_LAYER = "map-nav-turn"

internal var lastNavLabelKey: Any? = null // self-gate: (on, dark, exclude) - nulled on style reload

/** Below this camera zoom the nav road-name pass does not run (see the pass). The nav camera's own
 *  floor is 15.5 and the callouts fade in from 15, so nothing is lost. */
internal const val NAV_LABEL_PASS_MIN_ZOOM = 14.6

/** Measuring only: `adb shell setprop debug.map.navLabelProbe true` runs the pass at any zoom. */
internal val NAV_LABEL_PASS_PROBE: Boolean by lazy {
    runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.map.navLabelProbe") == "true"
    }.getOrDefault(false)
}
internal val NAV_LABEL_MAJOR_CLASSES = arrayOf("motorway", "trunk", "primary", "secondary")
internal val NAV_LABEL_SLOW_CLASSES = arrayOf("tertiary", "minor")

/** Where [line] meets the route [window] (the first proper crossing in route order, else a
 *  T-junction endpoint within [touchM]), moved along the street by a rung of [NAV_XLABEL_OFFSETS] x
 *  [NAV_XLABEL_OFFSET_M], on whichever side gives the most clearance from the route, as (lng, lat). Null when the street does not meet the window.
 *  Planar maths at the window's latitude: at a few hundred meters the error is centimeters. */
internal fun crossLabelPoint(line: List<Pair<Double, Double>>, window: List<LatLng>, touchM: Double = 25.0, avoid: List<LatLng> = emptyList()): Pair<Double, Double>? {
    if (line.size < 2 || window.size < 2) return null
    val k = Math.cos(Math.toRadians(window[0].lat)) * 111_320.0 // meters per degree of longitude
    val m = 111_320.0 // per degree of latitude
    fun x(lng: Double) = lng * k
    fun y(lat: Double) = lat * m
    // Street as meters, with cumulative length.
    val px = DoubleArray(line.size) { x(line[it].first) }
    val py = DoubleArray(line.size) { y(line[it].second) }
    val cum = DoubleArray(line.size)
    for (i in 1 until line.size) cum[i] = cum[i - 1] + Math.hypot(px[i] - px[i - 1], py[i] - py[i - 1])
    var hitAt = -1.0 // position along the street, meters
    loop@ for (j in 1 until window.size) {
        val ax = x(window[j - 1].lng); val ay = y(window[j - 1].lat)
        val bx = x(window[j].lng); val by = y(window[j].lat)
        for (i in 1 until line.size) {
            val cx = px[i - 1]; val cy = py[i - 1]; val dx = px[i]; val dy = py[i]
            val den = (bx - ax) * (dy - cy) - (by - ay) * (dx - cx)
            if (den == 0.0) continue
            val t = ((cx - ax) * (dy - cy) - (cy - ay) * (dx - cx)) / den
            val u = ((cx - ax) * (by - ay) - (cy - ay) * (bx - ax)) / den
            if (t in 0.0..1.0 && u in 0.0..1.0) { hitAt = cum[i - 1] + u * (cum[i] - cum[i - 1]); break@loop }
        }
    }
    fun distToWindow(qx: Double, qy: Double): Double {
        var best = Double.MAX_VALUE
        for (j in 1 until window.size) {
            val ax = x(window[j - 1].lng); val ay = y(window[j - 1].lat)
            val bx = x(window[j].lng); val by = y(window[j].lat)
            val ddx = bx - ax; val ddy = by - ay
            val len2 = ddx * ddx + ddy * ddy
            val t = if (len2 == 0.0) 0.0 else (((qx - ax) * ddx + (qy - ay) * ddy) / len2).coerceIn(0.0, 1.0)
            best = minOf(best, Math.hypot(ax + t * ddx - qx, ay + t * ddy - qy))
        }
        return best
    }
    if (hitAt < 0) {
        // T-junction: the end that touches the route.
        if (distToWindow(px[0], py[0]) <= touchM) hitAt = 0.0
        else if (distToWindow(px.last(), py.last()) <= touchM) hitAt = cum.last()
        else return null
    }
    fun at(pos: Double): Pair<Double, Double> {
        val p = pos.coerceIn(0.0, cum.last())
        var i = 1
        while (i < cum.size - 1 && cum[i] < p) i++
        val seg = cum[i] - cum[i - 1]
        val f = if (seg == 0.0) 0.0 else (p - cum[i - 1]) / seg
        return (px[i - 1] + f * (px[i] - px[i - 1])) to (py[i - 1] + f * (py[i] - py[i - 1]))
    }
    // Either side of the route, whichever clears it best, and farther out when the near offset
    // still leaves the bubble over the road (user 2026-09-17: callouts clipped the driven road).
    // The first candidate with real clearance wins; otherwise the farthest one does.
    // Drawn street furniture (lights, stop signs, cameras), in the same meters: a candidate this
    // close to one is skipped, since the chip would sit on it (2026-10-03; lights are often on a
    // corner, not the junction's middle, so the far side of the street is usually clear).
    val ax = DoubleArray(avoid.size) { x(avoid[it].lng) }
    val ay = DoubleArray(avoid.size) { y(avoid[it].lat) }
    fun nearFurniture(qx: Double, qy: Double): Boolean {
        for (i in ax.indices) if (Math.hypot(ax[i] - qx, ay[i] - qy) < NAV_XLABEL_AVOID_M) return true
        return false
    }
    var best: Pair<Double, Double>? = null
    var bestClear = -1.0
    for (mult in NAV_XLABEL_OFFSETS) {
        for (side in intArrayOf(-1, 1)) {
            val p = at(hitAt + side * NAV_XLABEL_OFFSET_M * mult)
            if (nearFurniture(p.first, p.second)) continue
            val clear = distToWindow(p.first, p.second)
            if (clear > bestClear) { bestClear = clear; best = p }
        }
        if (bestClear >= NAV_XLABEL_CLEAR_M) break
    }
    // No room on either side: no callout. A bubble that clips the road you are driving is worse
    // than a missing street name (user 2026-09-17).
    if (bestClear < NAV_XLABEL_MIN_CLEAR_M) return null
    val pick = best ?: return null
    return (pick.first / k) to (pick.second / m)
}

/** The tier filter plus "not behind the puck": every callout carries its own distance along the
 *  route, and [navLabelCutAt] is the last one handed to the fade layer. Callouts used to hang behind the car
 *  and slide under the ETA bar (user 2026-09-17). */
private fun navLabelPassedFilter(tier: Expression): Expression = Expression.all(
    tier,
    Expression.gt(
        Expression.coalesce(Expression.get(NAV_XLABEL_AT_PROP), Expression.literal(Double.MAX_VALUE)),
        Expression.literal(navLabelCutAt),
    ),
)

/** Moves passed callouts off the main layers once they have ridden down to the nav bar. The main
 *  layers are only re-filtered when a callout is actually let go (a setFilter re-runs that layer's
 *  placement: doing it every 25 m cost measurable main-thread time on a 4a, 126 ms worst message vs
 *  37 ms, 2026-09-17). The fade itself is a CONSTANT opacity on [NAV_ROADLABEL_FADE_LAYER], a
 *  paint-only change; a data-driven fade on the main layers would re-run their placement every
 *  tick. Only callouts the puck has passed are projected, usually none to two per tick. */
internal fun applyNavLabelProgress(
    style: Style,
    progressM: Double,
    nowMs: Long,
    zoom: () -> Double,
    offScreen: (lat: Double, lng: Double) -> Boolean,
) {
    // Second half of a hand-off: the fade layer has had time to draw it, so the main layer lets go.
    if (navLabelPendingCut > navLabelCutAt && nowMs >= navLabelPendingAt) {
        setNavLabelCut(style, navLabelPendingCut)
    }
    val handoffFrom = maxOf(navLabelCutAt, navLabelPendingCut)
    var newest = Double.NEGATIVE_INFINITY
    val gone = ArrayList<Feature>()
    for (f in navLabelFeatures) {
        val a = navLabelAt(f) ?: continue
        if (a <= handoffFrom || a > progressM) continue
        val pt = f.geometry() as? Point ?: continue
        if (a < progressM - NAV_XLABEL_DROP_BEHIND_M || offScreen(pt.latitude(), pt.longitude())) {
            newest = maxOf(newest, a)
            gone += f
        }
    }
    if (gone.isNotEmpty()) {
        // Everything at or behind the newest one goes with it (the filter is a single threshold).
        val z = zoom()
        navLabelFeatures.filter { f ->
            val a = navLabelAt(f)
            a != null && a > handoffFrom && a <= newest &&
                (z >= 15.5 || f.getStringProperty("tier") == "major") &&
                navLabelFading.none { it.first === f }
        }.forEach { f ->
            navLabelFading.add(f to nowMs + NAV_XLABEL_HANDOFF_MS)
            navLabelHanded.add((f.getStringProperty("name") ?: "") to (navLabelAt(f) ?: 0.0))
        }
        uploadNavLabelFade(style)
        navLabelPendingCut = newest
        navLabelPendingAt = nowMs + NAV_XLABEL_HANDOFF_MS
    }
    if (navLabelFading.isEmpty()) return
    if (navLabelFading.removeAll { nowMs - it.second >= NAV_XLABEL_FADE_MS }) uploadNavLabelFade(style)
    val newestStart = navLabelFading.maxOfOrNull { it.second } ?: return
    val alpha = (1f - (nowMs - newestStart).toFloat() / NAV_XLABEL_FADE_MS).coerceIn(0f, 1f)
    if (kotlin.math.abs(alpha - navLabelFadeAlpha) < 0.03f) return
    navLabelFadeAlpha = alpha
    (style.getLayer(NAV_ROADLABEL_FADE_LAYER) as? SymbolLayer)?.setProperties(
        PropertyFactory.textOpacity(alpha), PropertyFactory.iconOpacity(alpha),
    )
}

private fun navLabelAt(f: Feature): Double? =
    if (f.hasProperty(NAV_XLABEL_AT_PROP)) f.getNumberProperty(NAV_XLABEL_AT_PROP).toDouble() else null

private fun setNavLabelCut(style: Style, cutAt: Double) {
    navLabelCutAt = cutAt
    (style.getLayer(NAV_ROADLABEL_LAYER) as? SymbolLayer)
        ?.setFilter(navLabelPassedFilter(Expression.eq(Expression.get("tier"), Expression.literal("major"))))
    (style.getLayer(NAV_ROADLABEL_MINOR_LAYER) as? SymbolLayer)
        ?.setFilter(navLabelPassedFilter(Expression.eq(Expression.get("tier"), Expression.literal("minor"))))
}

/** A freshly uploaded set recomputes every callout's atM, so a street already handed off can come
 *  back a meter or two above the old cut: lift the cut over any callout whose street was handed
 *  off within 60 m of it. Without this a passed bubble reappeared for a beat at each re-upload. */
internal fun resetNavLabelCut(style: Style) {
    var cut = maxOf(navLabelCutAt, navLabelPendingCut)
    for (f in navLabelFeatures) {
        val a = navLabelAt(f) ?: continue
        val name = f.getStringProperty("name") ?: continue
        if (a > cut && navLabelHanded.any { it.first == name && kotlin.math.abs(it.second - a) < 60.0 }) cut = a
    }
    if (cut != navLabelCutAt) {
        navLabelPendingCut = maxOf(navLabelPendingCut, cut)
        setNavLabelCut(style, cut)
    }
}

/** A new route line measures its callouts from its own start. The cut kept the old line's
 *  progress, so after a reroute, a healed route, an added stop or an accepted faster route every
 *  white callout of the new line counted as passed, for as far as the old line had been driven:
 *  47 minutes into a drive, none showed for the rest of it (2026-10-07). */
internal fun resetNavLabelsForLine(style: Style) {
    navLabelFeatures = emptyList()
    navLabelFading.clear()
    navLabelHanded.clear()
    navLabelPendingCut = -1e12
    runCatching {
        style.getSourceAs<GeoJsonSource>(NAV_XLABEL_SRC)?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        uploadNavLabelFade(style)
        setNavLabelCut(style, -1e12)
    }
}

private fun uploadNavLabelFade(style: Style) {
    navLabelFadeAlpha = -1f
    style.getSourceAs<GeoJsonSource>(NAV_XLABEL_FADE_SRC)
        ?.setGeoJson(FeatureCollection.fromFeatures(navLabelFading.map { it.first }))
    (style.getLayer(NAV_ROADLABEL_FADE_LAYER) as? SymbolLayer)?.setProperties(
        PropertyFactory.textOpacity(1f), PropertyFactory.iconOpacity(1f),
    )
}

/** Google-style floating road labels during NAV: horizontal, viewport-aligned name chips over the
 *  roads you're crossing or driving beside - far more legible than the line-following basemap
 *  labels, especially with the camera tilted (user 2026-07-16). A heavy rounded halo gives the
 *  chip look; LINE_CENTER placement puts one per road with the collision engine decluttering. */
internal fun ensureNavRoadLabels(style: Style, on: Boolean, dark: Boolean, density: Float, exclude: List<String>) {
    // Cheap self-gate so callers can invoke per recomposition (audit-3e rule: no per-frame JNI
    // probes) - a change in theme, nav state or the route's own road list re-runs it.
    val key = listOf(on, dark, exclude, uiWantsLatinLabels())
    if (key == lastNavLabelKey) return
    lastNavLabelKey = key
    // A fresh drive starts at zero: without this the last drive's progress stayed in the filter and
    // the first callouts of the new one were treated as already passed.
    navLabelFeatures = emptyList()
    navLabelFading.clear()
    navLabelFadeAlpha = -1f
    navLabelCutAt = -1e12
    navLabelPendingCut = -1e12
    navLabelHanded.clear()
    val ids = listOf(NAV_ROADLABEL_LAYER, NAV_ROADLABEL_MINOR_LAYER, NAV_ROADLABEL_FADE_LAYER)
    // The bubbles REPLACE the basemap's line-following road names during nav - both drawing is a
    // doubled label ("2nd Street" along the road right under its own bubble, device-caught
    // 2026-07-17), and hiding the basemap set is placement work saved every frame (Google hides
    // them in nav too). Restored the moment nav ends.
    val basemapNames = listOf("highway-name-path", "highway-name-minor", "highway-name-major")
    basemapNames.forEach {
        style.getLayer(it)?.setProperties(PropertyFactory.visibility(if (on) Property.NONE else Property.VISIBLE))
    }
    if (!on) {
        ids.forEach { (style.getLayer(it) as? SymbolLayer)?.setProperties(PropertyFactory.visibility(Property.NONE)) }
        style.getSourceAs<GeoJsonSource>(NAV_XLABEL_SRC)?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        style.getSourceAs<GeoJsonSource>(NAV_XLABEL_FADE_SRC)?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        return
    }
    if (style.getSource(NAV_XLABEL_SRC) == null) style.addSource(GeoJsonSource(NAV_XLABEL_SRC))
    // Stretch zones: the horizontal middle EXCLUDING the tail's span (two zones), the vertical
    // middle of the body only; content box = where text may sit (tail stays below it).
    val d = density
    val w = 46 * d; val body = 26 * d; val r = 8 * d; val cx = w / 2f
    style.addImage(
        NAV_BUBBLE_IMG, navBubbleBitmap(dark, d),
        listOf(
            org.maplibre.android.maps.ImageStretches(r + d, cx - 7 * d),
            org.maplibre.android.maps.ImageStretches(cx + 7 * d, w - r - d),
        ),
        listOf(org.maplibre.android.maps.ImageStretches(r + d, body - r - d)),
        org.maplibre.android.maps.ImageContent(6 * d, 3 * d, w - 6 * d, body - 3 * d),
    )
    // The green twin, for the exit you are taking (same geometry, so the same stretch zones).
    style.addImage(
        NAV_EXIT_BUBBLE_IMG, navBubbleBitmap(dark, d, green = true),
        listOf(
            org.maplibre.android.maps.ImageStretches(r + d, cx - 7 * d),
            org.maplibre.android.maps.ImageStretches(cx + 7 * d, w - r - d),
        ),
        listOf(org.maplibre.android.maps.ImageStretches(r + d, body - r - d)),
        org.maplibre.android.maps.ImageContent(6 * d, 3 * d, w - 6 * d, body - 3 * d),
    )
    // The exit you are taking gets its own green callout (user 2026-09-17): the exits you drive
    // past keep the basemap's shields, and this one says which is yours. Its own source so it
    // updates per maneuver without touching the cross-street set.
    if (style.getSource(NAV_EXIT_SRC) == null) style.addSource(GeoJsonSource(NAV_EXIT_SRC))
    if (style.getLayer(NAV_EXIT_LAYER) == null) {
        style.addLayer(
            SymbolLayer(NAV_EXIT_LAYER, NAV_EXIT_SRC).withProperties(
                PropertyFactory.textField(Expression.get("name")),
                PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                PropertyFactory.textSize(13.5f),
                PropertyFactory.textColor("#FFFFFF"),
                PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_POINT),
                PropertyFactory.textRotationAlignment(Property.TEXT_ROTATION_ALIGNMENT_VIEWPORT),
                PropertyFactory.textPitchAlignment(Property.TEXT_PITCH_ALIGNMENT_VIEWPORT),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
                PropertyFactory.iconImage(NAV_EXIT_BUBBLE_IMG),
                PropertyFactory.iconTextFit(Property.ICON_TEXT_FIT_BOTH),
                PropertyFactory.textAnchor(Property.TEXT_ANCHOR_BOTTOM),
                PropertyFactory.textOffset(arrayOf(0f, -0.9f)),
                // Yours is the one callout that never yields: it is the next thing you must do.
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.textAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(false),
            ),
        )
    }
    // The blue twin, for the street the next turn enters (user 2026-10-02).
    style.addImage(
        NAV_TURN_BUBBLE_IMG, navBubbleBitmap(dark, d, blue = true),
        listOf(
            org.maplibre.android.maps.ImageStretches(r + d, cx - 7 * d),
            org.maplibre.android.maps.ImageStretches(cx + 7 * d, w - r - d),
        ),
        listOf(org.maplibre.android.maps.ImageStretches(r + d, body - r - d)),
        org.maplibre.android.maps.ImageContent(6 * d, 3 * d, w - 6 * d, body - 3 * d),
    )
    if (style.getSource(NAV_TURN_SRC) == null) style.addSource(GeoJsonSource(NAV_TURN_SRC))
    if (style.getLayer(NAV_TURN_LAYER) == null) {
        style.addLayer(
            SymbolLayer(NAV_TURN_LAYER, NAV_TURN_SRC).withProperties(
                PropertyFactory.textField(Expression.get("name")),
                PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
                PropertyFactory.textSize(13.5f),
                PropertyFactory.textColor("#FFFFFF"),
                PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_POINT),
                PropertyFactory.textRotationAlignment(Property.TEXT_ROTATION_ALIGNMENT_VIEWPORT),
                PropertyFactory.textPitchAlignment(Property.TEXT_PITCH_ALIGNMENT_VIEWPORT),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
                PropertyFactory.iconImage(NAV_TURN_BUBBLE_IMG),
                PropertyFactory.iconTextFit(Property.ICON_TEXT_FIT_BOTH),
                PropertyFactory.textAnchor(Property.TEXT_ANCHOR_BOTTOM),
                PropertyFactory.textOffset(arrayOf(0f, -0.9f)),
                PropertyFactory.textMaxWidth(12f),
                // Like the exit callout, it never yields: it names the next thing you do.
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.textAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(false),
            ),
        )
    }
    fun layer(id: String, tier: String, minZ: Float, fade: Pair<Float, Float>? = null) {
        // Google only calls out OTHER streets - never the road you're driving. The crossing pass
        // in MapCanvas only emits points for streets that meet the route ahead and are not on
        // the route's own names/refs; the tier splits them by road class for the zoom gates.
        val filter = Expression.eq(Expression.get("tier"), Expression.literal(tier))
        (style.getLayer(id) as? SymbolLayer)?.let { it.setFilter(navLabelPassedFilter(filter)); return }
        run {
            // Under the traffic-control claim and the POIs (2026-10-03, owner: "labels
            // occluding anything"): MapLibre places the top layer first, so a callout above the
            // claim won every collision and sat on the light. Below the LOWEST of them, the
            // callout yields to lights, stop signs and places alike.
            val underCamera = style.layers.firstOrNull { it.id == CONTROLS_CLAIM_LAYER || it.id == AMBIENT_LAYER }?.id
            val bubble = SymbolLayer(id, NAV_XLABEL_SRC)
                .withFilter(navLabelPassedFilter(filter))
                .withProperties(
                    PropertyFactory.textField(roadLabelTextField()),
                    PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                    PropertyFactory.textSize(12.5f),
                    PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_POINT),
                    // Horizontal + upright regardless of the road's angle or the camera tilt -
                    // the whole point vs the line-following basemap labels. The ICON pins to
                    // the viewport too, else the bubble would rotate with the road.
                    PropertyFactory.textRotationAlignment(Property.TEXT_ROTATION_ALIGNMENT_VIEWPORT),
                    PropertyFactory.textPitchAlignment(Property.TEXT_PITCH_ALIGNMENT_VIEWPORT),
                    PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
                    PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
                    // Google's callout: the chip floats over the road with the tail touching
                    // it - bottom anchor puts the tail tip on the line point.
                    PropertyFactory.iconImage(NAV_BUBBLE_IMG),
                    PropertyFactory.iconTextFit(Property.ICON_TEXT_FIT_BOTH),
                    PropertyFactory.textAnchor(Property.TEXT_ANCHOR_BOTTOM),
                    PropertyFactory.textOffset(arrayOf(0f, -0.9f)), // lift text into the body; the tail hangs below
                    // Big collision padding = sparse placement: the thinning lever (user
                    // 2026-07-16, "thin out the bubbles for rendering/efficiency").
                    PropertyFactory.textPadding(26f),
                    PropertyFactory.textHaloWidth(0f), // the bubble IS the backing now
                ).apply { minZoom = minZ }
            if (underCamera != null) style.addLayerBelow(bubble, underCamera) else style.addLayer(bubble)
        }
        // The nav camera's zoom is SPEED-SCALED (z18 crawling -> z15.5 at highway speed), so a
        // hard minZoom cut made the whole cross-street tier pop in/out at once as speed crossed
        // the boundary (user drive 2026-07-16). A zoom-interpolated opacity fades the tier over
        // ~half a zoom level instead; the layer arms slightly below the fade so tiles/placement
        // are ready when the labels become visible. The narrow invisible-but-placed band is the
        // cost of the smooth entrance - keep it half a level, not more.
        if (fade != null) {
            val op = Expression.interpolate(
                Expression.linear(), Expression.zoom(),
                Expression.stop(fade.first, 0f), Expression.stop(fade.second, 1f),
            )
            (style.getLayer(id) as? SymbolLayer)?.setProperties(
                PropertyFactory.textOpacity(op), PropertyFactory.iconOpacity(op),
            )
        }
    }
    // Cross-street tier: majors from z14; MINOR streets from z16 - in a neighborhood the streets
    // you cross ARE class minor (dropping them entirely made the layer near-mute on residential
    // drives, user 2026-07-17), and the nav camera only sits at z16+ at surface speeds, so the
    // minors show exactly when cross-streets matter and stay out of the highway view.
    // TERTIARY rides the slow tier with the minors (2026-07-16): at highway zoom collector roads
    // are noise, and every placed symbol is per-frame collision work - highway speed shows only
    // motorway..secondary crossings, town speed fades the rest in.
    layer(NAV_ROADLABEL_LAYER, "major", 14f)
    // Minor tier from z15 (2026-07-21, user: cross-street bubbles should show at highway speed
    // too) - the nav camera's speed-scaled zoom bottoms out at ~15.8, so the old z16.2-16.8 fade
    // kept minors invisible above ~town speed. The include-list filter (<= 60 crossing names) and
    // the fat textPadding keep placement bounded, so the per-frame collision cost stays tame.
    layer(NAV_ROADLABEL_MINOR_LAYER, "minor", 15f, fade = 15.2f to 15.7f)
    // Passed callouts fade out here (see applyNavLabelProgress). It never takes part in collision:
    // a bubble on its way out must not push away the ones ahead.
    if (style.getSource(NAV_XLABEL_FADE_SRC) == null) style.addSource(GeoJsonSource(NAV_XLABEL_FADE_SRC))
    style.getSourceAs<GeoJsonSource>(NAV_XLABEL_FADE_SRC)?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
    if (style.getLayer(NAV_ROADLABEL_FADE_LAYER) == null) {
        style.addLayer(
            SymbolLayer(NAV_ROADLABEL_FADE_LAYER, NAV_XLABEL_FADE_SRC).withProperties(
                PropertyFactory.textField(roadLabelTextField()),
                PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                PropertyFactory.textSize(12.5f),
                PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_POINT),
                PropertyFactory.textRotationAlignment(Property.TEXT_ROTATION_ALIGNMENT_VIEWPORT),
                PropertyFactory.textPitchAlignment(Property.TEXT_PITCH_ALIGNMENT_VIEWPORT),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
                PropertyFactory.iconImage(NAV_BUBBLE_IMG),
                PropertyFactory.iconTextFit(Property.ICON_TEXT_FIT_BOTH),
                PropertyFactory.textAnchor(Property.TEXT_ANCHOR_BOTTOM),
                PropertyFactory.textOffset(arrayOf(0f, -0.9f)),
                PropertyFactory.textHaloWidth(0f),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.textAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.textIgnorePlacement(true),
                PropertyFactory.textOpacity(0f),
                PropertyFactory.iconOpacity(0f),
            ),
        )
    }
    ids.forEach {
        (style.getLayer(it) as? SymbolLayer)?.setProperties(
            PropertyFactory.visibility(Property.VISIBLE),
            PropertyFactory.textColor(if (dark) "#e8eaed" else "#202124"),
        )
    }
}

// Turn arrows on the route (issue #804): a short white arrow in a dark casing through each turn
// ahead, Google's shape. Read from the TurnArrows holder, so MapScreen carries no parameter for it.
private const val TURN_ARROW_SRC = "map-turn-arrows-src"
private const val TURN_ARROW_CASING_LAYER = "map-turn-arrows-casing"
private const val TURN_ARROW_LAYER = "map-turn-arrows"
private const val TURN_ARROW_HEAD_LAYER = "map-turn-arrows-head"
private const val TURN_ARROW_HEAD_IMG = "map-turn-arrow-head"

internal fun ensureTurnArrows(style: Style, arrows: List<com.lampp.nmaxconnect.feature.map.core.nav.TurnArrowGeometry.Arrow>) {
    if (style.getSource(TURN_ARROW_SRC) == null) {
        if (arrows.isEmpty()) return
        style.addSource(GeoJsonSource(TURN_ARROW_SRC))
        if (style.getImage(TURN_ARROW_HEAD_IMG) == null) style.addImage(TURN_ARROW_HEAD_IMG, turnArrowHeadBitmap())
    }
    // Seated directly above the topmost route piece, below the labels, and seated AGAIN when a
    // piece has come in above them since: the stretch ahead and the tail arrive with the drive,
    // each placed under the first label, which put them over the arrows (seen on a 4a).
    // Every route line layer, the pieces' pending "-b" copies included (map-route-cut-b sat
    // above the arrows and hid their bodies on a 4a); the route's bubbles are symbols and skipped.
    val layers = style.layers
    val routeTop = layers.indexOfLast { it.id.startsWith("map-route") && it !is SymbolLayer }
    val mine = layers.indexOfFirst { it.id == TURN_ARROW_CASING_LAYER }
    if (mine < 0 || (routeTop >= 0 && mine < routeTop)) {
        for (id in listOf(TURN_ARROW_HEAD_LAYER, TURN_ARROW_LAYER, TURN_ARROW_CASING_LAYER)) runCatching { style.removeLayer(id) }
        val zoomed = { lo: Float, hi: Float -> Expression.interpolate(Expression.exponential(1.5f), Expression.zoom(), Expression.stop(14, lo), Expression.stop(18, hi)) }
        val casing = LineLayer(TURN_ARROW_CASING_LAYER, TURN_ARROW_SRC).withProperties(
            PropertyFactory.lineColor("#202124"), PropertyFactory.lineOpacity(0.85f), PropertyFactory.lineWidth(zoomed(10f, 24f)),
            PropertyFactory.lineCap(Property.LINE_CAP_BUTT), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ).apply { minZoom = 14f }
        val body = LineLayer(TURN_ARROW_LAYER, TURN_ARROW_SRC).withProperties(
            PropertyFactory.lineColor("#FFFFFF"), PropertyFactory.lineWidth(zoomed(5f, 14f)),
            PropertyFactory.lineCap(Property.LINE_CAP_BUTT), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        ).apply { minZoom = 14f }
        val head = SymbolLayer(TURN_ARROW_HEAD_LAYER, TURN_ARROW_SRC)
            .withFilter(Expression.eq(Expression.get("head"), Expression.literal(true)))
            .withProperties(
                PropertyFactory.iconImage(TURN_ARROW_HEAD_IMG),
                PropertyFactory.iconRotate(Expression.get("bearing")),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconSize(zoomed(0.7f, 1.6f)),
            ).apply { minZoom = 14f }
        val above = layers.getOrNull(routeTop)?.id
        if (above != null) {
            style.addLayerAbove(casing, above); style.addLayerAbove(body, casing.id); style.addLayerAbove(head, body.id)
        } else { style.addLayer(casing); style.addLayer(body); style.addLayer(head) }
    }
    val features = arrows.flatMap { a ->
        val line = Feature.fromGeometry(LineString.fromLngLats(a.points.map { Point.fromLngLat(it.lng, it.lat) }))
        val end = a.points.last()
        val head = Feature.fromGeometry(Point.fromLngLat(end.lng, end.lat)).apply {
            addBooleanProperty("head", true); addNumberProperty("bearing", a.endBearingDeg)
        }
        listOf(line, head)
    }
    (style.getSource(TURN_ARROW_SRC) as? GeoJsonSource)?.setGeoJson(FeatureCollection.fromFeatures(features))
    android.util.Log.i("MapTurnArrows", "set ${arrows.size} arrow(s), seated ${if (mine < 0 || (routeTop >= 0 && mine < routeTop)) "now" else "before"}")
}

/** The arrowhead: a white triangle in a dark casing, pointing up (north); the layer turns it. */
private fun turnArrowHeadBitmap(): Bitmap {
    val w = 56; val h = 44
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val path = Path().apply { moveTo(w / 2f, 2f); lineTo(w - 2f, h - 2f); lineTo(w / 2f, h - 14f); lineTo(2f, h - 2f); close() }
    canvas.drawPath(
        path,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xD9202124.toInt(); style = Paint.Style.STROKE; strokeWidth = 6f; strokeJoin = Paint.Join.ROUND
        }
    )
    canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.FILL })
    return bmp
}
