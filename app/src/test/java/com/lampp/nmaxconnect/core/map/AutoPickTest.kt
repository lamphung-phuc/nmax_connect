package com.lampp.nmaxconnect.core.map

import com.lampp.nmaxconnect.core.settings.DashMapSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoPickTest {
    @Test
    fun `maps starts while waze shows idle picks gmaps navigating`() {
        val start = AutoPick(DashMapSource.WAZE, waze = false, gmaps = false)
        val next = start.next(waze = false, gmaps = true)
        assertEquals(DashMapSource.GMAPS, next.app)
        assertTrue(next.navigating)
        assertFalse(next.otherNavigating)
    }

    @Test
    fun `waze starts while maps navigates picks waze as latest starter wins`() {
        val start = AutoPick(DashMapSource.GMAPS, waze = false, gmaps = true)
        val next = start.next(waze = true, gmaps = true)
        assertEquals(DashMapSource.WAZE, next.app)
        assertTrue(next.navigating)
        assertTrue(next.otherNavigating)
    }

    @Test
    fun `maps starts while waze navigates picks gmaps with otherNavigating true`() {
        val start = AutoPick(DashMapSource.WAZE, waze = true, gmaps = false)
        val next = start.next(waze = true, gmaps = true)
        assertEquals(DashMapSource.GMAPS, next.app)
        assertTrue(next.navigating)
        assertTrue(next.otherNavigating)
    }

    @Test
    fun `background app stops clears otherNavigating while keeping app on dash`() {
        val startWaze = AutoPick(DashMapSource.WAZE, waze = true, gmaps = true)
        val nextWaze = startWaze.next(waze = true, gmaps = false)
        assertEquals(DashMapSource.WAZE, nextWaze.app)
        assertTrue(nextWaze.navigating)
        assertFalse(nextWaze.otherNavigating)

        val startGmaps = AutoPick(DashMapSource.GMAPS, waze = true, gmaps = true)
        val nextGmaps = startGmaps.next(waze = false, gmaps = true)
        assertEquals(DashMapSource.GMAPS, nextGmaps.app)
        assertTrue(nextGmaps.navigating)
        assertFalse(nextGmaps.otherNavigating)
    }

    @Test
    fun `app on dash stops while other still navigates switches to the other`() {
        val startWaze = AutoPick(DashMapSource.WAZE, waze = true, gmaps = true)
        val nextWaze = startWaze.next(waze = false, gmaps = true)
        assertEquals(DashMapSource.GMAPS, nextWaze.app)
        assertTrue(nextWaze.navigating)
        assertFalse(nextWaze.otherNavigating)

        val startGmaps = AutoPick(DashMapSource.GMAPS, waze = true, gmaps = true)
        val nextGmaps = startGmaps.next(waze = true, gmaps = false)
        assertEquals(DashMapSource.WAZE, nextGmaps.app)
        assertTrue(nextGmaps.navigating)
        assertFalse(nextGmaps.otherNavigating)
    }

    @Test
    fun `both stop keeps app with navigating false`() {
        val start = AutoPick(DashMapSource.GMAPS, waze = false, gmaps = true)
        val next = start.next(waze = false, gmaps = false)
        assertEquals(DashMapSource.GMAPS, next.app)
        assertFalse(next.navigating)
        assertFalse(next.otherNavigating)
    }

    @Test
    fun `both start in one step keeps app on dash`() {
        val start = AutoPick(DashMapSource.WAZE, waze = false, gmaps = false)
        val next = start.next(waze = true, gmaps = true)
        assertEquals(DashMapSource.WAZE, next.app)
        assertTrue(next.navigating)
        assertTrue(next.otherNavigating)
    }

    @Test
    fun `nothing navigating keeps app on dash`() {
        val start = AutoPick(DashMapSource.WAZE, waze = false, gmaps = false)
        val next = start.next(waze = false, gmaps = false)
        assertEquals(DashMapSource.WAZE, next.app)
        assertFalse(next.navigating)
        assertFalse(next.otherNavigating)
    }
}
