package com.lampp.nmaxconnect.core.trips

import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.navigation.Fix
import com.lampp.nmaxconnect.core.protocol.ccu.LocalRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripTest {
    @Test
    fun odoDistanceAndMovingTime() {
        val trip = Trip(startMs = 0)
            .withBike(LocalRecord(speedKmh = 0, odometerHectometres = 1_750), nowMs = 60_000, movedMs = 0)
            .withBike(LocalRecord(speedKmh = 41), nowMs = 120_000, movedMs = 0) // ODO not in this push: kept
            .withBike(LocalRecord(speedKmh = 30, odometerHectometres = 1_789), nowMs = 840_000, movedMs = 780_000)

        assertEquals(175.0, trip.odoStartKm!!, 1e-9)
        assertEquals(178.9, trip.odoEndKm!!, 1e-9)
        assertEquals(3.9, trip.distanceKm, 1e-9)
        assertEquals(41, trip.maxSpeedKmh)
        assertEquals(840_000, trip.durationMs)
        assertEquals(18.0, trip.avgSpeedKmh!!, 1e-9) // 3.9 km in 13 min of riding
        assertTrue(trip.isRide)
    }

    @Test
    fun gpsDistanceWithoutOdo() {
        val a = Fix(GeoPoint(21.0, 105.8), timeMs = 0)
        val b = Fix(GeoPoint(21.009, 105.8), timeMs = 120_000) // ~1 km north
        val trip = Trip(startMs = 0).withFix(null, a).withFix(a, b)

        assertNull(trip.odoKm)
        assertEquals(1.0, trip.distanceKm, 0.01)
        assertEquals(30.0, trip.avgSpeedKmh!!, 0.3) // no speed from the bike: over the whole 2 min
    }

    @Test
    fun parkedIsNotARide() {
        val trip = Trip(startMs = 0)
            .withBike(LocalRecord(speedKmh = 0, odometerHectometres = 1_750), nowMs = 30_000, movedMs = 0)
            .withBike(LocalRecord(speedKmh = 0, odometerHectometres = 1_750), nowMs = 50_000, movedMs = 0)

        assertFalse(trip.isRide)
        assertNull(trip.avgSpeedKmh)
    }
}
