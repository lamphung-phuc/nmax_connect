package com.lampp.nmaxconnect.core.map

import com.lampp.nmaxconnect.core.settings.DashSpot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WazeFramingTest {
    /** Where Waze's arrow lands in the cut-out frame, as a fraction of it. */
    private fun arrowIn(c: WazeFraming.Crop, w: Int, h: Int) =
        DashSpot((WazeFraming.ARROW_X * c.width - c.left) / w, (WazeFraming.ARROW_Y * c.height - c.top) / h)

    @Test
    fun `arrow lands on the puck anywhere the editor allows`() {
        for (x in listOf(0.1f, 0.3f, 0.5f, 0.77f, 0.9f)) {
            for (y in listOf(0.1f, 0.5f, 0.77f, 0.9f)) {
                val c = WazeFraming.crop(480, 234, DashSpot(x, y))
                assertTrue(c.left in 0..c.width - 480 && c.top in 0..c.height - 234)
                val at = arrowIn(c, 480, 234)
                assertEquals(x, at.x, 0.01f)
                assertEquals(y, at.y, 0.01f)
            }
        }
    }

    @Test
    fun `Waze's own spot needs no bigger surface`() {
        assertEquals(WazeFraming.Crop(480, 234, 0, 0), WazeFraming.crop(480, 234, DashSpot(0.5f, 0.77f)))
    }
}
