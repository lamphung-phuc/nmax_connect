package com.lampp.nmaxconnect.core.settings

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class DashLayoutTachometerTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun forDashReturnsSameObjectWhenOff() {
        val layout = DashPresets.STANDARD
        assertSame(layout, layout.forDash())
    }

    @Test
    fun forDashKeepsTheRidersLayoutAndMovesArrowIntoTheMapWindow() {
        val raw = DashPresets.STANDARD.copy(
            scales = mapOf(DashItem.TURN to 1.4f, DashItem.TRIP to 0.9f),
            look = DashLook(zoomButtons = DashZoomButtons.LEFT),
            puck = PUCK_CENTRE,
            tachometer = true,
        )
        val effective = raw.forDash()

        assertEquals(raw.shown, effective.shown)
        assertEquals(raw.spots, effective.spots)
        assertEquals(raw.scales, effective.scales)
        assertEquals(219f / 480, effective.puck.x, 1e-6f) // centre of the frame -> centre of the window
        assertEquals(112.5f / 234, effective.puck.y, 1e-6f)
        assertEquals(DashZoomButtons.MIDDLE, effective.look.zoomButtons)
    }

    @Test
    fun forDashKeepsMiddleAndOffZoomButtons() {
        val middle = DashLayout(look = DashLook(zoomButtons = DashZoomButtons.MIDDLE), tachometer = true).forDash()
        val off = DashLayout(look = DashLook(zoomButtons = DashZoomButtons.OFF), tachometer = true).forDash()

        assertEquals(DashZoomButtons.MIDDLE, middle.look.zoomButtons)
        assertEquals(DashZoomButtons.OFF, off.look.zoomButtons)
    }

    @Test
    fun oldJsonWithoutTachometerFieldDecodesToFalse() {
        val old = """{"shown":["TURN","SPEED"],"spots":{"TURN":{"x":0.5,"y":0.2}},"scales":{"TURN":1.2}}"""
        val layout = json.decodeFromString<DashLayout>(old)
        assertFalse(layout.tachometer)
    }
}
