package com.lampp.nmaxconnect.feature.map.core.nav

import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import com.lampp.nmaxconnect.feature.map.core.model.distanceTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseHorizonTest {
    // 100 m north, then a right turn: 100 m east.
    private val corner = LatLng(10.0009, 106.0)
    private val poly = listOf(LatLng(10.0, 106.0), corner, LatLng(10.0009, 106.00091))
    private val cum = DoubleArray(poly.size).also { c ->
        for (i in 1 until poly.size) c[i] = c[i - 1] + poly[i - 1].distanceTo(poly[i])
    }

    @Test
    fun riderGoingStraight_stopsJustBeforeTheTurn() {
        val m = CourseHorizon.agreedUntilM(poly, cum, fromM = 40.0, courseDeg = 0.0)
        assertTrue("stops before the corner (${cum[1]}), was $m", m <= cum[1] && m > cum[1] - 10.0)
    }

    @Test
    fun riderAlreadyHeadingEast_isNotHeldOnTheNextLeg() {
        val m = CourseHorizon.agreedUntilM(poly, cum, fromM = cum[1] + 5.0, courseDeg = 90.0)
        assertEquals(cum.last(), m, 0.01)
    }

    @Test
    fun straightRoad_capsAtLookAhead() {
        val m = CourseHorizon.agreedUntilM(poly, cum, fromM = 0.0, courseDeg = 10.0, maxAheadM = 50.0)
        assertEquals(50.0, m, 0.01)
    }
}
