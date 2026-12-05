package com.lampp.nmaxconnect.core.navigation

import com.lampp.nmaxconnect.core.location.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RoadUnderRiderTest {
    private fun road(name: String, offset: Double, bearing: Double?) = TileRoad("primary", false, name, offset, bearing)

    @Test
    fun `the nearest named road along the route wins, cross streets and alleys don't`() {
        // Riding north on Xuân La past a junction: the cross street is closer but runs east-west.
        val roads = listOf(
            road("Võ Chí Công", 4.0, 90.0),
            road("Xuân La", 6.0, 2.0),
            road("", 1.0, 0.0), // unnamed service lane
            road("Ngõ 41 Xuân La", 20.0, 178.0),
        )
        assertEquals("Xuân La", roadUnderRider(roads, routeBearing = 0.0)?.name)
    }

    @Test
    fun `a road drawn the other way along still counts, and no bearing falls back to the nearest`() {
        assertEquals("Đào Tấn", roadUnderRider(listOf(road("Đào Tấn", 5.0, 185.0)), routeBearing = 3.0)?.name)
        assertEquals("A", roadUnderRider(listOf(road("B", 9.0, 90.0), road("A", 2.0, 0.0)), routeBearing = null)?.name)
        assertNull(roadUnderRider(listOf(road("Ngang", 2.0, 90.0)), routeBearing = 0.0))
    }

    @Test
    fun `route bearing follows the segment under the rider`() {
        val east = GeoPoint(10.0, 106.0)
        val corner = GeoPoint(10.0, 106.001) // ~110 m east
        val north = GeoPoint(10.001, 106.001)
        val route = Route.of(listOf(east, corner, north), 220.0, 60_000, listOf(RawInstruction(0, "", "A", 220.0, 60_000)))
        assertEquals(90.0, route.bearingAt(50.0)!!, 1.0)
        assertEquals(0.0, route.bearingAt(150.0)!!, 1.0)
        assertEquals(0.0, route.bearingAt(10_000.0)!!, 1.0) // past the end: the last segment
    }
}
