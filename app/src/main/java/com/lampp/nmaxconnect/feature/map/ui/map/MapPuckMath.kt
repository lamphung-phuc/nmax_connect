package com.lampp.nmaxconnect.feature.map.ui.map

import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point

internal fun firstSymbolLayerId(style: Style): String? =
    style.layers.firstOrNull { it is SymbolLayer }?.id

/** Fraction (0..1) of [polyline]'s length already passed: project [me] onto the
 *  nearest segment, then measure cumulative length to that projection. */
internal fun progressAlong(polyline: List<LatLng>, me: LatLng): Float {
    if (polyline.size < 2) return 0f
    val cum = DoubleArray(polyline.size)
    for (i in 1 until polyline.size) cum[i] = cum[i - 1] + polyline[i - 1].distanceTo(polyline[i])
    val total = cum.last()
    if (total <= 0.0) return 0f
    var bestD = Double.MAX_VALUE
    var bestLen = 0.0
    for (i in 1 until polyline.size) {
        val a = polyline[i - 1]
        val b = polyline[i]
        val (proj, t) = projectOnSegment(me, a, b)
        val d = me.distanceTo(proj)
        if (d < bestD) { bestD = d; bestLen = cum[i - 1] + t * a.distanceTo(b) }
    }
    return (bestLen / total).toFloat().coerceIn(0f, 1f)
}

/** Snap [me] onto the nearest point of the nav route for display — the snapped point, that
 *  segment's heading, and the meters-along of the projection — so the puck rides the road
 *  instead of wobbling with raw GPS. Only segments whose along-route range overlaps the window
 *  [[loM]‥[hiM]] are considered, so wherever the route passes near itself (a parallel return
 *  leg, switchback, cloverleaf, a doubled-back street) the global nearest-point can't yank the
 *  puck onto the wrong leg — which reads as the puck "snapping all over / going backwards",
 *  even on a normal road. Pass an infinite window (±∞) for the old global search — the graceful
 *  fallback when nothing in the window is close enough. Returns null (→ show the RAW fix) when
 *  we're not genuinely following the route, so a missed exit / off-road shows reality rather
 *  than gluing the arrow to where it "should" be: either the nearest point is farther than
 *  [maxM] (≈ one road width + GPS error), OR the device heading doesn't match the road's
 *  (you've turned off it). No GPS heading (e.g. stopped) falls back to distance only. */
internal fun snapToRouteWindowed(
    me: LatLng,
    gpsBearing: Float?,
    polyline: List<LatLng>,
    cum: DoubleArray,
    loM: Double,
    hiM: Double,
    maxM: Double = 22.0,
    rejectPastCorner: Boolean = true,
): Triple<LatLng, Float, Double>? {
    if (polyline.size < 2 || cum.size < polyline.size) return null
    var bestD = Double.MAX_VALUE
    var bestPoint: LatLng? = null
    var bestA = polyline[0]
    var bestB = polyline[1]
    var bestM = 0.0
    var bestAtCorner = false
    for (i in 1 until polyline.size) {
        if (cum[i] < loM || cum[i - 1] > hiM) continue // segment entirely outside the window
        val a = polyline[i - 1]
        val b = polyline[i]
        val (proj, t) = projectOnSegment(me, a, b)
        val d = me.distanceTo(proj)
        if (d < bestD) {
            bestD = d; bestPoint = proj; bestA = a; bestB = b
            bestM = cum[i - 1] + t * a.distanceTo(b)
            bestAtCorner = (t <= 0.0 && i > 1) || (t >= 1.0 && i < polyline.size - 1)
        }
    }
    val pt = bestPoint ?: return null
    if (bestD > maxM) return null
    // Nearest to an inner vertex and a lane or more off it: the rider went on past the corner
    // (straight on where the route turns). Pinning the arrow to the corner shows a turn they skipped.
    if (rejectPastCorner && bestAtCorner && bestD >= PUCK_LEAVE_NOW_M) return null
    val routeBearing = bearingDeg(bestA, bestB)
    // Heading gate: if the device is clearly NOT going the road's way, don't snap — let
    // the real position show (then the off-route reroute kicks in), Google-style.
    if (gpsBearing != null && angleDelta(gpsBearing, routeBearing) > 55f) return null
    return Triple(pt, routeBearing, bestM)
}

/** How far off the route line a fix may sit and still be drawn ON it: 22 m plus up to 13 m
 *  with speed (a lane offset plus fix lag on a wide road). */
internal fun puckSnapTolerance(speedMps: Double): Double = 22.0 + speedMps.coerceIn(0.0, 13.0)

/** A heading miss this far off the line frees the arrow at once: a car rounding a corner on the
 *  route stays within a lane of it, a car that drove past the turn is a lane and more off
 *  within a second (issue #745). */
internal const val PUCK_LEAVE_NOW_M = 12.0

/** Smallest absolute difference between two compass bearings (deg), 0..180. */
private fun angleDelta(a: Float, b: Float): Float = kotlin.math.abs((a - b + 540f) % 360f - 180f)

/** Exponentially ease compass bearing [cur] toward [target] taking the short way around
 *  (so 350°→10° rotates +20°, not −340°). [tau] is the smoothing time-constant (s). */
internal fun smoothBearing(cur: Float, target: Float, dt: Float, tau: Float): Float {
    val delta = ((target - cur + 540f) % 360f) - 180f // shortest signed turn, −180..180
    return ((cur + delta * (1f - kotlin.math.exp(-dt / tau))) % 360f + 360f) % 360f
}

/** Motion-model state for the nav puck (Google-style): the displayed position is a
 *  smoothed, **monotonic-forward** progress along the route that the frame ticker glides
 *  toward the latest fix, **dead-reckoned** forward at the known speed between fixes, so the
 *  puck rides forward without the per-fix teleport or the forward/backward jitter of raw
 *  "nearest point". Off-route it falls back to [raw] (honesty — see [snapToRouteWindowed]). */
internal class NavPuck {
    var engaged = false // currently following the route (snapped)
    var progressM = 0.0 // displayed meters along the route (what's drawn)
    var targetM = 0.0 // latest fix's meters along the route (where we're heading)
    var targetAtMs = 0L // elapsedRealtime() the target was set — for dead reckoning
    var speed = 0.0 // m/s — the KALMAN speed (GPS ⊕ accelerometer), see [kalman]
    val kalman = com.lampp.nmaxconnect.feature.map.core.location.SpeedKalman() // GPS-fix measurement + accel prediction

    // The puck's POSITION estimate (see AlongRouteFilter). Dead-reckons at the modeled speed each
    // frame and takes each accepted fix as a variance-weighted MEASUREMENT, so along-route GPS
    // noise is averaged down instead of driven straight into the puck — which is what writing the
    // snapped fix into `targetM` and drawing from it used to do.
    val along = com.lampp.nmaxconnect.feature.map.core.location.AlongRouteFilter()
    var smoothWin = Double.NaN // the along-route smoothing half-window ACTUALLY in use, eased —

    // see the note at its use site: tying it straight to the live
    // speed made speed noise into sideways puck movement
    var lastFixLoc: LatLng? = null // identity of the last INGESTED fix — the fix-processing block

    // runs in a recomposing scope, and kalman.update / the
    // position-filter measurement step are
    // NOT idempotent: re-running them on a mere recomposition re-injects
    // a stale speed and re-opens the blind reckoning window
    var displayBearing = Float.NaN // smoothed heading actually drawn (NaN = not yet seeded)
    var drawn: LatLng? = null // last point actually drawn — the camera follows THIS, not the raw fix
    var raw: LatLng? = null // off-route fallback position
    var rawBearing: Float? = null
    var headingMisses = 0 // consecutive misses where the fix was NEAR the route but heading

    // AWAY from it (a wrong turn): disengage after 2, not 3
    var holdReckon = false // a heading miss froze dead reckoning: the car is not on this line
    var agreedM = Double.POSITIVE_INFINITY // route meter where the line stops matching the last fix's

    // course (CourseHorizon): the puck reckons no further
    var missCount = 0 // consecutive forward-look-ahead misses (GPS spike / off-route);

    // HOLD + dead-reckon through a few, then disengage to re-acquire
    var fwdRejects = 0 // consecutive over-maxStep forward steps — a persistent one is

    // the new reality (long fix gap at speed), accept it rather than
    // deadlock targetM against a stale plausibility cap
    var speedAtAccept = 0.0 // kalman speed when the last fix was ACCEPTED — sizes the snap

    // look-ahead through an outage (the live model decays to ~0
    // exactly when the resume fix needs the window big)
    val framer = NavFramer() // where the camera puts the arrow, and the zoom's pull-back (NavFraming)
}

/** Cumulative along-route distance (m) at each polyline vertex (cum[0] = 0). */
internal fun cumLengths(poly: List<LatLng>): DoubleArray {
    val cum = DoubleArray(poly.size)
    for (i in 1 until poly.size) cum[i] = cum[i - 1] + poly[i - 1].distanceTo(poly[i])
    return cum
}

/** First vertex index at or beyond [m] along the line — the ahead-suffix starts here. */
internal fun indexAtMeters(cum: DoubleArray, m: Double): Int {
    var i = 1
    while (i < cum.size - 1 && cum[i] < m) i++
    return i
}

/** Point + heading at [meters] along the route. */
// Samples in the puck's along-route boxcar average; the half-window itself is speed-scaled at the
// call site (5-14 m). Odd so the current position is one of the samples.
internal const val PUCK_SMOOTH_SAMPLES = 7

/** Seconds the puck takes to absorb an along-route position error, spread over its own speed
 *  rather than applied as a jump. Short enough that a real correction is not visibly late, long
 *  enough that one noisy fix is not a lurch. */
internal const val PUCK_CORRECT_TIME_S = 0.6

/** Time constant for the smoothing window's WIDTH. Deliberately long: the width is meant to track
 *  the difference between town and motorway, not the difference between two consecutive fixes. */
internal const val PUCK_WIN_TAU_S = 2.5f

/** How long the puck may dead-reckon on a stale fix. 3 s (was 2): some chipsets deliver fixes
 *  2.5-3.5 s apart under canopy, and a 2 s cap made the puck glide-stall-lurch at exactly that
 *  cadence. Still bounds a dropped-signal runaway to ~100 m at highway speed. */
internal const val DEAD_RECKON_S = 3.0

internal fun pointAtMeters(poly: List<LatLng>, cum: DoubleArray, meters: Double): Pair<LatLng, Float> {
    if (poly.size < 2) return (poly.firstOrNull() ?: LatLng(0.0, 0.0)) to 0f
    val total = cum.last()
    val m = meters.coerceIn(0.0, total)
    // Binary search (cum is monotonic): this runs ~9x per ticker frame now (the puck's smoothing
    // window) - the old linear scan restarted at vertex 0 every call, O(vertices) per frame.
    val idx = java.util.Arrays.binarySearch(cum, m)
    val i = (if (idx >= 0) idx else -idx - 1).coerceIn(1, poly.size - 1)
    val a = poly[i - 1]
    val b = poly[i]
    val segLen = cum[i] - cum[i - 1]
    val t = if (segLen <= 0.0) 0.0 else ((m - cum[i - 1]) / segLen).coerceIn(0.0, 1.0)
    return LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t) to bearingDeg(a, b)
}

/** Push a single point + heading into the location source (the puck/dot reads `bearing`). */
internal fun setMeSource(style: Style, p: LatLng, bearing: Float) {
    style.getSourceAs<GeoJsonSource>(ME_SRC)?.setGeoJson(
        Feature.fromGeometry(Point.fromLngLat(p.lng, p.lat)).apply { addNumberProperty("bearing", bearing) },
    )
}

/** A 64-point geodesic circle polygon of [radiusM] meters around [center] - the accuracy halo's
 *  geometry (drawn in real meters, so it grows and shrinks with the zoom like the world does). */
internal fun accuracyCircle(center: LatLng, radiusM: Double): org.maplibre.geojson.Polygon {
    val latR = Math.toRadians(center.lat)
    val dLat = radiusM / 111_320.0
    val dLng = radiusM / (111_320.0 * Math.cos(latR)).coerceAtLeast(1.0)
    val pts = (0..64).map { i ->
        val a = 2.0 * Math.PI * i / 64
        Point.fromLngLat(center.lng + dLng * Math.sin(a), center.lat + dLat * Math.cos(a))
    }
    return org.maplibre.geojson.Polygon.fromLngLats(listOf(pts))
}

/** Compass bearing (deg, 0 = N) from [a] to [b]. */

/** The named road nearest [lat], [lng] from the loaded transportation_name tiles, within ~45 m of
 *  it - point-to-SEGMENT distance, because a mid-block address on a straight road can sit half a
 *  block from the nearest VERTEX. Null when no named road is that close (or tiles aren't loaded). */
internal fun nearestStreetName(map: MapLibreMap, lat: Double, lng: Double): String? {
    val src = map.style?.let { st ->
        basemapSrc(st)?.let {
            st.getSourceAs<org.maplibre.android.style.sources.VectorSource>(it)
        }
    } ?: return null
    val feats = runCatching { src.querySourceFeatures(arrayOf("transportation_name"), null) }.getOrNull() ?: return null
    val mLat = 111_320.0
    val mLng = 111_320.0 * kotlin.math.cos(Math.toRadians(lat))
    fun segDist2(ax: Double, ay: Double, bx: Double, by: Double): Double {
        // meters^2 from the tap to segment a-b (equirectangular-scaled)
        val px = 0.0; val py = 0.0
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 <= 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
        val cx = ax + t * dx; val cy = ay + t * dy
        return cx * cx + cy * cy
    }
    var bestName: String? = null
    var bestD2 = 45.0 * 45.0
    for (f in feats) {
        val name = f.getStringProperty("name")?.takeIf { it.isNotBlank() } ?: continue
        val lines: List<List<Point>> = when (val g = f.geometry()) {
            is org.maplibre.geojson.LineString -> listOf(g.coordinates())
            is org.maplibre.geojson.MultiLineString -> g.coordinates()
            else -> continue
        }
        for (line in lines) {
            for (i in 1 until line.size) {
                val a = line[i - 1]; val b = line[i]
                val d2 = segDist2(
                    (a.longitude() - lng) * mLng, (a.latitude() - lat) * mLat,
                    (b.longitude() - lng) * mLng, (b.latitude() - lat) * mLat,
                )
                if (d2 < bestD2) { bestD2 = d2; bestName = name }
            }
        }
    }
    return bestName
}

internal fun bearingDeg(a: LatLng, b: LatLng): Float {
    val dLng = Math.toRadians(b.lng - a.lng)
    val la = Math.toRadians(a.lat)
    val lb = Math.toRadians(b.lat)
    val y = Math.sin(dLng) * Math.cos(lb)
    val x = Math.cos(la) * Math.sin(lb) - Math.sin(la) * Math.cos(lb) * Math.cos(dLng)
    return ((Math.toDegrees(Math.atan2(y, x)) + 360.0) % 360.0).toFloat()
}

/** Closest point on segment a→b to p (equirectangular planar approx — fine over a
 *  nav-step's distances), plus the parametric position t∈[0,1] along the segment. */
private fun projectOnSegment(p: LatLng, a: LatLng, b: LatLng): Pair<LatLng, Double> {
    val k = Math.cos(Math.toRadians((a.lat + b.lat) / 2.0))
    val ax = a.lng * k; val ay = a.lat
    val bx = b.lng * k; val by = b.lat
    val px = p.lng * k; val py = p.lat
    val dx = bx - ax; val dy = by - ay
    val len2 = dx * dx + dy * dy
    val t = if (len2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
    return LatLng(ay + t * dy, (ax + t * dx) / k) to t
}

/** Identity of a chooser route fit: a change in the routes or the chrome around them re-frames. */
internal fun routeFitKey(
    route: List<LatLng>,
    alternates: List<Pair<Int, List<LatLng>>>,
    bottomInsetPx: Int,
    leftInsetPx: Int,
    topInsetPx: Int,
): Int = (route.hashCode() * 31 + alternates.hashCode()) * 31 + bottomInsetPx * 7 + leftInsetPx * 13 + topInsetPx

/** Bounds-fit padding in px: sides, top and bottom, each already including the UI inset. */
internal class FitPadding(val side: Int, val top: Int, val bottom: Int)

/**
 * Padding for a bounds fit that always leaves the map somewhere to draw. The route, transit
 * and cluster fits used a FIXED margin (140 or 160 px) on every side plus the card/sheet
 * insets. In raw pixels that margin is a quarter of a 240 px wide screen per side, so on a
 * 240x320 phone (issue #400) the two side margins alone exceeded the viewport, MapLibre
 * got a negative fit area and never zoomed out, and the route showed as a slice at whatever
 * zoom it settled on. Now the margin is capped at a sixth of the strip that is actually
 * visible between the top card and the bottom sheet, and when those two together leave
 * less than a fifth of the map the insets themselves are trimmed so at least that much
 * of the route is framed instead of nothing.
 */
internal fun fitPadding(map: MapLibreMap, topInsetPx: Int, bottomInsetPx: Int, wanted: Int): FitPadding {
    val w = map.width.toInt().coerceAtLeast(1)
    val h = map.height.toInt().coerceAtLeast(1)
    var top = topInsetPx.coerceAtLeast(0)
    var bottom = bottomInsetPx.coerceAtLeast(0)
    val minStrip = h / 5
    val strip = h - top - bottom
    if (strip < minStrip) {
        // Shrink both insets in proportion so the visible strip is a fifth of the map.
        val excess = minStrip - strip
        val total = (top + bottom).coerceAtLeast(1)
        top -= excess * top / total
        bottom -= excess * bottom / total
        if (h - top - bottom < minStrip) bottom = (h - top - minStrip).coerceAtLeast(0)
    }
    val visibleH = (h - top - bottom).coerceAtLeast(1)
    val side = minOf(wanted, w / 6, visibleH / 6).coerceAtLeast(4)
    return FitPadding(side, top + side, bottom + side)
}
