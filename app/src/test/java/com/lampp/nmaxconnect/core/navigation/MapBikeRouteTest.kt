package com.lampp.nmaxconnect.core.navigation

import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Maneuver as MapManeuver
import com.lampp.nmaxconnect.feature.map.core.model.ManeuverType
import com.lampp.nmaxconnect.feature.map.core.model.Route as MapRoute
import com.lampp.nmaxconnect.feature.map.core.model.RouteLeg
import com.lampp.nmaxconnect.feature.map.core.model.TrafficSpan as MapTrafficSpan
import com.lampp.nmaxconnect.feature.map.core.nav.NavSession
import com.lampp.nmaxconnect.feature.map.core.nav.NavState as MapNavState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapBikeRouteTest {
    private fun step(type: ManeuverType, lat: Double, road: String? = null) =
        MapManeuver(type, "$type", LatLng(lat, 105.0), distanceMeters = 100.0, durationSeconds = 10.0, road = road)

    private fun route(vararg steps: MapManeuver) = MapRoute(
        polyline = listOf(LatLng(21.0, 105.0), LatLng(21.001, 105.0), LatLng(21.002, 105.0)),
        legs = listOf(RouteLeg(200.0, 20.0, null, steps.toList())),
        distanceMeters = 200.0,
        durationSeconds = 20.0,
        durationInTrafficSeconds = null,
    )

    @Test
    fun `signs match the dash icons and place each turn along the line`() {
        val turn = step(ManeuverType.TURN_LEFT, 21.001, "QL5")
        val r = route(step(ManeuverType.DEPART, 21.0), turn, step(ManeuverType.ARRIVE, 21.002)).toBikeRoute()
        assertEquals(listOf(Maneuver.SIGN_CONTINUE, -2, Maneuver.SIGN_FINISH), r.maneuvers.map { it.sign })
        assertEquals("QL5", r.maneuvers[1].street)
        assertTrue(r.maneuvers[1].atMeters > 0)
        assertEquals(20_000L, r.timeMs)
    }

    @Test
    fun `an arrival at a stop does not end the trip`() {
        val r = route(step(ManeuverType.ARRIVE, 21.001), step(ManeuverType.ARRIVE, 21.002)).toBikeRoute()
        assertEquals(listOf(Maneuver.SIGN_CONTINUE, Maneuver.SIGN_FINISH), r.maneuvers.map { it.sign })
    }

    @Test
    fun `untimed Google steps share the trip time so the dash ETA is not now`() {
        val untimed = { s: MapManeuver -> s.copy(durationSeconds = 0.0) }
        val r = route(untimed(step(ManeuverType.DEPART, 21.0)), untimed(step(ManeuverType.ARRIVE, 21.002))).toBikeRoute()
        assertEquals(listOf(10_000L, 10_000L), r.maneuvers.map { it.timeMs })
    }

    private fun jammed(vararg spans: MapTrafficSpan) =
        route(step(ManeuverType.ARRIVE, 21.002)).copy(trafficSpans = spans.toList()).toBikeRoute()

    @Test
    fun `the dash gets the map's traffic on the same stretch of line`() {
        val r = jammed(MapTrafficSpan(1, 0.0, 90.0), MapTrafficSpan(2, 120.0, 80.0), MapTrafficSpan(3, 120.0, 80.0))
        assertEquals(
            listOf(TrafficSpan(0, 1, Congestion.MODERATE), TrafficSpan(1, 2, Congestion.HEAVY), TrafficSpan(1, 2, Congestion.SEVERE)),
            r.traffic,
        )
    }

    private fun at(r: Route, snapped: GeoPoint, remaining: Double) = NavProgress(
        r.maneuvers.first(), null, 0.0, remaining, 0, 0.0, offRoute = false, arrived = false, snapped = snapped,
    )

    @Test
    fun `the dash shows the Navigate tab's step, figures and Then`() {
        val map = route(
            step(ManeuverType.DEPART, 21.0, "Duy Tân"),
            step(ManeuverType.TURN_LEFT, 21.001, "Đào Tấn"),
            step(ManeuverType.ARRIVE, 21.002),
        )
        val r = map.toBikeRoute()
        val nav = MapNavState(stepIndex = 1, distanceToNextManeuver = 120.0)
        val state = NavSession.State(navigating = true, route = map, nav = nav, remainingDistance = 150.0, remainingDuration = 30.0)
        val p = mapGuidance(at(r, r.geometry.first(), 999.0), r, state, speedMps = 5f)!!
        assertEquals("Đào Tấn", p.next?.street)
        assertEquals(120.0, p.distanceToNextMeters, 0.0)
        assertEquals(150.0, p.remainingMeters, 0.0)
        assertEquals(30_000L, p.remainingTimeMs)
        assertEquals(r.maneuvers[2], p.then) // the turn's 100 m leg is short: Then = the arrival

        val far = state.copy(nav = nav.copy(distanceToNextManeuver = 900.0))
        assertNull(mapGuidance(at(r, r.geometry.first(), 999.0), r, far, 5f)!!.then)
        assertNull(mapGuidance(at(r, r.geometry.first(), 999.0), r, state.copy(navigating = false), 5f))
    }
}
