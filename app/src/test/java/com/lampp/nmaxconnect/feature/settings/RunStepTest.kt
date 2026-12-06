package com.lampp.nmaxconnect.feature.settings

import com.lampp.nmaxconnect.core.patcher.PatchFailure
import com.lampp.nmaxconnect.core.patcher.PatchState
import com.lampp.nmaxconnect.core.patcher.PatchTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunStepTest {
    @Test
    fun currentStepMapsFromPatchState() {
        assertEquals(RunStep.DOWNLOAD, RunStep.current(PatchState.Downloading(PatchTarget.WAZE, 0.5f)))
        assertEquals(RunStep.INSTALL, RunStep.current(PatchState.Installing(PatchTarget.GMAPS)))
        assertNull(RunStep.current(PatchState.Idle))
        assertNull(RunStep.current(PatchState.Done(PatchTarget.WAZE)))
        assertNull(RunStep.current(PatchState.Failed(PatchTarget.WAZE, PatchFailure.UNAVAILABLE)))
    }

    @Test
    fun everyPhaseBelongsToABarSection() {
        for (target in PatchTarget.entries) {
            assertTrue(RunPhase.of(target).all { it.step in RunStep.entries })
        }
    }
}
