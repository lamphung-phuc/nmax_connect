package com.lampp.nmaxconnect.core.patcher

import org.junit.Assert.assertEquals
import org.junit.Test

class PatchStatusTest {
    @Test
    fun notInstalledRegardlessOfRecordedOrLatest() {
        assertEquals(InstallStatus.NOT_INSTALLED, PatchRepository.statusOf(installed = false, recorded = null, latest = null))
        assertEquals(InstallStatus.NOT_INSTALLED, PatchRepository.statusOf(installed = false, recorded = null, latest = "1.8.6 stock"))
        assertEquals(
            InstallStatus.NOT_INSTALLED,
            PatchRepository.statusOf(installed = false, recorded = "1.8.6 stock", latest = null),
        )
        assertEquals(
            InstallStatus.NOT_INSTALLED,
            PatchRepository.statusOf(installed = false, recorded = "1.8.6 stock", latest = "1.8.6 stock"),
        )
        assertEquals(
            InstallStatus.NOT_INSTALLED,
            PatchRepository.statusOf(installed = false, recorded = "1.8.6 stock", latest = "1.9.0 stock"),
        )
    }

    @Test
    fun installedMatchesLatestManifestEntry() {
        assertEquals(
            InstallStatus.INSTALLED,
            PatchRepository.statusOf(installed = true, recorded = "1.8.6 stock", latest = "1.8.6 stock"),
        )
    }

    @Test
    fun updateAvailableWhenManifestDiffersFromRecorded() {
        assertEquals(
            InstallStatus.UPDATE_AVAILABLE,
            PatchRepository.statusOf(installed = true, recorded = "1.8.6 stock", latest = "1.9.0 stock"),
        )
        assertEquals(
            InstallStatus.UPDATE_AVAILABLE,
            PatchRepository.statusOf(installed = true, recorded = null, latest = "1.8.6 stock"),
        )
        assertEquals(
            InstallStatus.UPDATE_AVAILABLE,
            PatchRepository.statusOf(installed = true, recorded = "", latest = "1.8.6 stock"),
        )
    }

    @Test
    fun withoutManifestUsesRecordedVersionPresence() {
        assertEquals(
            InstallStatus.INSTALLED,
            PatchRepository.statusOf(installed = true, recorded = "1.8.6 stock", latest = null),
        )
        assertEquals(
            InstallStatus.UPDATE_AVAILABLE,
            PatchRepository.statusOf(installed = true, recorded = null, latest = null),
        )
        assertEquals(
            InstallStatus.UPDATE_AVAILABLE,
            PatchRepository.statusOf(installed = true, recorded = "", latest = null),
        )
    }
}
