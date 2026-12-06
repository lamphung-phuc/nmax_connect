package com.lampp.nmaxconnect.core.navigation

import com.lampp.nmaxconnect.core.location.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficBarTest {
    private fun parts(bar: List<BarPiece>) = bar.map { it.part }

    @Test
    fun riddenThenClearAndJamsInOrderWithoutGaps() {
        val bar = trafficBar(
            totalM = 1_000.0,
            traveledM = 200.0,
            jams = listOf(Jam(500.0, 600.0, Congestion.HEAVY), Jam(100.0, 300.0, Congestion.MODERATE), Jam(800.0, 900.0, Congestion.LOW)),
        )
        // the moderate jam is half behind: its rest starts at the rider; LOW stays clear
        assertEquals(
            listOf(BarPart.PASSED, BarPart.MODERATE, BarPart.CLEAR, BarPart.HEAVY, BarPart.CLEAR),
            parts(bar),
        )
        assertEquals(listOf(0f, 0.2f, 0.3f, 0.5f, 0.6f), bar.map { it.from })
        assertEquals(1f, bar.last().to)
        bar.zipWithNext().forEach { (a, b) -> assertEquals(a.to, b.from) }
    }

    @Test
    fun atTheStartThereIsNoRiddenPieceAndNoTrafficIsAllClear() {
        assertEquals(listOf(BarPiece(0f, 1f, BarPart.CLEAR)), trafficBar(1_000.0, 0.0, emptyList()))
        assertTrue(trafficBar(0.0, 0.0, emptyList()).isEmpty())
    }

    @Test
    fun routeSpansBecomeJamsAlongItsLine() {
        // five evenly spaced vertices: four equal legs
        val route = Route(
            (0..4).map { GeoPoint(21.0 + it * 0.001, 105.8) },
            distanceMeters = 0.0,
            timeMs = 0,
            maneuvers = emptyList(),
            traffic = listOf(TrafficSpan(2, 3, Congestion.SEVERE)),
        )
        val bar = route.trafficBar(remainingMeters = route.geometryLength * 3 / 4)
        assertEquals(listOf(BarPart.PASSED, BarPart.CLEAR, BarPart.SEVERE, BarPart.CLEAR), parts(bar))
        assertEquals(0.25f, bar[0].to, 1e-3f)
        assertEquals(0.5f, bar[2].from, 1e-3f)
        assertEquals(0.75f, bar[2].to, 1e-3f)
    }

    @Test
    fun aRerouteKeepsWhatWasRiddenOnTheOldRoute() {
        val route = Route(
            (0..4).map { GeoPoint(21.0 + it * 0.001, 105.8) },
            distanceMeters = 0.0,
            timeMs = 0,
            maneuvers = emptyList(),
            traffic = listOf(TrafficSpan(2, 3, Congestion.SEVERE)),
        )
        val len = route.geometryLength
        // as far on old routes as this whole route, and nothing on it yet: half the trip done
        val bar = route.trafficBar(remainingMeters = len, riddenBefore = len)
        assertEquals(listOf(BarPart.PASSED, BarPart.CLEAR, BarPart.SEVERE, BarPart.CLEAR), parts(bar))
        assertEquals(0.5f, bar[0].to, 1e-3f)
        assertEquals(0.75f, bar[2].from, 1e-3f)
        assertEquals(0.875f, bar[2].to, 1e-3f)
    }
}
