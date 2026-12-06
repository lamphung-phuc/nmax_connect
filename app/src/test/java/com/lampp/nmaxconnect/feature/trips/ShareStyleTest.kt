package com.lampp.nmaxconnect.feature.trips

import androidx.compose.ui.geometry.Size
import com.lampp.nmaxconnect.core.location.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareStyleTest {
    @Test
    fun routeFitsTheAreaNorthUpKeepingItsShape() {
        // At the equator a degree is the same both ways: a route twice as wide as tall.
        val route = listOf(GeoPoint(0.0, 0.0), GeoPoint(1.0, 2.0))
        val points = fitRoute(route, Size(200f, 200f))

        // 200 px wide, so 100 px tall, centred: (0, 150) → (200, 50); north (higher lat) is up.
        assertEquals(0f, points[0].x, 0.01f)
        assertEquals(150f, points[0].y, 0.01f)
        assertEquals(200f, points[1].x, 0.01f)
        assertEquals(50f, points[1].y, 0.01f)
    }

    @Test
    fun aStraightNorthSouthRouteStaysInsideTheArea() {
        val points = fitRoute(listOf(GeoPoint(21.00, 105.8), GeoPoint(21.05, 105.8)), Size(100f, 300f))
        assertTrue(points.all { it.x in 0f..100f && it.y in 0f..300f })
        assertEquals(50f, points[0].x, 0.01f) // no width: centred
    }
}
