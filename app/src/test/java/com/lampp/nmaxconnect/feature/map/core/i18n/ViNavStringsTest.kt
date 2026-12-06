package com.lampp.nmaxconnect.feature.map.core.i18n

import com.lampp.nmaxconnect.feature.map.core.model.LaneSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ViNavStringsTest {
    private val vi = ViNavStrings

    @Test
    fun registryPicksVietnamese() {
        assertSame(ViNavStrings, NavStringsRegistry.forLanguage("vi"))
    }

    @Test
    fun turnsKeepTheRoadNameAsGiven() {
        assertEquals("Rẽ trái vào Đào Tấn", vi.phrase("turn", "left", "Đào Tấn", null, null, null))
        assertEquals("Đi thẳng", vi.phrase("turn", "straight", null, null, null, null))
        assertEquals("Quay đầu xe", vi.phrase("uturn", null, null, null, null, null))
        assertEquals("Tại vòng xuyến, đi theo lối ra thứ hai vào Phố Huế", vi.phrase("roundabout", "right", "Phố Huế", null, null, 2))
    }

    @Test
    fun distanceFrameAndDecimalComma() {
        assertEquals("200 mét", vi.spokenDistance(203.0, imperial = false))
        assertEquals("1,5 ki-lô-mét", vi.spokenDistance(1_500.0, imperial = false))
        assertEquals("Sau 200 mét, rẽ phải", vi.inThen("200 mét", "Rẽ phải"))
    }

    @Test
    fun repeatDropsTheSignDestination() {
        val exit = vi.phrase("off ramp", "right", null, "Hà Đông: Ba La", "3", null)
        assertEquals("Đi theo lối ra 3 hướng về Hà Đông: Ba La", exit)
        assertEquals("Đi theo lối ra 3 hướng về Hà Đông", vi.spokenSign(exit))
        assertEquals("Đi theo lối ra 3", vi.repeatShort(exit))
        assertEquals("Đi vào 2 làn bên phải để rẽ phải", vi.useLanesToDo(LaneSide.RIGHT, 2, "Rẽ phải"))
    }
}
