package com.lampp.nmaxconnect.core.trips

import com.lampp.nmaxconnect.core.trips.RelayedFixInbox.Companion.fixOf
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayedFixInboxTest {

    @Test
    fun rejectsFixesOffTheGlobeOrWithoutTime() {
        assertNull(fixOf(Double.NaN, 106.7, 1L, null, null, null))
        assertNull(fixOf(91.0, 106.7, 1L, null, null, null))
        assertNull(fixOf(10.8, 181.0, 1L, null, null, null))
        assertNull(fixOf(10.8, 106.7, 0L, null, null, null))
        val fix = fixOf(10.8, 106.7, 1L, Float.NaN, 5f, Float.NaN)
        assertNotNull(fix)
        assertNull(fix!!.accuracyMeters)
        assertEquals(5f, fix.speedMps)
    }

    @Test
    fun passesFixesOnlyWhileRecording() = runTest(UnconfinedTestDispatcher()) {
        val inbox = RelayedFixInbox()
        val fix = fixOf(10.8, 106.7, 1L, 5f, null, null)
        assertFalse(inbox.offer(fix))
        inbox.recording = true
        val got = async { inbox.fixes.first() }
        assertTrue(inbox.offer(fix))
        assertEquals(fix, got.await())
    }
}
