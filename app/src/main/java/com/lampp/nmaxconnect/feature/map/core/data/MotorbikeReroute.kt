package com.lampp.nmaxconnect.feature.map.core.data

import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Maneuver
import com.lampp.nmaxconnect.feature.map.core.model.ManeuverType
import com.lampp.nmaxconnect.feature.map.core.model.Route
import com.lampp.nmaxconnect.feature.map.core.model.RouteLeg
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.core.nav.NavEngine
import com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection
import kotlin.math.abs

/**
 * NmaxConnect: a mid-ride motorbike reroute that sets off the way the bike points (owner, 2026-11-09: a U-turn is
 * worse than going on ahead). Google's two-wheeler route is the route, but its request takes no heading. When its
 * start disagrees with the bike, Valhalla's route (which takes the heading) is ridden to just past one of its first
 * turns, and Google's route from there is spliced on.
 */
object MotorbikeReroute {
    /** How far past Valhalla's turn Google takes over, so the turn itself is Valhalla's. */
    const val PAST_TURN_M = 40.0

    /** Valhalla turns tried as places to hand over to Google. */
    const val SPLITS = 3

    /** A route back within this of its start, [LOOP_FROM_M] to [EARLY_UTURN_M] * 2 along, went round the block. */
    const val LOOP_M = 50.0
    const val LOOP_FROM_M = 100.0

    /** A U-turn this soon on Google's route is the turn-around a heading would have avoided. */
    const val EARLY_UTURN_M = 300.0

    /** The bike's bearing within this of the early route's: it runs the way the bike points. */
    const val RIDING_DEG = 45.0

    /** [loc] on [r]'s line and heading its way: a reroute fetched a fix or two ago set off on the road the bike took. */
    fun ridingOn(r: Route, loc: LatLng, headingDeg: Double?): Boolean {
        if (r.polyline.size < 2) return false
        val cum = RouteProjection.cumulative(r.polyline)
        val (along, off) = NavEngine.projectNearAnchor(r.polyline, cum, loc, 0.0)
        if (off > NavEngine.offRouteCorridor(null)) return false
        return headingDeg == null || abs(RouteGeometry.bearingDelta(headingDeg, RouteProjection.bearingAt(r.polyline, cum, along))) <= RIDING_DEG
    }

    data class Split(val k: Int, val alongM: Double, val point: LatLng, val bearingDeg: Double)

    /** [g] sets off along [bearingDeg] with no early U-turn. A turn just ahead is not a turn-around: judged over the
     *  first stretch, not the first metre (owner 2026-11-11, Ngõ 12 Nguyễn Văn Huyên: Google's line started on the
     *  cross street 20 m ahead, 90° off, and was swapped for a loop round the block). */
    fun headsOff(g: Route, bearingDeg: Double): Boolean {
        if (g.polyline.size < 2) return false
        if (RouteGeometry.startsAgainst(g.polyline, bearingDeg)) return false
        var at = 0.0
        for (m in g.maneuvers) {
            if (at > EARLY_UTURN_M) break
            if (m.type == ManeuverType.UTURN) return false
            at += m.distanceMeters
        }
        return true
    }

    /** [r] comes back past where it started: a turn-around ridden as a loop round the block. */
    fun loopsBack(r: Route): Boolean {
        val start = r.polyline.firstOrNull() ?: return false
        var along = 0.0
        for (i in 1 until r.polyline.size) {
            along += r.polyline[i - 1].distanceTo(r.polyline[i])
            if (along > EARLY_UTURN_M * 2) return false
            if (along >= LOOP_FROM_M && r.polyline[i].distanceTo(start) < LOOP_M) return true
        }
        return false
    }

    /** Going on by [lead] instead of Google's [best] (which turns around) is worth it: no loop back, and within
     *  the same allowance the car reroute gives going on (owner 2026-11-11: 11 min going on beat Google's 8). */
    fun worthGoingOn(lead: Route, best: Route): Boolean {
        fun eta(r: Route) = r.durationInTrafficSeconds ?: r.durationSeconds
        val allowance = maxOf(RouteGeometry.FORWARD_MAX_EXTRA_S, eta(best) * RouteGeometry.FORWARD_MAX_EXTRA_SHARE)
        return !loopsBack(lead) && eta(lead) - eta(best) <= allowance
    }

    /** The route being ridden turns around within [EARLY_UTURN_M]: a reroute there must keep that U-turn
     *  (owner 2026-11-11, home at 56 Dao Tan: the heading rule swapped the planned U-turn for a route going on). */
    fun uTurnAhead(maneuvers: List<Maneuver>, stepIndex: Int, toNextM: Double): Boolean {
        var at = toNextM
        for (m in maneuvers.drop(stepIndex)) {
            if (at > EARLY_UTURN_M) return false
            if (m.type == ManeuverType.UTURN) return true
            at += m.distanceMeters
        }
        return false
    }

    /** Just past each of [v]'s first turns: where Google may take over, and the way the bike points there. */
    fun splits(v: Route): List<Split> {
        val cum = RouteProjection.cumulative(v.polyline)
        val steps = v.maneuvers
        var along = 0.0
        val out = ArrayList<Split>()
        for (k in steps.indices) {
            if (k > 0 && steps[k].type != ManeuverType.ARRIVE && out.size < SPLITS) {
                val cut = along + minOf(PAST_TURN_M, steps[k].distanceMeters / 2)
                if (cut < cum.last()) {
                    out += Split(k, cut, RouteProjection.pointAt(v.polyline, cum, cut), RouteProjection.bearingAt(v.polyline, cum, cut))
                }
            }
            along += steps[k].distanceMeters
        }
        return out
    }

    /** [v] up to [s], then [g] (Google's route from [s]): Valhalla's turn at [s] leads straight onto Google's road. */
    fun splice(v: Route, s: Split, g: Route): Route {
        val cum = RouteProjection.cumulative(v.polyline)
        val prefix = v.polyline.filterIndexed { i, _ -> cum[i] < s.alongM } + s.point
        val steps = v.maneuvers
        val turnAt = steps.take(s.k).sumOf { it.distanceMeters }
        val turn = steps[s.k]
        val share = if (turn.distanceMeters > 0) (s.alongM - turnAt) / turn.distanceMeters else 0.0
        val prefixSec = steps.take(s.k).sumOf { it.durationSeconds } + turn.durationSeconds * share
        val gFirst = g.maneuvers.firstOrNull()
        val handover = turn.copy(
            distanceMeters = (s.alongM - turnAt) + (gFirst?.distanceMeters ?: 0.0),
            durationSeconds = turn.durationSeconds * share + (gFirst?.durationSeconds ?: 0.0),
        )
        val maneuvers = steps.take(s.k) + handover + g.maneuvers.drop(1)
        val distance = s.alongM + g.distanceMeters
        val traffic = g.durationInTrafficSeconds?.plus(prefixSec)
        return g.copy(
            polyline = prefix + g.polyline,
            legs = listOf(RouteLeg(distance, prefixSec + g.durationSeconds, traffic, maneuvers)),
            distanceMeters = distance,
            durationSeconds = prefixSec + g.durationSeconds,
            durationInTrafficSeconds = traffic,
            trafficSpans = g.trafficSpans.map { it.copy(startMeters = it.startMeters + s.alongM) },
            drawPolyline = null,
            legTimes = emptyList(),
        )
    }
}
