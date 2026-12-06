package com.lampp.nmaxconnect.core.map

import com.lampp.nmaxconnect.core.protocol.tft.TftMessages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DashBottomBarTest {
    private fun List<ByteArray>.hex() = map { b -> b.joinToString("") { "%02x".format(it) } }

    private fun hex(vararg packets: ByteArray) = packets.toList().hex()

    @Test
    fun `sends each part once while it stays the same`() {
        val bar = DashBottomBar()
        assertEquals(
            hex(TftMessages.navigationStatus(true), TftMessages.eta(9, 30), TftMessages.currentRoadName("Lê Lợi")),
            bar.update(true, 9 * 60 + 30, "Lê Lợi").hex(),
        )
        assertTrue(bar.update(true, 9 * 60 + 30, "Lê Lợi").isEmpty())
        assertEquals(hex(TftMessages.eta(9, 31)), bar.update(true, 9 * 60 + 31, "Lê Lợi").hex())
    }

    @Test
    fun `an unknown street keeps the last one`() {
        val bar = DashBottomBar()
        bar.update(true, null, "Lê Lợi")
        assertTrue(bar.update(true, null, null).isEmpty())
    }

    @Test
    fun `a new map stream resends the road the dash forgot`() {
        val bar = DashBottomBar()
        bar.update(true, 600, "Lê Lợi")
        bar.forget()
        assertEquals(
            hex(TftMessages.navigationStatus(true), TftMessages.eta(10, 0), TftMessages.currentRoadName("Lê Lợi")),
            bar.update(true, 600, "Lê Lợi").hex(),
        )
    }

    @Test
    fun `nav mode switching on resends the ETA`() {
        val bar = DashBottomBar()
        bar.update(false, 600, null)
        assertEquals(hex(TftMessages.navigationStatus(true), TftMessages.eta(10, 0)), bar.update(true, 600, null).hex())
        assertTrue(bar.navModeOn)
    }
}
