package com.lampp.nmaxconnect.core.navigation

import com.lampp.nmaxconnect.feature.map.core.data.MotorbikeReroute
import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Maneuver
import com.lampp.nmaxconnect.feature.map.core.model.ManeuverType
import com.lampp.nmaxconnect.feature.map.core.model.Route
import com.lampp.nmaxconnect.feature.map.core.model.RouteLeg
import com.lampp.nmaxconnect.feature.map.core.model.TrafficSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotorbikeRerouteTest {
    // ~111 m per 0.001° of latitude; at 21° N 0.001° of longitude is ~104 m.
    private fun step(type: ManeuverType, at: LatLng, m: Double, s: Double = m / 10) = Maneuver(type, "$type", at, m, s)

    private fun route(line: List<LatLng>, steps: List<Maneuver>, traffic: Double? = null, spans: List<TrafficSpan> = emptyList()): Route {
        val meters = steps.sumOf { it.distanceMeters }
        val seconds = steps.sumOf { it.durationSeconds }
        return Route(line, listOf(RouteLeg(meters, seconds, traffic, steps)), meters, seconds, traffic, trafficSpans = spans)
    }

    private val o = LatLng(21.0, 105.8)
    private val corner = LatLng(21.002, 105.8)
    private val east = LatLng(21.002, 105.803)

    /** North 222 m, right turn, east ~312 m. */
    private val valhalla = route(
        listOf(o, corner, east),
        listOf(step(ManeuverType.DEPART, o, 222.0), step(ManeuverType.TURN_RIGHT, corner, 312.0), step(ManeuverType.ARRIVE, east, 0.0)),
    )

    @Test
    fun `google heading the bike's way is kept, a U-turn start is not`() {
        assertTrue(MotorbikeReroute.headsOff(valhalla, 0.0))
        assertFalse(MotorbikeReroute.headsOff(valhalla, 180.0))
        val uTurn = route(listOf(o, corner), listOf(step(ManeuverType.DEPART, o, 50.0), step(ManeuverType.UTURN, o, 172.0)))
        assertFalse(MotorbikeReroute.headsOff(uTurn, 0.0))
    }

    @Test
    fun `a turn onto the cross street just ahead is not a turn-around`() {
        // Ngõ 12 Nguyễn Văn Huyên: bike heading east, Google's line turns left 20 m on, or starts on the cross street.
        val junction = LatLng(21.0, 105.8002)
        val leftTurn = route(
            listOf(o, junction, LatLng(21.003, 105.8002)),
            listOf(step(ManeuverType.DEPART, o, 20.0), step(ManeuverType.TURN_LEFT, junction, 333.0)),
        )
        assertTrue(MotorbikeReroute.headsOff(leftTurn, 90.0))
        assertTrue(MotorbikeReroute.headsOff(valhalla, 90.0))
    }

    @Test
    fun `a loop round the block is a turn-around, and going on must not cost much more`() {
        val ne = LatLng(21.001, 105.801)
        val loop = route(
            listOf(o, LatLng(21.001, 105.8), ne, LatLng(21.0, 105.801), LatLng(21.0, 105.8003), LatLng(20.998, 105.8003)),
            listOf(step(ManeuverType.DEPART, o, 650.0)),
        )
        assertTrue(MotorbikeReroute.loopsBack(loop))
        assertFalse(MotorbikeReroute.loopsBack(valhalla))
        val best = route(listOf(o, LatLng(20.997, 105.8)), listOf(step(ManeuverType.DEPART, o, 333.0, 480.0)))
        val slower = route(valhalla.polyline, listOf(step(ManeuverType.DEPART, o, 534.0, 480.0 + 181.0)))
        assertTrue(MotorbikeReroute.worthGoingOn(route(valhalla.polyline, listOf(step(ManeuverType.DEPART, o, 534.0, 600.0))), best))
        assertFalse(MotorbikeReroute.worthGoingOn(slower, best))
        assertFalse(MotorbikeReroute.worthGoingOn(loop, best))
    }

    @Test
    fun `hands over just past valhalla's turn and google carries on from there`() {
        val split = MotorbikeReroute.splits(valhalla).single()
        assertEquals(1, split.k)
        assertEquals(262.0, split.alongM, 1e-6)
        assertEquals(90.0, split.bearingDeg, 5.0)

        val tail = route(
            listOf(split.point, east),
            listOf(step(ManeuverType.DEPART, split.point, 272.0, 30.0), step(ManeuverType.ARRIVE, east, 0.0)),
            traffic = 40.0,
            spans = listOf(TrafficSpan(2, 100.0, 50.0)),
        )
        val r = MotorbikeReroute.splice(valhalla, split, tail)
        assertEquals(listOf(ManeuverType.DEPART, ManeuverType.TURN_RIGHT, ManeuverType.ARRIVE), r.maneuvers.map { it.type })
        assertEquals(40.0 + 272.0, r.maneuvers[1].distanceMeters, 1e-6)
        assertEquals(262.0 + 272.0, r.distanceMeters, 1e-6)
        assertEquals(22.2 + 31.2 * 40 / 312 + 40.0, r.durationInTrafficSeconds!!, 1e-6)
        assertEquals(362.0, r.trafficSpans.single().startMeters, 1e-6)
        assertEquals(o, r.polyline.first())
        assertEquals(east, r.polyline.last())
    }

    @Test
    fun `a U-turn just ahead on the ridden route is kept, a far one is not`() {
        val steps = listOf(step(ManeuverType.DEPART, o, 500.0), step(ManeuverType.TURN_RIGHT, o, 150.0), step(ManeuverType.UTURN, o, 300.0))
        assertTrue(MotorbikeReroute.uTurnAhead(steps, 2, 200.0))
        assertTrue(MotorbikeReroute.uTurnAhead(steps, 1, 100.0))
        assertFalse(MotorbikeReroute.uTurnAhead(steps, 1, 200.0))
        assertFalse(MotorbikeReroute.uTurnAhead(steps.take(2), 1, 10.0))
    }

    @Test
    fun `an early reroute is taken only while the bike rides its line its way`() {
        val onIt = LatLng(21.0015, 105.80003) // 167 m up the first leg, 3 m off it
        assertTrue(MotorbikeReroute.ridingOn(valhalla, onIt, 2.0))
        assertTrue(MotorbikeReroute.ridingOn(valhalla, onIt, null))
        // Turned into a side street 30 m east of the leg: inside the corridor, but heading across it.
        assertFalse(MotorbikeReroute.ridingOn(valhalla, LatLng(21.0015, 105.80029), 90.0))
        // Riding it the wrong way, and far off it.
        assertFalse(MotorbikeReroute.ridingOn(valhalla, onIt, 180.0))
        assertFalse(MotorbikeReroute.ridingOn(valhalla, LatLng(21.0015, 105.8015), 0.0))
    }
}
