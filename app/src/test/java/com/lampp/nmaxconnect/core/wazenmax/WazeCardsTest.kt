package com.lampp.nmaxconnect.core.wazenmax

import com.lampp.nmaxconnect.core.map.AlertKind
import com.lampp.nmaxconnect.core.map.DashAlert
import com.lampp.nmaxconnect.core.map.DashCards
import com.lampp.nmaxconnect.core.map.DashLane
import com.lampp.nmaxconnect.core.navigation.BarPart
import com.lampp.nmaxconnect.core.navigation.BarPiece
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WazeCardsTest {
    private fun cards(s: WazeSnapshot) = s.toCards(DashCards(), "Then") { "$it min" }

    @Test
    fun `turn codes map to dash icons, unknown reads as straight`() {
        assertEquals(34, wazeTurnIcon(1)) // TURN_LEFT
        assertEquals(35, wazeTurnIcon(2)) // TURN_RIGHT
        assertEquals(6, wazeTurnIcon(3)) // KEEP_LEFT
        assertEquals(7, wazeTurnIcon(24)) // SLIGHT_RIGHT
        assertEquals(32, wazeTurnIcon(23)) // SHARP_LEFT
        assertEquals(36, wazeTurnIcon(20)) // U_TURN
        assertEquals(14, wazeTurnIcon(8)) // ROUNDABOUT_LEFT
        assertEquals(14, wazeTurnIcon(15)) // ROUNDABOUT_EXIT_U
        assertEquals(0, wazeTurnIcon(16)) // APPROACHING_DESTINATION
        assertEquals(8, wazeTurnIcon(5)) // CONTINUE_STRAIGHT
        assertEquals(8, wazeTurnIcon(99))
    }

    @Test
    fun `turn codes name Waze's own nav bar pictures, none for slight and sharp turns`() {
        assertEquals("big_direction_left", wazeArrowName(1))
        assertEquals("big_direction_exit_right", wazeArrowName(18)) // EXIT_RIGHT
        assertEquals("big_directions_roundabout_l", wazeArrowName(9)) // ROUNDABOUT_EXIT_LEFT
        assertEquals("big_directions_uturn", wazeArrowName(20))
        assertNull(wazeArrowName(22)) // SLIGHT_LEFT: our arrow
        assertNull(wazeArrowName(0))
    }

    @Test
    fun `navigating snapshot fills turn, trip and speed`() {
        val c = cards(
            WazeSnapshot(
                navigating = true, speedKmh = 42, turn = 2, thenTurn = 1, turnDistanceM = 120,
                nextStreet = "Nguyen Hue", etaClock = "20:49", etaMinutes = 9, remainingM = 3_500,
            ),
        )
        val turn = c.turn!!
        assertEquals(35, turn.icon)
        assertEquals("120 m", turn.distance)
        assertEquals("Nguyen Hue", turn.street)
        assertEquals(34, turn.thenIcon)
        assertEquals("9 min", c.trip!!.timeLeft)
        assertEquals("3.5 km", c.trip!!.distanceLeft)
        assertEquals("20:49", c.trip!!.arrival)
        assertEquals(42, c.speedKmh)
    }

    @Test
    fun `missing fields draw no turn or trip card`() {
        val c = cards(WazeSnapshot(navigating = true))
        assertNull(c.turn)
        assertNull(c.trip)
        assertNull(c.speedKmh)
        assertNull(cards(WazeSnapshot(turn = 2, etaMinutes = 5)).turn) // not navigating
    }

    @Test
    fun `limit sign, overspeed and a close limit change`() {
        assertNull(cards(WazeSnapshot(speedLimit = 0)).speedLimitKmh)
        val c = cards(WazeSnapshot(speedLimit = 50, overspeed = true))
        assertEquals(50, c.speedLimitKmh)
        assertTrue(c.overspeed)
        assertEquals(50, cards(WazeSnapshot(speedLimit = 50, alerts = listOf(WazeAlert(8, 200, 80)))).speedLimitKmh)
        assertEquals(80, cards(WazeSnapshot(speedLimit = 50, alerts = listOf(WazeAlert(8, 40, 80)))).speedLimitKmh)
    }

    @Test
    fun `alert rail maps codes, puts the average zone first and keeps three rows`() {
        val c = cards(
            WazeSnapshot(
                avgZone = true, avgRemainingM = 1_200, avgRecommendedKmh = 60,
                alerts = listOf(WazeAlert(2, 300), WazeAlert(75, 650), WazeAlert(8, 900, 80)),
            ),
        )
        assertEquals(
            listOf(
                DashAlert(AlertKind.AVERAGE_ZONE, "1.2 km", "60"),
                DashAlert(AlertKind.SPEED_CAMERA, "300 m"),
                DashAlert(AlertKind.TRAFFIC_LIGHT, "650 m"),
            ),
            c.alerts,
        )
        assertEquals(AlertKind.LIMIT_CHANGE, wazeAlertKind(8))
        assertEquals(AlertKind.PENALTY_CAMERA, wazeAlertKind(40))
        assertEquals(AlertKind.OTHER, wazeAlertKind(999))
    }

    @Test
    fun `lanes draw their recommended arrow, only while navigating`() {
        val lanes = listOf(WazeLane(directions = 4 or 1), WazeLane(directions = 1 or 32, recommended = 32), WazeLane(0))
        assertEquals(listOf(DashLane(1, false), DashLane(32, true)), cards(WazeSnapshot(navigating = true, lanes = lanes)).lanes)
        assertTrue(cards(WazeSnapshot(lanes = lanes)).lanes.isEmpty())
    }

    @Test
    fun `blank next street falls back to the current one`() {
        val c = cards(WazeSnapshot(navigating = true, turn = 1, currentStreet = "Le Loi"))
        assertEquals("Le Loi", c.turn!!.street)
        assertNull(c.turn!!.thenIcon)
    }

    @Test
    fun `route jams fill the trip bar while navigating, none without route traffic`() {
        val s = WazeSnapshot(
            navigating = true,
            turn = 2,
            routeM = 1000,
            riddenM = 200,
            jams = listOf(WazeJam(500, 200, 2), WazeJam(100, 50, 1), WazeJam(800, 0, 1)),
        )
        assertEquals(
            listOf(
                BarPiece(0f, 0.2f, BarPart.PASSED),
                BarPiece(0.2f, 0.5f, BarPart.CLEAR),
                BarPiece(0.5f, 0.7f, BarPart.HEAVY),
                BarPiece(0.7f, 1f, BarPart.CLEAR),
            ),
            cards(s).traffic,
        )
        assertEquals(BarPart.MODERATE, cards(s.copy(riddenM = 0)).traffic!![1].part)
        assertNull(cards(s.copy(navigating = false)).traffic)
        assertNull(cards(s.copy(routeM = null)).traffic)
    }
}
