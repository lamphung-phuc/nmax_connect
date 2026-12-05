package com.lampp.nmaxconnect.core.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashTachometerTest {
    @Test
    fun litRpmFloorsTo500BlocksAndClamps() {
        assertEquals(6000, DashTachometer.litRpm(6200))
        assertEquals(0, DashTachometer.litRpm(499))
        assertEquals(500, DashTachometer.litRpm(500))
        assertEquals(0, DashTachometer.litRpm(null))
        assertEquals(10000, DashTachometer.litRpm(12000))
        assertEquals(0, DashTachometer.litRpm(-5))
        assertEquals(0, DashTachometer.litRpm(0))
        assertEquals(10000, DashTachometer.litRpm(10000))
    }

    @Test
    fun redlineFrom8500() {
        assertFalse(DashTachometer.inRedline(DashTachometer.litRpm(8499) / 500))
        assertTrue(DashTachometer.inRedline(DashTachometer.litRpm(8500) / 500))
        assertTrue(DashTachometer.inRedline(DashTachometer.litRpm(10000) / 500))
    }

    @Test
    fun onlyCurrentBlockAndTwoBeforeItFade() {
        val lit = 12 // 6,000 rpm: blocks 0..11
        assertEquals(listOf(0, 0, 1, 2, 3), (7..11).map { DashTachometer.trailStep(it, lit) })
        assertEquals(listOf(2, 3), (0..1).map { DashTachometer.trailStep(it, 2) })
    }
}
