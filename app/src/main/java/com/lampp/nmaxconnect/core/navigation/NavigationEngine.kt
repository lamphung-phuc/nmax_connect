package com.lampp.nmaxconnect.core.navigation

import com.lampp.nmaxconnect.core.location.GeoPoint
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos

/**
 * One GPS fix. [timeMs] is the fix time (monotonic or wall clock, only differences matter);
 * [accuracyMeters] is the receiver's 68 % radius.
 */
data class Fix(
    val point: GeoPoint,
    val bearing: Float? = null,
    val timeMs: Long,
    val speedMps: Float? = null,
    val accuracyMeters: Float? = null,
)

data class NavProgress(
    /** Instruction being followed now (its street is the current road). */
    val current: Maneuver,
    /** Upcoming instruction (the next turn); null only on a degenerate one-instruction route. */
    val next: Maneuver?,
    val distanceToNextMeters: Double,
    val remainingMeters: Double,
    val remainingTimeMs: Long,
    /** Distance from the route line right now. */
    val offsetMeters: Double,
    /** True once the rider has been off the route for long enough to reroute. */
    val offRoute: Boolean,
    val arrived: Boolean,
    val snapped: GeoPoint,
    /** Angle between the GPS bearing and the route's direction here, 0..180; null when slow or no bearing. */
    val headingOffDegrees: Double? = null,
    /** Direction of the route just ahead of [snapped], degrees; null at the very end of the line. */
    val roadBearing: Double? = null,
    /** The turn after [next] as the phone's banner shows it ("Then"); only set when [fromMap]. */
    val then: Maneuver? = null,
    /** Guidance taken from the phone's Navigate tab ([mapGuidance]) rather than this engine. */
    val fromMap: Boolean = false,
)

/**
 * Arrived at the rider's own pin ([toPinMeters] away), wherever the route ends: a home down an alley the route
 * stops short of. Only once the route is nearly done or the rider has left its line: across the road from home,
 * with the U-turn still ahead, the pin is within reach but the rider is not there yet.
 */
fun arrivedAtPin(toPinMeters: Double, remainingMeters: Double, offLineMeters: Double): Boolean =
    toPinMeters <= PIN_ARRIVE_METERS && (remainingMeters <= PIN_ROUTE_LEFT_METERS || offLineMeters > PIN_OFF_LINE_METERS)

private const val PIN_ARRIVE_METERS = 10.0
private const val PIN_ROUTE_LEFT_METERS = 30.0
private const val PIN_OFF_LINE_METERS = 20.0

/**
 * Follows one [Route]. Pure Kotlin: feed fixes, read progress. Off-route is either
 * - a turn away: moving, > [turnOffMeters] off the line (or the fix's accuracy, if worse) and heading
 *   > [turnAngleDegrees] away from the route for [turnFixes] fixes in a row; GPS drift along the right road keeps
 *   the road's heading, so this catches a wrong turn in ~2–3 s without false reroutes; or
 * - > [offRouteMeters] for [offRouteMs] (> ~30 m for > 3 s), for a slow or stopped bike.
 */
class NavigationEngine(
    val route: Route,
    private val offRouteMeters: Double = 30.0,
    private val offRouteMs: Long = 3_000,
    private val arriveMeters: Double = 25.0,
    private val turnOffMeters: Double = 12.0,
    private val turnAngleDegrees: Double = 50.0,
    private val turnFixes: Int = 2,
) {
    private var lastSegment = 0
    private var offSince: Long? = null
    private var awayFixes = 0

    init {
        require(route.geometry.size >= 2 && route.maneuvers.isNotEmpty()) { "Route has no geometry or instructions" }
    }

    fun update(fix: Fix): NavProgress {
        val snap = snap(fix.point)
        lastSegment = snap.segment

        offSince = if (snap.offset > offRouteMeters) offSince ?: fix.timeMs else null
        val roadBearing = roadBearing(snap)
        val headingOff = headingOff(fix, roadBearing)
        val turnMeters = maxOf(turnOffMeters, minOf(fix.accuracyMeters?.toDouble() ?: 0.0, offRouteMeters))
        awayFixes = if (snap.offset > turnMeters && (headingOff ?: 0.0) > turnAngleDegrees) awayFixes + 1 else 0
        val offRoute = awayFixes >= turnFixes || offSince?.let { fix.timeMs - it >= offRouteMs } ?: false

        val along = snap.along
        val index = route.maneuvers.indexOfLast { it.atMeters <= along + 1.0 }.coerceAtLeast(0)
        val current = route.maneuvers[index]
        val next = route.maneuvers.getOrNull(index + 1)
        val remaining = (route.geometryLength - along).coerceAtLeast(0.0)

        val leftInCurrent = ((current.atMeters + current.lengthMeters) - along).coerceAtLeast(0.0)
        val fractionLeft = if (current.lengthMeters > 0) leftInCurrent / current.lengthMeters else 0.0
        val remainingTime = (current.timeMs * fractionLeft).toLong() +
            route.maneuvers.drop(index + 1).sumOf { it.timeMs }

        return NavProgress(
            current = current,
            next = next,
            distanceToNextMeters = next?.let { (it.atMeters - along).coerceAtLeast(0.0) } ?: remaining,
            remainingMeters = remaining,
            remainingTimeMs = remainingTime,
            offsetMeters = snap.offset,
            offRoute = offRoute,
            arrived = remaining <= arriveMeters && snap.offset <= offRouteMeters,
            snapped = snap.point,
            headingOffDegrees = headingOff,
            roadBearing = roadBearing,
        )
    }

    /** The route's direction just ahead of the snapped point. */
    private fun roadBearing(snap: Snap): Double? {
        val g = route.geometry
        // Past a vertex the next leg is what counts: going straight where the route turns is a wrong turn.
        val ahead = (snap.segment + 1 until g.size).firstOrNull { haversine(snap.point, g[it]) > 3.0 } ?: return null
        return bearingDegrees(snap.point, g[ahead])
    }

    /** GPS bearing vs [roadBearing]; null when slow (bearing is noise). */
    private fun headingOff(fix: Fix, roadBearing: Double?): Double? {
        val bearing = fix.bearing?.takeIf { (fix.speedMps ?: 0f) >= MIN_HEADING_SPEED_MPS }
        if (bearing == null || roadBearing == null) return null
        val diff = abs(bearing - roadBearing) % 360
        return if (diff > 180) 360 - diff else diff
    }

    private data class Snap(val segment: Int, val along: Double, val offset: Double, val point: GeoPoint)

    /**
     * Nearest point on the line. Searches from a little behind the last match onward, so a route
     * that doubles back on itself doesn't snap to the earlier pass.
     */
    private fun snap(p: GeoPoint): Snap {
        val g = route.geometry
        var best: Snap? = null
        for (i in (lastSegment - 2).coerceAtLeast(0) until g.size - 1) {
            val (t, d) = projectOnSegment(p, g[i], g[i + 1])
            if (best == null || d < best.offset) {
                val point = GeoPoint(g[i].lat + t * (g[i + 1].lat - g[i].lat), g[i].lng + t * (g[i + 1].lng - g[i].lng))
                val along = route.cumulative[i] + t * (route.cumulative[i + 1] - route.cumulative[i])
                best = Snap(i, along, d, point)
            }
        }
        return best!!
    }

    private companion object {
        const val MIN_HEADING_SPEED_MPS = 2f // ~7 km/h
    }
}
