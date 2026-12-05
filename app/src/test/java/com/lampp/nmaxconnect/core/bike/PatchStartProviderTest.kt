package com.lampp.nmaxconnect.core.bike

import com.lampp.nmaxconnect.core.bike.PatchStartProvider.Companion.shouldStart
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PatchStartProviderTest {

    @Test
    fun startsOnlyWhenEveryRuleAllows() {
        assertTrue(shouldStart(autoConnect = true, heldOff = false, linkIdle = true, bikeConnected = true))
        assertFalse(shouldStart(autoConnect = false, heldOff = false, linkIdle = true, bikeConnected = true))
        assertFalse(shouldStart(autoConnect = true, heldOff = true, linkIdle = true, bikeConnected = true))
        assertFalse(shouldStart(autoConnect = true, heldOff = false, linkIdle = false, bikeConnected = true))
        assertFalse(shouldStart(autoConnect = true, heldOff = false, linkIdle = true, bikeConnected = false))
    }
}
