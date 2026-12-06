package com.lampp.nmaxconnect.core.gmaps

import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GmapsNavTest {
    private val now = LocalTime.of(19, 5)

    @Test
    fun `head toward, as seen on the phone, is straight on the named road`() {
        val n = GmapsNotification(title = "Head toward Ng. 9 P. Đào Tấn", subText = "Arrive 19:19", progress = 0, progressMax = 3461)
        val s = n.toSnapshot(now, speedKmh = 12)
        assertEquals(5, s.turn)
        assertEquals("Ng. 9 P. Đào Tấn", s.nextStreet)
        assertEquals("Ng. 9 P. Đào Tấn", s.currentStreet)
        assertEquals("19:19", s.etaClock)
        assertEquals(14, s.etaMinutes)
        assertEquals(3461, s.remainingM)
        assertEquals(12, s.speedKmh)
    }

    @Test
    fun `a turn names the next road only and reads the chip distance`() {
        val s = GmapsNotification(title = "Turn left onto Nguyễn Trãi", critical = "200 m", progress = 1000, progressMax = 3000)
            .toSnapshot(now, null)
        assertEquals(1, s.turn)
        assertEquals("Nguyễn Trãi", s.nextStreet)
        assertEquals("", s.currentStreet)
        assertEquals(200, s.turnDistanceM)
        assertEquals(2000, s.remainingM)
    }

    @Test
    fun `distance in the title, instruction in the text`() {
        val s = GmapsNotification(title = "1.2 km", text = "Slight right toward Lê Lợi").toSnapshot(now, null)
        assertEquals(4, s.turn)
        assertEquals(1200, s.turnDistanceM)
        assertEquals("Lê Lợi", s.nextStreet)
    }

    @Test
    fun `turn wording, English and Vietnamese`() {
        assertEquals(2, turnCode("Turn right"))
        assertEquals(23, turnCode("Sharp left onto X"))
        assertEquals(20, turnCode("Make a U-turn"))
        assertEquals(6, turnCode("At the roundabout, take the 2nd exit"))
        assertEquals(16, turnCode("Arrive at destination"))
        assertEquals(1, turnCode("Rẽ trái vào Nguyễn Huệ"))
        assertEquals(3, turnCode("Chếch sang trái"))
        assertEquals(20, turnCode("Quay đầu"))
        assertEquals(5, turnCode("Continue onto Brightway"))
        assertEquals("Nguyễn Huệ", street("Rẽ trái vào Nguyễn Huệ"))
    }

    @Test
    fun `arrival clocks, 24 h and 12 h, past midnight`() {
        assertEquals(LocalTime.of(19, 19), clock("Arrive 7:19 PM"))
        assertEquals(LocalTime.of(0, 5), clock("Arrive 12:05 AM"))
        assertEquals(LocalTime.of(0, 10), clock("Đến lúc 00:10"))
        assertNull(clock("Arrive soon"))
        val late = GmapsNotification(title = "Head north", subText = "Arrive 00:10").toSnapshot(LocalTime.of(23, 50), null)
        assertEquals(20, late.etaMinutes)
        assertNull(late.remainingM)
    }
}
