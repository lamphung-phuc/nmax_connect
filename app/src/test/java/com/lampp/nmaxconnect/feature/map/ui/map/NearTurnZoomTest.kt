package com.lampp.nmaxconnect.feature.map.ui.map

import com.lampp.nmaxconnect.feature.map.core.model.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NearTurnZoomTest {
    @Test
    fun `the camera comes in near a turn whatever the speed`() {
        val fast = 16.0 // the speed's zoom at about 85 km/h
        assertEquals(fast, NavFraming.nearTurn(fast, Double.NaN, 24.0), 1e-9)
        // 85 km/h: the zoom starts coming in 8 s (192 m) out, fully in at 60 m.
        assertEquals(fast, NavFraming.nearTurn(fast, 250.0, 24.0), 1e-9)
        assertEquals((fast + NavFraming.NEAR_TURN_ZOOM) / 2, NavFraming.nearTurn(fast, 126.0, 24.0), 1e-9)
        assertEquals(NavFraming.NEAR_TURN_ZOOM, NavFraming.nearTurn(fast, 40.0, 24.0), 1e-9)
        // Never farther out than the zoom it is given.
        assertEquals(19.5, NavFraming.nearTurn(19.5, 40.0, 0.0), 1e-9)
    }

    @Test
    fun `an alternate forks where it leaves the route's line`() {
        // The route runs north; the alternate follows it 222 m, then heads east.
        val line = listOf(LatLng(21.0, 105.8), LatLng(21.004, 105.8))
        val alt =
            listOf(LatLng(21.0, 105.8), LatLng(21.001, 105.8), LatLng(21.002, 105.8), LatLng(21.002, 105.801), LatLng(21.002, 105.803))
        assertEquals(LatLng(21.002, 105.8), NavTurnTarget.forkOf(line, alt))
        assertNull(NavTurnTarget.forkOf(line, alt.take(3)))
    }
}
