package com.lampp.nmaxconnect.core.map

import com.lampp.nmaxconnect.core.settings.DashSpot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GmapsFramingTest {
    private val highest = 1 - GmapsFraming.ARROW_BOTTOM / 234f

    /** Where Maps' arrow lands in the cut-out frame, as a fraction of it. */
    private fun arrowIn(c: WazeFraming.Crop) =
        DashSpot((c.width / 2f - c.left) / 480, (c.height - GmapsFraming.ARROW_BOTTOM - c.top) / 234f)

    @Test
    fun `arrow lands on the puck across and as high as Maps allows`() {
        for (x in listOf(0.1f, 0.3f, 0.5f, 0.7f, 0.9f)) {
            for (y in listOf(0.1f, 0.5f, 0.6f, 0.7f, 0.9f)) {
                val c = GmapsFraming.crop(480, 234, DashSpot(x, y))
                assertTrue(c.left in 0..c.width - 480 && c.top in 0..c.height - 234)
                val at = arrowIn(c)
                assertEquals(x, at.x, 0.01f)
                assertEquals(max(y, highest), at.y, 0.01f)
            }
        }
    }

    @Test
    fun `Maps' own spot needs no bigger surface`() {
        assertEquals(WazeFraming.Crop(480, 234, 0, 0), GmapsFraming.crop(480, 234, DashSpot(0.5f, highest)))
    }

    private fun max(a: Float, b: Float) = kotlin.math.max(a, b)
}
