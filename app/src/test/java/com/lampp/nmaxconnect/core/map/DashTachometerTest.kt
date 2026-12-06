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

    @Test
    fun redTicksStartAt9() {
        assertTrue((0..8).none { DashTachometer.isRedTick(it) })
        assertTrue(DashTachometer.isRedTick(9))
        assertTrue(DashTachometer.isRedTick(10))
    }

    @Test
    fun throttleLitBlocksFloorsToTensAndClamps() {
        assertEquals(0, DashTachStyles.litThrottle(null))
        assertEquals(0, DashTachStyles.litThrottle(-5f))
        assertEquals(0, DashTachStyles.litThrottle(0f))
        assertEquals(0, DashTachStyles.litThrottle(9.9f))
        assertEquals(1, DashTachStyles.litThrottle(10f))
        assertEquals(4, DashTachStyles.litThrottle(45f))
        assertEquals(9, DashTachStyles.litThrottle(99.9f))
        assertEquals(10, DashTachStyles.litThrottle(100f))
        assertEquals(10, DashTachStyles.litThrottle(130f))
        assertEquals(0, DashTachStyles.litThrottle(Float.NaN))
    }

    @Test
    fun throttleTickLabelsEndWithPercent() {
        assertEquals(listOf("0", "25", "50", "75", "100%"), (0..4).map { DashTachStyles.throttleTickLabel(it) })
    }

    @Test
    fun rampBarHeightRisesFrom10To56() {
        assertEquals(10f, DashTachStyles.rampBarHeight(0), 1e-4f)
        assertEquals(56f, DashTachStyles.rampBarHeight(19), 1e-4f)
        for (i in 0 until 19) {
            assertTrue(DashTachStyles.rampBarHeight(i) < DashTachStyles.rampBarHeight(i + 1))
        }
    }
}
