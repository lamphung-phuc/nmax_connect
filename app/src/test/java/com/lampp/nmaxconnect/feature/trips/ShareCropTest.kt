package com.lampp.nmaxconnect.feature.trips

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class ShareCropTest {
    private val landscape = Size(4_000f, 3_000f)
    private val portraitCard = Size(800f, 1_000f) // 4:5

    @Test
    fun defaultCoversTheCardCentred() {
        // Height decides: 3,000 px tall → 1,000 px, so 2,400 px of width shown... of 4,000.
        assertRect(Rect(800f, 0f, 3_200f, 3_000f), ShareCrop().source(landscape, portraitCard))
    }

    @Test
    fun dragMovesThePictureWithTheFingerAndStopsAtItsEdge() {
        // 1 frame px = 3 picture px: a 100 px drag right shows 300 px more of the left.
        val moved = ShareCrop().transformed(Offset(100f, 0f), 1f, landscape, portraitCard)
        assertRect(Rect(500f, 0f, 2_900f, 3_000f), moved.source(landscape, portraitCard))

        val far = ShareCrop().transformed(Offset(10_000f, 10_000f), 1f, landscape, portraitCard)
        assertRect(Rect(0f, 0f, 2_400f, 3_000f), far.source(landscape, portraitCard))
    }

    @Test
    fun zoomIsKeptBetweenCoverAndMax() {
        val zoomed = ShareCrop().transformed(Offset.Zero, 2f, landscape, portraitCard)
        assertRect(Rect(1_400f, 750f, 2_600f, 2_250f), zoomed.source(landscape, portraitCard))
        assertEquals(1f, ShareCrop().transformed(Offset.Zero, 0.5f, landscape, portraitCard).zoom)
        assertEquals(ShareCrop.MAX_ZOOM, ShareCrop().transformed(Offset.Zero, 100f, landscape, portraitCard).zoom)
    }

    @Test
    fun framingSurvivesARatioChange() {
        val left = ShareCrop().transformed(Offset(10_000f, 0f), 1f, landscape, portraitCard)
        // Square card: still against the left edge.
        assertRect(Rect(0f, 0f, 3_000f, 3_000f), left.source(landscape, Size(900f, 900f)))
    }

    private fun assertRect(expected: Rect, actual: Rect) {
        listOf(expected.left to actual.left, expected.top to actual.top, expected.right to actual.right, expected.bottom to actual.bottom)
            .forEach { (e, a) -> assertEquals(e, a, 0.5f) }
    }
}
