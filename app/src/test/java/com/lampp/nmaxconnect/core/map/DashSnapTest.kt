package com.lampp.nmaxconnect.core.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DashSnapTest {
    // area 0..100, one other card at 40..60, gap 5
    private val align = alignLines(0f, 100f, listOf(40f..60f))
    private val beside = besideLines(listOf(40f..60f), gap = 5f)

    @Test
    fun startSnapsBesideOtherCardWithGap() = assertEquals(1f, snapShift(64f, 74f, beside, reach = 3f)!!.shift, 0f)

    @Test
    fun endSnapsBeforeOtherCardWithGap() = assertEquals(-2f, snapShift(27f, 37f, beside, reach = 3f)!!.shift, 0f)

    @Test
    fun centreSnapsToAreaCentre() = assertEquals(-2f, snapShift(42f, 62f, alignLines(0f, 100f, emptyList()), reach = 3f)!!.shift, 0f)

    @Test
    fun edgesAlignWithOtherCard() = assertEquals(-1f, snapShift(41f, 81f, align, reach = 3f)!!.shift, 0f)

    @Test
    fun nearestLineWins() = assertEquals(1f, snapShift(-1f, 9f, align, reach = 3f)!!.shift, 0f)

    @Test
    fun snapReportsItsLine() = assertEquals(65f, snapShift(64f, 74f, beside, reach = 3f)!!.line, 0f)

    @Test
    fun onlyLevelCardsAreNeighbours() {
        assert(near(0f..10f, 12f..20f, reach = 3f))
        assert(!near(0f..10f, 14f..20f, reach = 3f))
    }

    @Test
    fun nothingWithinReach() = assertNull(snapShift(15f, 25f, align, reach = 3f))

    @Test
    fun growingEdgeMeetsGapBesideOtherCard() {
        // card 70..80, 20 px wide at scale 1: its left edge reaches 65 (60 + gap) after moving 5, at 10 px per scale
        val hits = growHits(70f, 80f, 20f, pinLo = false, pinHi = false, others = listOf(40f..60f), gap = 5f)
        val hit = hits.minBy { kotlin.math.abs(it.move) }
        assertEquals(Grow(5f, 10f, 65f), hit)
    }

    @Test
    fun pinnedEdgeStaysAndTheOtherGrowsTwiceAsFast() {
        val hits = growHits(70f, 80f, 20f, pinLo = false, pinHi = true, others = listOf(40f..60f), gap = 5f)
        assertEquals(listOf(Grow(30f, 20f, 40f), Grow(5f, 20f, 65f)), hits)
    }
}
