package com.lampp.nmaxconnect.core.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateDueTest {
    private val intervalMs = UpdateRepository.CHECK_INTERVAL_MS
    private val base = 1_700_000_000_000L

    @Test
    fun neverCheckedIsDue() {
        assertTrue(UpdateRepository.isCheckDue(nowMs = base, lastCheckMs = 0L))
        assertTrue(UpdateRepository.isCheckDue(nowMs = base, lastCheckMs = -1L))
    }

    @Test
    fun withinIntervalIsNotDue() {
        assertFalse(UpdateRepository.isCheckDue(nowMs = base, lastCheckMs = base))
        assertFalse(UpdateRepository.isCheckDue(nowMs = base + 60_000L, lastCheckMs = base))
        assertFalse(UpdateRepository.isCheckDue(nowMs = base + intervalMs - 1L, lastCheckMs = base))
    }

    @Test
    fun atOrAfterIntervalIsDue() {
        assertTrue(UpdateRepository.isCheckDue(nowMs = base + intervalMs, lastCheckMs = base))
        assertTrue(UpdateRepository.isCheckDue(nowMs = base + intervalMs + 1L, lastCheckMs = base))
        assertTrue(UpdateRepository.isCheckDue(nowMs = base + intervalMs * 3L, lastCheckMs = base))
    }

    @Test
    fun clockMovedBackIsDue() {
        assertTrue(UpdateRepository.isCheckDue(nowMs = base - 1L, lastCheckMs = base))
    }
}
