package com.lampp.nmaxconnect.core.map

import com.lampp.nmaxconnect.core.navigation.Congestion
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteColorStopsTest {
    @Test
    fun `whole route plain before the ride, hidden once ridden or rerouting`() {
        assertEquals(listOf(0.0 to null), routeColorStops(0.0, emptyList()))
        assertEquals(emptyList<Pair<Double, Congestion?>>(), routeColorStops(1.0, emptyList()))
    }

    @Test
    fun `jams behind the rider are cut at the rider, touching jams share a stop`() {
        val jams = listOf(
            DashJam(0.6, 0.8, Congestion.HEAVY),
            DashJam(0.1, 0.4, Congestion.MODERATE),
            DashJam(0.4, 0.5, Congestion.SEVERE),
            DashJam(0.0, 0.2, Congestion.HEAVY), // ridden past entirely
        )
        assertEquals(
            listOf(0.3 to Congestion.MODERATE, 0.4 to Congestion.SEVERE, 0.5 to null, 0.6 to Congestion.HEAVY, 0.8 to null),
            routeColorStops(0.3, jams),
        )
    }
}
