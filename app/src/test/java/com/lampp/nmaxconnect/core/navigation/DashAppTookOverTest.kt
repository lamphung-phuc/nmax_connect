package com.lampp.nmaxconnect.core.navigation

import com.lampp.nmaxconnect.core.map.DashTarget
import com.lampp.nmaxconnect.core.settings.DashMapSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashAppTookOverTest {
    private val idle = DashTarget(DashMapSource.WAZE, auto = true)
    private val wazeNav = DashTarget(DashMapSource.WAZE, auto = true, navigating = true)
    private val gmapsNav = DashTarget(DashMapSource.GMAPS, auto = true, navigating = true)

    @Test
    fun `first value only sets the start`() {
        assertFalse(dashAppTookOver(null, wazeNav))
    }

    @Test
    fun `an app starting under auto takes over`() {
        assertTrue(dashAppTookOver(idle, wazeNav))
        assertTrue(dashAppTookOver(idle, gmapsNav))
    }

    @Test
    fun `staying idle or handing between navigating apps does not`() {
        assertFalse(dashAppTookOver(idle, idle))
        assertFalse(dashAppTookOver(wazeNav, gmapsNav))
    }

    @Test
    fun `an explicit dash map never ends our trip`() {
        assertFalse(dashAppTookOver(DashTarget(DashMapSource.WAZE), DashTarget(DashMapSource.WAZE, navigating = true)))
    }
}
