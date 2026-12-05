package com.lampp.nmaxconnect.core.navigation

import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.Route
import com.lampp.nmaxconnect.feature.map.core.model.RouteLeg
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import com.lampp.nmaxconnect.feature.map.core.nav.NavSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NavAlternatesTest {
    private fun route(vararg line: LatLng, seconds: Double): Route {
        val meters = line.toList().zipWithNext { a, b -> a.distanceTo(b) }.sum()
        return Route(line.toList(), listOf(RouteLeg(meters, seconds, null, emptyList())), meters, seconds, null)
    }

    // ~111 m per 0.001° of latitude; at 21° N 0.001° of longitude is ~104 m.
    private val o = LatLng(21.0, 105.8)
    private val fork = LatLng(21.002, 105.8)

    /** North to the fork, then east: 600 s. */
    private val east = NavSession.Alternate(route(o, fork, LatLng(21.002, 105.804), seconds = 600.0), 0.0)

    @Test
    fun `an alternate under the rider is re-timed against the route's time left`() {
        val half = LatLng(21.001, 105.8) // ~1/3 along east's ~638 m
        val kept = NavSession.trackAlternates(listOf(east), half, leftS = 300.0).single()
        assertSame(east.route, kept.route)
        val share = 1 - half.distanceTo(o) / east.cum.last()
        assertEquals(600.0 * share - 300.0, kept.deltaSeconds, 1.0)
    }

    @Test
    fun `an alternate the rider left behind is dropped`() {
        val west = LatLng(21.003, 105.797) // ~330 m off it
        assertTrue(NavSession.trackAlternates(listOf(east), west, leftS = 300.0).isEmpty())
    }

    // The route goes straight north; the parallel alternate steps ~52 m east just past the fork
    // and runs beside it, inside the 120 m keep distance the whole way.
    private val north = route(o, fork, LatLng(21.006, 105.8), seconds = 600.0)
    private val parallel = route(o, fork, LatLng(21.0025, 105.8005), LatLng(21.006, 105.8005), seconds = 620.0)
    private fun parallelAlt(): NavSession.Alternate {
        val routeCum = com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.cumulative(north.polyline)
        val cum = com.lampp.nmaxconnect.feature.map.core.nav.RouteProjection.cumulative(parallel.polyline)
        return NavSession.Alternate(parallel, 20.0, cum, NavSession.forkAlong(north, routeCum, parallel, cum))
    }

    @Test
    fun `the fork is found near the split, not at the route's next far vertex`() {
        val forkM = parallelAlt().forkM
        assertTrue("forkM $forkM", forkM in 222.0..300.0) // split at ~222 m; the route's next vertex is ~667 m
    }

    @Test
    fun `a parallel alternate is kept before its fork and dropped once it is behind`() {
        val alt = parallelAlt()
        assertEquals(1, NavSession.trackAlternates(listOf(alt), LatLng(21.0015, 105.8), leftS = 500.0, traveledM = 167.0).size)
        assertTrue(NavSession.trackAlternates(listOf(alt), LatLng(21.004, 105.8), leftS = 300.0, traveledM = 445.0).isEmpty())
    }

    @Test
    fun `a rider on the alternate past the fork keeps it, so riding onto it can still take it`() {
        val alt = parallelAlt()
        assertEquals(1, NavSession.trackAlternates(listOf(alt), LatLng(21.004, 105.8005), leftS = 300.0, traveledM = 445.0).size)
    }

    @Test
    fun `riding an alternate the way it goes takes it, against it does not`() {
        val onEast = LatLng(21.002, 105.802)
        assertSame(east, NavSession.alternateUnder(listOf(east), onEast, bearingDeg = 90.0))
        assertNull(NavSession.alternateUnder(listOf(east), onEast, bearingDeg = 270.0))
        assertNull(NavSession.alternateUnder(listOf(east), LatLng(21.0025, 105.802), bearingDeg = 90.0)) // ~55 m off it
    }
}
