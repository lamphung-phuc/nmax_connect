package com.lampp.nmaxconnect.feature.map.ui.map

import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sun.misc.Unsafe

class MapLocationFilterTest {
    private fun newViewModel(): MapLocationController {
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as Unsafe
        return unsafe.allocateInstance(MapLocationController::class.java) as MapLocationController
    }

    @Test
    fun sanePosition_anchorsWhenNoPrevOrNegativeDt_andResetsStreak() {
        val vm = newViewModel()
        val here = LatLng(21.0200, 105.7870)

        val streak1 = intArrayOf(2)
        assertEquals(here, vm.sanePosition(here, prev = null, lastSpeed = 0f, dt = 1.0, outlierStreak = streak1))
        assertEquals(0, streak1[0])

        val streak2 = intArrayOf(1)
        val farPrev = LatLng(10.7769, 106.7009)
        assertEquals(here, vm.sanePosition(here, prev = farPrev, lastSpeed = 0f, dt = -1.0, outlierStreak = streak2))
        assertEquals(0, streak2[0])
    }

    @Test
    fun sanePosition_smoothsBySpeedAdaptiveLowPass() {
        val vm = newViewModel()
        val prev = LatLng(21.0000, 105.8000)
        val here = LatLng(21.0001, 105.8001) // ~15 m, well within plausible bound

        // Standstill / unknown speed: clamped to k = 0.12
        val streak = intArrayOf(1)
        val idle = vm.sanePosition(here, prev, lastSpeed = null, dt = 1.0, outlierStreak = streak)
        assertEquals(prev.lat + (here.lat - prev.lat) * 0.12, idle.lat, 1e-9)
        assertEquals(prev.lng + (here.lng - prev.lng) * 0.12, idle.lng, 1e-9)
        assertEquals(0, streak[0])

        // 5 m/s -> k = 0.5
        val mid = vm.sanePosition(here, prev, lastSpeed = 5f, dt = 1.0, outlierStreak = intArrayOf(0))
        assertEquals((prev.lat + here.lat) / 2.0, mid.lat, 1e-9)
        assertEquals((prev.lng + here.lng) / 2.0, mid.lng, 1e-9)

        // >= 10 m/s -> k = 1.0 (1:1 follow)
        val fast = vm.sanePosition(here, prev, lastSpeed = 10f, dt = 1.0, outlierStreak = intArrayOf(0))
        assertEquals(here.lat, fast.lat, 1e-9)
        assertEquals(here.lng, fast.lng, 1e-9)
    }

    @Test
    fun sanePosition_rejectsOutliersTwiceThenReanchorsOnThird() {
        val vm = newViewModel()
        val prev = LatLng(21.0000, 105.8000)
        val leap = LatLng(21.0100, 105.8000) // ~1.11 km > (0 + 12) * 1 + 35 = 47 m
        val streak = intArrayOf(0)

        assertEquals(prev, vm.sanePosition(leap, prev, lastSpeed = 0f, dt = 1.0, outlierStreak = streak))
        assertEquals(1, streak[0])

        assertEquals(prev, vm.sanePosition(leap, prev, lastSpeed = 0f, dt = 1.0, outlierStreak = streak))
        assertEquals(2, streak[0])

        // Third consecutive outlier re-anchors to the new position and clears the streak.
        assertEquals(leap, vm.sanePosition(leap, prev, lastSpeed = 0f, dt = 1.0, outlierStreak = streak))
        assertEquals(0, streak[0])
    }

    @Test
    fun sanePosition_plausibleFixClearsOutlierStreak() {
        val vm = newViewModel()
        val prev = LatLng(21.0000, 105.8000)
        val leap = LatLng(21.0100, 105.8000)
        val nearby = LatLng(21.0001, 105.8000)
        val streak = intArrayOf(0)

        assertEquals(prev, vm.sanePosition(leap, prev, lastSpeed = 0f, dt = 1.0, outlierStreak = streak))
        assertEquals(1, streak[0])

        vm.sanePosition(nearby, prev, lastSpeed = 10f, dt = 1.0, outlierStreak = streak)
        assertEquals(0, streak[0])

        // Because the streak was cleared, another single leap is rejected again.
        assertEquals(prev, vm.sanePosition(leap, prev, lastSpeed = 0f, dt = 1.0, outlierStreak = streak))
        assertEquals(1, streak[0])
    }

    @Test
    fun sanePosition_plausibilityBoundScalesWithSpeedAndDt() {
        val vm = newViewModel()
        val prev = LatLng(21.0000, 105.8000)
        // sp = 20 m/s, dt = 2 s -> plausible = (20 + 12) * 2 + 35 = 99 m
        val justInside = LatLng(21.0008, 105.8000) // ~89 m
        val justOutside = LatLng(21.0010, 105.8000) // ~111 m

        val accepted = vm.sanePosition(justInside, prev, lastSpeed = 20f, dt = 2.0, outlierStreak = intArrayOf(0))
        assertEquals(justInside.lat, accepted.lat, 1e-9)

        val streak = intArrayOf(0)
        val rejected = vm.sanePosition(justOutside, prev, lastSpeed = 20f, dt = 2.0, outlierStreak = streak)
        assertEquals(prev, rejected)
        assertEquals(1, streak[0])
    }

    @Test
    fun gateMeasuredSpeed_acceptsFirstFixAndWithinAccelBound() {
        val vm = newViewModel()
        assertEquals(15f, vm.gateMeasuredSpeed(15f, dt = 1.0))
        // dt = 1.0 -> bound = 8 * 1 + 5 = 13 m/s
        assertEquals(27f, vm.gateMeasuredSpeed(27f, dt = 1.0))
    }

    @Test
    fun gateMeasuredSpeed_rejectsSingleUpwardOrDownwardSpike() {
        val upVm = newViewModel()
        assertEquals(20f, upVm.gateMeasuredSpeed(20f, dt = 1.0))
        assertNull(upVm.gateMeasuredSpeed(35f, dt = 1.0)) // |35 - 20| = 15 > 13

        val downVm = newViewModel()
        assertEquals(30f, downVm.gateMeasuredSpeed(30f, dt = 1.0))
        assertNull(downVm.gateMeasuredSpeed(0f, dt = 1.0)) // |0 - 30| = 30 > 13
    }

    @Test
    fun gateMeasuredSpeed_selfHealsOnSecondConsecutiveOutOfBandFix() {
        val vm = newViewModel()
        assertEquals(30f, vm.gateMeasuredSpeed(30f, dt = 1.0))
        assertNull(vm.gateMeasuredSpeed(0f, dt = 1.0))
        // Second consecutive out-of-band fix is accepted and becomes the new baseline.
        assertEquals(0f, vm.gateMeasuredSpeed(0f, dt = 1.0))
        // Streak reset + baseline = 0 -> a new spike is rejected once again.
        assertNull(vm.gateMeasuredSpeed(25f, dt = 1.0))
    }

    @Test
    fun gateMeasuredSpeed_plausibleFixAfterSpikeKeepsPriorBaselineAndResetsStreak() {
        val vm = newViewModel()
        assertEquals(20f, vm.gateMeasuredSpeed(20f, dt = 1.0))
        assertNull(vm.gateMeasuredSpeed(40f, dt = 1.0)) // rejected; baseline remains 20
        assertEquals(22f, vm.gateMeasuredSpeed(22f, dt = 1.0)) // accepted; streak resets to 0
        assertNull(vm.gateMeasuredSpeed(45f, dt = 1.0)) // rejected again
    }

    @Test
    fun gateMeasuredSpeed_bypassesGateWhenDtNonPositiveOrOverThreeSeconds() {
        val vm = newViewModel()
        assertEquals(20f, vm.gateMeasuredSpeed(20f, dt = 1.0))
        assertEquals(60f, vm.gateMeasuredSpeed(60f, dt = 0.0))
        assertEquals(0f, vm.gateMeasuredSpeed(0f, dt = -0.5))
        assertEquals(50f, vm.gateMeasuredSpeed(50f, dt = 3.1))
        // dt = 3.0 is still gated: bound = 8 * 3 + 5 = 29 m/s, |20 - 50| = 30 > 29
        assertNull(vm.gateMeasuredSpeed(20f, dt = 3.0))
    }

    @Test
    fun gateMeasuredSpeed_clampsShortDtBoundAtHalfSecond() {
        val vm = newViewModel()
        assertEquals(10f, vm.gateMeasuredSpeed(10f, dt = 1.0))
        // dt = 0.1 -> coerced to 0.5 -> bound = 8 * 0.5 + 5 = 9.0 m/s
        assertEquals(18.5f, vm.gateMeasuredSpeed(18.5f, dt = 0.1))
        assertNull(vm.gateMeasuredSpeed(28.5f, dt = 0.1)) // |28.5 - 18.5| = 10 > 9
    }
}
