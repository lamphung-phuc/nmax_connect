package com.lampp.nmaxconnect.core.navigation

import com.lampp.nmaxconnect.feature.map.core.model.ManeuverType
import com.lampp.nmaxconnect.feature.map.core.nav.NavSession

/**
 * [own] (our snap of the fix onto [route], for the puck and the line) with the guidance the phone's Navigate tab shows:
 * its step, distance to it, remaining distance and traffic-calibrated time, off-route and arrival, and its "Then".
 * [route] is [map]'s route through [toBikeRoute], so their maneuvers match by index; null when [map] has moved to
 * another route (the dash takes that one up at the next fix).
 */
fun mapGuidance(own: NavProgress, route: Route, map: NavSession.State, speedMps: Float?): NavProgress? {
    val mapRoute = map.route?.takeIf {
        map.navigating && it.maneuvers.size == route.maneuvers.size && it.polyline.size == route.geometry.size
    } ?: return null
    val steps = mapRoute.maneuvers
    val i = map.nav.stepIndex.coerceIn(0, steps.lastIndex)
    // The banner's "Then" (NavTurnBanner): a roundabout's own exit step is skipped, the step after shows when its leg is
    // short and the turn is within the approach gate.
    val skipExit = steps[i].type == ManeuverType.ROUNDABOUT && steps.getOrNull(i + 1)?.type == ManeuverType.EXIT_ROUNDABOUT
    val thenIdx = i + if (skipExit) 2 else 1
    val leg = steps[i].distanceMeters + if (skipExit) steps[i + 1].distanceMeters else 0.0
    val gate = maxOf(THEN_GATE_M, (speedMps ?: 0f) * THEN_GATE_S)
    val then = route.maneuvers.getOrNull(thenIdx)?.takeIf { leg <= THEN_LEG_M && map.nav.distanceToNextManeuver <= gate }
    return own.copy(
        current = route.maneuvers[(i - 1).coerceAtLeast(0)],
        next = route.maneuvers[i],
        distanceToNextMeters = map.nav.distanceToNextManeuver,
        remainingMeters = map.remainingDistance,
        remainingTimeMs = (map.remainingDuration * MS_PER_S).toLong(),
        offRoute = map.nav.offRoute,
        arrived = map.arrived || map.nav.arrived,
        then = then,
        fromMap = true,
    )
}

private const val THEN_LEG_M = 500.0 // NavOverlays.COMPOUND_M
private const val THEN_GATE_M = 800.0 // MapScreen's laneShowM floor
private const val THEN_GATE_S = 30.0
private const val MS_PER_S = 1000
