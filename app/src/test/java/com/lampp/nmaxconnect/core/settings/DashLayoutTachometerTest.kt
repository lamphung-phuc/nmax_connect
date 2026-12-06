package com.lampp.nmaxconnect.core.settings

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun eachStyleMovesTheArrowIntoItsOwnWindow() {
        val arc = DashLayout(tachometer = true, tachStyle = TachStyle.ARC).forDash()
        assertEquals(325f / 480, arc.puck.x, 1e-6f) // centre of x 170..480
        assertEquals(93.5f / 234, arc.puck.y, 1e-6f)
        val strip = DashLayout(tachometer = true, tachStyle = TachStyle.STRIP).forDash()
        assertEquals(0.5f, strip.puck.x, 1e-6f)
        assertEquals(80f / 234, strip.puck.y, 1e-6f)
    }

    @Test
    fun rampHasNoWindowAndKeepsTheArrow() {
        assertNull(TachStyle.RAMP.window)
        assertEquals(PUCK_CENTRE, DashLayout(tachometer = true, tachStyle = TachStyle.RAMP).forDash().puck)
    }

    @Test
    fun onlyTheStripKeepsZoomButtonsOnTheLeft() {
        val left = DashLook(zoomButtons = DashZoomButtons.LEFT)
        for (style in TachStyle.entries) {
            val worn = DashLayout(look = left, tachometer = true, tachStyle = style).forDash().look.zoomButtons
            assertEquals(if (style == TachStyle.STRIP) DashZoomButtons.LEFT else DashZoomButtons.MIDDLE, worn)
        }
    }

    @Test
    fun oldTachometerJsonDecodesToTheClassicStyle() {
        val old = """{"tachometer":true}"""
        assertEquals(TachStyle.L_BAR, json.decodeFromString<DashLayout>(old).tachStyle)
    }

    @Test
    fun puckFromDashUndoesForDash() {
        for (style in TachStyle.entries.filter { it.window != null }) {
            val raw = DashLayout(puck = DashSpot(0.3f, 0.6f), tachometer = true, tachStyle = style)
            val back = raw.puckFromDash(raw.forDash().puck)
            assertEquals(style.name, 0.3f, back.x, 1e-5f)
            assertEquals(style.name, 0.6f, back.y, 1e-5f)
        }
    }

    @Test
    fun puckFromDashKeepsTheArrowOffTheWindowEdges() {
        val back = DashLayout(tachometer = true).puckFromDash(DashSpot(0f, 1f))
        assertEquals(PUCK_EDGE, back.x, 1e-6f)
        assertEquals(1 - PUCK_EDGE, back.y, 1e-6f)
    }

    @Test
    fun puckFromDashLeavesTheSpotWithoutAGauge() {
        val spot = DashSpot(0.42f, 0.7f)
        assertEquals(spot, DashLayout().puckFromDash(spot))
    }

    @Test
    fun withGaugeOfTakesOnlyTheGauge() {
        val cards = DashPresets.STANDARD
        val gauge = DashLayout(tachometer = true, tachStyle = TachStyle.ARC, statUnits = false)
        val worn = cards.withGaugeOf(gauge)
        assertEquals(cards.copy(tachometer = true, tachStyle = TachStyle.ARC), worn)
    }
}
