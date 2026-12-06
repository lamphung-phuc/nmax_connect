package com.lampp.nmaxconnect.feature.vehicle

import org.junit.Assert.assertEquals
import org.junit.Test

class SnapScaleTest {
    @Test
    fun pullsOntoNearbyAnchorElseWholePercent() {
        assertEquals(1.5f, snapScale(1.47f), 0f)
        assertEquals(1.5f, snapScale(1.536f), 0f)
        assertEquals(1.37f, snapScale(1.3712f), 0.0001f)
        assertEquals(2.5f, snapScale(2.5f), 0f)
    }
}
