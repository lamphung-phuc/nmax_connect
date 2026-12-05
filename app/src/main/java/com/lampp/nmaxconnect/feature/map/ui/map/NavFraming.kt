package com.lampp.nmaxconnect.feature.map.ui.map

import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Where the drive camera puts the arrow and how far its speed zoom pulls back, from the part of
 * the map the drive's chrome leaves visible (SPEC 4.7, "Framing").
 *
 * At the default display and font size the frame is the old one: the arrow [DEFAULT_PAD] down
 * (72.5 percent of the map) and the speed's zoom. A large display size or large text grows the
 * turn card down and the bottom chrome up. The arrow then rises until what hangs under it (the
 * road-name pill) clears the bottom chrome, and the zoom pulls back by how much shorter the map
 * between the card and the arrow is than on the same phone at default size.
 */
internal object NavFraming {
    /** Camera top padding as a fraction of the map height at default size: the arrow sits 72.5 percent down. */
    const val DEFAULT_PAD = 0.45

    /** The arrow never rises above this fraction of the map, whatever sits under it. */
    const val MIN_PUCK_FRAC = 0.55

    /** The turn card's bottom edge at default display and font size, in dp from the map's top
     *  (status bar included). The reference the look-ahead is measured against. */
    const val REF_TOP_DP = 230.0

    /** On a screen too short for [REF_TOP_DP] the reference look-ahead is this fraction of the map. */
    const val REF_MIN_AHEAD_FRAC = 0.25

    /** Room below the arrow's point that its glyph takes; the road-name pill hangs this far under it. */
    const val ARROW_BELOW_PX = 62

    /** Half the arrow's width at the default arrow size (the 202 px puck bitmap). */
    const val ARROW_HALF_PX = 101f

    /** Kept between the arrow (or the pill under it) and the bottom chrome. */
    const val MARGIN_DP = 8.0

    /** The road-name pill above the bar sits this far over the bar's top edge. */
    const val BAR_PILL_GAP_DP = 10.0

    /** Look-ahead at or above this share of the default needs no zoom change, so a lane strip or a
     *  "Then" tab at default size leaves the zoom alone. */
    const val DEAD_RATIO = 0.8

    /** At or below this share the zoom makes up the whole difference. Between the two it ramps. */
    const val FULL_RATIO = 0.6

    /** The most the zoom pulls back, in zoom levels. */
    const val MAX_ZOOM_OUT = 1.5

    /** The pull-back never takes the camera's own zoom below this. Lights and stop signs draw from
     *  z15.4 and the minor street callouts from z15.2. */
    const val ZOOM_FLOOR = 15.5

    /** A change in the measured chrome is adopted once it has held this long, so a bar being
     *  dragged or a card animating in does not walk the camera. */
    const val SETTLE_MS = 400L

    /** Near a turn or a fork the camera comes in to this, however fast the bike goes (owner 2026-11-11: riders take
     *  turns fast, and the speed's zoom-out hid the turn). Closer than the standstill zoom (18.5). */
    const val NEAR_TURN_ZOOM = 19.0

    /** Fully in at this distance from the turn. */
    const val NEAR_TURN_FULL_M = 60.0

    /** The zoom starts coming in this far out, or [NEAR_TURN_LEAD_S] of riding when that is farther. */
    const val NEAR_TURN_START_M = 150.0
    const val NEAR_TURN_LEAD_S = 8.0

    /** [zoom] brought in toward [NEAR_TURN_ZOOM] as the turn [turnM] away comes near at [speedMps]; never farther
     *  out than [zoom]. NaN (no turn ahead) leaves it. */
    fun nearTurn(zoom: Double, turnM: Double, speedMps: Double): Double {
        if (turnM.isNaN()) return zoom
        val start = max(NEAR_TURN_START_M, speedMps * NEAR_TURN_LEAD_S)
        val w = ((start - turnM) / (start - NEAR_TURN_FULL_M)).coerceIn(0.0, 1.0)
        return max(zoom, zoom + w * (NEAR_TURN_ZOOM - zoom))
    }

    class Frame(val pad: Double, val zoomOffset: Double)

    val DEFAULT = Frame(DEFAULT_PAD, 0.0)

    /**
     * The frame for a map [mapHeightPx] tall at [density] px per dp, on a phone whose default
     * density is [defaultDensity]. [topPx] is the bottom edge of the chrome over the map's top (0
     * when none), [bottomPx] the top edge of the chrome under the arrow's column (0 when none),
     * [belowPuckPx] what must fit between the arrow's point and that edge.
     */
    fun frame(
        mapHeightPx: Double,
        density: Double,
        defaultDensity: Double,
        topPx: Double,
        bottomPx: Double,
        belowPuckPx: Double,
        northUp: Boolean = false,
    ): Frame {
        if (mapHeightPx <= 0.0 || density <= 0.0) return DEFAULT
        val h = mapHeightPx
        if (northUp) {
            // North-up, the road ahead can run any way on screen, so the arrow takes the middle of
            // the map the chrome leaves, never lower than its heading-up place.
            val bottom = if (bottomPx > 0.0) bottomPx else h
            val y = ((topPx.coerceIn(0.0, h) + bottom) / 2).coerceIn(h / 2, h * (1 + DEFAULT_PAD) / 2)
            return Frame(2 * y / h - 1, 0.0)
        }
        val lowest = if (bottomPx > 0.0) bottomPx - belowPuckPx - MARGIN_DP * density else h
        val defaultY = h * (1 + DEFAULT_PAD) / 2
        val y = min(defaultY, lowest).coerceAtLeast(h * MIN_PUCK_FRAC)
        val pad = if (y >= defaultY) DEFAULT_PAD else 2 * y / h - 1
        val aheadDp = (y - topPx.coerceIn(0.0, y)) / density
        val defaultDp = h / (if (defaultDensity > 0.0) defaultDensity else density)
        val refAheadDp = max(defaultDp * (1 + DEFAULT_PAD) / 2 - REF_TOP_DP, defaultDp * REF_MIN_AHEAD_FRAC)
        return Frame(pad, zoomOffset(aheadDp / refAheadDp))
    }

    /** Zoom levels to pull back for a look-ahead [ratio] of the default (1 = the same). */
    fun zoomOffset(ratio: Double): Double {
        if (ratio >= DEAD_RATIO) return 0.0
        val w = ((DEAD_RATIO - ratio) / (DEAD_RATIO - FULL_RATIO)).coerceAtMost(1.0)
        val full = kotlin.math.ln(ratio.coerceAtLeast(1e-3)) / kotlin.math.ln(2.0)
        return (w * full).coerceAtLeast(-MAX_ZOOM_OUT)
    }

    /** The speed's zoom pulled back by [offset], not below [ZOOM_FLOOR] on that account. */
    fun zoom(speedZoom: Double, offset: Double): Double =
        max(speedZoom + offset, min(speedZoom, ZOOM_FLOOR))

    /**
     * The top of the bottom chrome under the arrow's column, in px, 0 when nothing is known: the
     * bar, the road-name pill when it sits above the bar, and the speed box when large text has
     * widened it under the arrow (at default size it stays in the corner).
     */
    fun bottomEdge(
        mapWidthPx: Double,
        density: Double,
        barTopPx: Double,
        pillAboveBar: Boolean,
        pillHeightPx: Double,
        speedTopPx: Double,
        speedRightPx: Double,
        arrowHalfPx: Double,
    ): Double {
        var b = if (barTopPx > 0.0) barTopPx else Double.MAX_VALUE
        if (barTopPx > 0.0 && pillAboveBar && pillHeightPx > 0.0) b -= BAR_PILL_GAP_DP * density + pillHeightPx
        if (speedTopPx > 0.0 && speedRightPx + MARGIN_DP * density > mapWidthPx / 2 - arrowHalfPx) b = min(b, speedTopPx)
        return if (b == Double.MAX_VALUE) 0.0 else b
    }

    /** What hangs under the arrow's point: its own glyph, and the road-name pill when that is pinned under it. */
    fun belowPuck(pillUnderArrow: Boolean, pillHeightPx: Double): Double =
        ARROW_BELOW_PX + if (pillUnderArrow) pillHeightPx else 0.0

    /** The tilt the drive camera takes at [zoom] when it wants [wantedDeg]: flatter below
     *  `NAV_TILT_FULL_ZOOM` (`navTiltCap`), whether a pinch or the zoom to the next turn took it there. */
    fun tiltAt(zoom: Double, wantedDeg: Double): Double = min(wantedDeg, navTiltCap(zoom))
}

/**
 * The point of the next maneuver the drive camera zooms in near (NavFraming.nearTurn), written by `NavController` as the step changes and read per frame by the drive ticker.
 * Null while no drive is on or the route has no maneuver ahead. A continue or straight step the
 * voice is silent for (no genuine lane fork, `continueHasGenuineFork`, NavEngine's own rule) asks
 * nothing of the driver, so the point is the first step past those; a straight step with a fork
 * the voice announces is a target, and the arrival counts as a turn.
 */
internal object NavTurnTarget {
    @JvmField var point: com.lampp.nmaxconnect.feature.map.core.model.LatLng? = null
    private var route: com.lampp.nmaxconnect.feature.map.core.model.Route? = null
    private var step = -1

    /** Where each alternate leaves the route: the camera comes in for these as for a turn. */
    @JvmField var forks: List<com.lampp.nmaxconnect.feature.map.core.model.LatLng> = emptyList()
    private var alternates: List<com.lampp.nmaxconnect.feature.map.core.nav.NavSession.Alternate>? = null
    private var forkRoute: com.lampp.nmaxconnect.feature.map.core.model.Route? = null

    /** An alternate this far off the route's line has left it. */
    const val FORK_SPLIT_M = 25.0

    /** A point counts as ahead within this of the bike's heading. */
    private const val AHEAD_DEG = 70.0

    /** Change-gated on the route and the alternates list. */
    fun updateForks(route: com.lampp.nmaxconnect.feature.map.core.model.Route?, alternates: List<com.lampp.nmaxconnect.feature.map.core.nav.NavSession.Alternate>) {
        if (alternates === this.alternates && route === forkRoute) return
        this.alternates = alternates
        forkRoute = route
        forks = if (route == null) emptyList() else alternates.mapNotNull { forkOf(route.polyline, it.route.polyline) }
    }

    /** The last point of [alt] still on [line] before it goes more than [FORK_SPLIT_M] off; null when it never leaves. */
    fun forkOf(line: List<com.lampp.nmaxconnect.feature.map.core.model.LatLng>, alt: List<com.lampp.nmaxconnect.feature.map.core.model.LatLng>): com.lampp.nmaxconnect.feature.map.core.model.LatLng? {
        if (line.size < 2 || alt.isEmpty()) return null
        val cum = com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.cumulative(line)
        var along = 0.0
        var last: com.lampp.nmaxconnect.feature.map.core.model.LatLng? = null
        for (p in alt) {
            val (a, off) = com.lampp.nmaxconnect.feature.map.core.nav.NavEngine.projectNearAnchor(line, cum, p, along)
            if (off > FORK_SPLIT_M) return last
            along = a
            last = p
        }
        return null
    }

    /** Meters to the nearest of the next turn and the forks that lie ahead of [at] heading [headingDeg]; NaN with none. */
    fun aheadM(at: com.lampp.nmaxconnect.feature.map.core.model.LatLng, headingDeg: Double): Double {
        var best = Double.NaN
        point?.let { best = at.distanceTo(it) }
        for (f in forks) {
            val d = at.distanceTo(f)
            if (d < 1.0 || abs(((bearing(at, f) - headingDeg + 540.0) % 360.0) - 180.0) > AHEAD_DEG) continue
            if (best.isNaN() || d < best) best = d
        }
        return best
    }

    private fun bearing(a: com.lampp.nmaxconnect.feature.map.core.model.LatLng, b: com.lampp.nmaxconnect.feature.map.core.model.LatLng): Double {
        val dy = b.lat - a.lat
        val dx = (b.lng - a.lng) * cos(Math.toRadians((a.lat + b.lat) / 2))
        return (Math.toDegrees(kotlin.math.atan2(dx, dy)) + 360.0) % 360.0
    }

    fun update(route: com.lampp.nmaxconnect.feature.map.core.model.Route?, stepIndex: Int) {
        if (route === this.route && stepIndex == step) return
        this.route = route
        step = stepIndex
        point = pointFor(route, stepIndex)
    }

    /** The point a drive on [route] at [stepIndex] frames, null with none; the car reads it too. */
    fun pointFor(route: com.lampp.nmaxconnect.feature.map.core.model.Route?, stepIndex: Int): com.lampp.nmaxconnect.feature.map.core.model.LatLng? = route?.let { r ->
        var i = stepIndex
        while (i < r.maneuvers.size && quiet(r.maneuvers[i])) i++
        r.maneuvers.getOrNull(i)?.location
    }

    /** A continue or straight step the voice says nothing for: the same test as NavEngine's. */
    private fun quiet(m: com.lampp.nmaxconnect.feature.map.core.model.Maneuver): Boolean =
        (m.type == com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.CONTINUE || m.type == com.lampp.nmaxconnect.feature.map.core.model.ManeuverType.STRAIGHT) &&
            !com.lampp.nmaxconnect.feature.map.core.model.continueHasGenuineFork(m.lanes)
}

/**
 * The measured edges of the drive chrome the camera keeps the arrow clear of, written in the layout
 * callbacks of the composables that draw them and read by the drive ticker. Window px, 0 = not
 * measured. Values stay when the element hides (the step list, a pan), so the arrow does not move
 * each time it does. File-level like the other nav edges in MapScreen.kt: that function has no room
 * for another remember.
 */
internal object NavChromeEdges {
    /** The turn card's bottom edge, its "Then" tab and lanes included. */
    @JvmField var bannerBottomPx = 0

    @JvmField var speedTopPx = 0

    @JvmField var speedRightPx = 0

    /** The road-name pill's height at full text size: the tallest measured at the current density
     *  and font scale (the text shrinks to 80 percent for a long name). */
    @JvmField var pillHeightPx = 0
    private var pillKey = Float.NaN

    fun pill(heightPx: Int, densityKey: Float) {
        if (densityKey != pillKey) {
            pillKey = densityKey
            pillHeightPx = heightPx
        } else if (heightPx > pillHeightPx) {
            pillHeightPx = heightPx
        }
    }
}

/**
 * The drive ticker's side of [NavFraming]: holds the frame in use and adopts a new one only when
 * the inputs have moved by a dp or more and then held still for [NavFraming.SETTLE_MS]. The first
 * frame is adopted at once. Called every following frame; no allocation.
 */
internal class NavFramer {
    var pad = NavFraming.DEFAULT_PAD
        private set
    var zoomOffset = 0.0
        private set

    // [map height dp, density x 100, default density x 100, top dp, bottom dp, below-puck dp, north-up x 100]
    private val cur = FloatArray(7)
    private val seen = FloatArray(7) { Float.NaN }
    private val adopted = FloatArray(7) { Float.NaN }
    private var seenAtMs = 0L
    private var adoptedOnce = false

    /** Returns true when the frame changed. */
    fun update(
        nowMs: Long,
        mapHeightPx: Int,
        density: Float,
        defaultDensity: Float,
        topPx: Float,
        bottomPx: Float,
        belowPuckPx: Float,
        northUp: Boolean = false,
    ): Boolean {
        if (density <= 0f) return false
        cur[0] = mapHeightPx / density
        cur[1] = density * 100f
        cur[2] = defaultDensity * 100f
        cur[3] = topPx / density
        cur[4] = bottomPx / density
        cur[5] = belowPuckPx / density
        cur[6] = if (northUp) 100f else 0f
        if (differs(cur, seen)) {
            cur.copyInto(seen)
            seenAtMs = nowMs
        }
        if (!differs(seen, adopted)) return false
        if (adoptedOnce && nowMs - seenAtMs < NavFraming.SETTLE_MS) return false
        val f = NavFraming.frame(
            mapHeightPx.toDouble(), density.toDouble(), defaultDensity.toDouble(),
            topPx.toDouble(), bottomPx.toDouble(), belowPuckPx.toDouble(), northUp,
        )
        seen.copyInto(adopted)
        adoptedOnce = true
        val changed = abs(f.pad - pad) > 1e-6 || abs(f.zoomOffset - zoomOffset) > 1e-6
        pad = f.pad
        zoomOffset = f.zoomOffset
        return changed
    }

    /** Reads the measured chrome and calls [update]. In landscape (the chrome is a left column) and
     *  in picture-in-picture nothing covers the arrow's column. */
    fun track(nowMs: Long, context: android.content.Context, mapWidthPx: Int, mapHeightPx: Int, barTopPx: Float, northUp: Boolean = false): Boolean {
        val dm = context.resources.displayMetrics
        val d = dm.density
        val defaultD = android.util.DisplayMetrics.DENSITY_DEVICE_STABLE / 160f
        val clear = mapWidthPx > mapHeightPx
        val pillH = NavChromeEdges.pillHeightPx.toDouble()
        val bottom = if (clear) 0.0 else NavFraming.bottomEdge(
            mapWidthPx.toDouble(), d.toDouble(), barTopPx.toDouble(),
            pillAboveBar = false,
            pillHeightPx = pillH,
            speedTopPx = if (com.lampp.nmaxconnect.feature.map.ui.SpeedDisplay.on.value) NavChromeEdges.speedTopPx.toDouble() else 0.0,
            speedRightPx = NavChromeEdges.speedRightPx.toDouble(),
            arrowHalfPx = NavFraming.ARROW_HALF_PX.toDouble(),
        )
        val below = NavFraming.belowPuck(true, pillH)
        val top = if (clear) 0 else NavChromeEdges.bannerBottomPx
        // North-up the arrow centers between the card and the bar itself: the pill and the speed
        // box sit under a low arrow, and the middle is clear of both.
        val edge = if (northUp && !clear && barTopPx > 0f) barTopPx.toDouble() else bottom
        return update(nowMs, mapHeightPx, d, if (defaultD > 0f) defaultD else d, top.toFloat(), edge.toFloat(), below.toFloat(), northUp)
    }

    private fun differs(a: FloatArray, b: FloatArray): Boolean {
        for (i in a.indices) {
            val x = a[i]
            val y = b[i]
            if (x.isNaN() != y.isNaN()) return true
            if (!x.isNaN() && abs(x - y) >= 1f) return true
        }
        return false
    }
}
