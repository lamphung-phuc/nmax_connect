package com.lampp.nmaxconnect.core.map

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GmapsNavigatingTest {
    @Test
    fun `falls back to notification when data API is unavailable`() {
        assertFalse(gmapsNavigating(api = null, notified = false))
        assertTrue(gmapsNavigating(api = null, notified = true))
    }

    @Test
    fun `data API true wins even without notification access`() {
        assertTrue(gmapsNavigating(api = true, notified = false))
        assertTrue(gmapsNavigating(api = true, notified = true))
    }

    @Test
    fun `data API false wins over stale notification`() {
        assertFalse(gmapsNavigating(api = false, notified = true))
        assertFalse(gmapsNavigating(api = false, notified = false))
    }
}
