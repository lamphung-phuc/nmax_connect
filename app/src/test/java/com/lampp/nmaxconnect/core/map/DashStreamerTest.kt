package com.lampp.nmaxconnect.core.map

import org.junit.Assert.assertEquals
import org.junit.Test

class DashStreamerTest {
    @Test
    fun `zoom follows speed stops and interpolates between them`() {
        assertEquals(17.0, DashStreamer.zoomForSpeed(0f), 1e-9)
        assertEquals(15.5, DashStreamer.zoomForSpeed(30 / 3.6f), 1e-3)
        assertEquals(15.25, DashStreamer.zoomForSpeed(40 / 3.6f), 1e-3)
        assertEquals(15.0, DashStreamer.zoomForSpeed(60 / 3.6f), 1e-9) // stays on the z15 tiles
        assertEquals(15.0, DashStreamer.zoomForSpeed(100 / 3.6f), 1e-9)
    }

    @Test
    fun `zoom closes in on a near turn`() {
        assertEquals(15.0, DashStreamer.zoomForTurn(800.0), 1e-9)
        assertEquals(15.75, DashStreamer.zoomForTurn(200.0), 1e-9)
        assertEquals(16.5, DashStreamer.zoomForTurn(30.0), 1e-9)
    }
}
