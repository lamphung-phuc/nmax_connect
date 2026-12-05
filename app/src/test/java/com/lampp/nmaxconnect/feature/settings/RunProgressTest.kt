package com.lampp.nmaxconnect.feature.settings

import com.lampp.nmaxconnect.core.patcher.PatchState
import com.lampp.nmaxconnect.core.patcher.PatchTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunProgressTest {
    private val phases = listOf(RunPhase.DOWNLOAD, RunPhase.INSTALL)
    private val tenSeconds: (RunPhase) -> Long = { 10_000L }

    @Test
    fun prebuiltRunOnlyDownloadsAndInstalls() {
        assertEquals(phases, RunPhase.of(PatchTarget.WAZE))
        assertEquals(phases, RunPhase.of(PatchTarget.GMAPS))
        assertEquals(RunPhase.DOWNLOAD, RunPhase.current(PatchState.Downloading(PatchTarget.WAZE, 0.3f)))
        assertEquals(RunPhase.INSTALL, RunPhase.current(PatchState.Installing(PatchTarget.WAZE)))
        assertNull(RunPhase.current(PatchState.Idle))
        assertEquals(0.3f, RunPhase.fraction(PatchState.Downloading(PatchTarget.WAZE, 0.3f))!!, 0.001f)
        assertNull(RunPhase.fraction(PatchState.Downloading(PatchTarget.WAZE, 0f)))
        assertNull(RunPhase.fraction(PatchState.Installing(PatchTarget.WAZE)))
    }

    @Test
    fun reportedShareCountsTowardOverall() {
        val e = RunProgress.estimate(phases, RunPhase.DOWNLOAD, 0.5f, 5_000, tenSeconds)
        assertEquals(0.25f, e.overall, 0.001f)
        // 5 s for the first half: 5 s more, then INSTALL's 10 s.
        assertEquals(15_000L, e.leftMs)
        assertEquals(0.5f, e.fill[RunStep.DOWNLOAD]!!, 0.001f)
        assertEquals(0f, e.fill[RunStep.INSTALL]!!, 0.001f)
    }

    @Test
    fun silentPhaseFillsByTimeAndNeverReachesItsEnd() {
        val half = RunProgress.estimate(phases, RunPhase.INSTALL, null, 5_000, tenSeconds)
        assertEquals(0.75f, half.overall, 0.001f)
        assertEquals(5_000L, half.leftMs)

        val overrun = RunProgress.estimate(phases, RunPhase.INSTALL, null, 60_000, tenSeconds)
        assertTrue(overrun.overall < 1f)
        assertTrue(overrun.leftMs > 0)
    }

    @Test
    fun overallOnlyGrowsThroughARun() {
        val steps = listOf(
            RunProgress.estimate(phases, RunPhase.DOWNLOAD, 0.2f, 2_000, tenSeconds),
            RunProgress.estimate(phases, RunPhase.DOWNLOAD, 0.9f, 9_000, tenSeconds),
            RunProgress.estimate(phases, RunPhase.INSTALL, null, 0, tenSeconds),
            RunProgress.estimate(phases, RunPhase.INSTALL, null, 5_000, tenSeconds),
        ).map { it.overall }
        assertEquals(steps.sorted(), steps)
    }
}
