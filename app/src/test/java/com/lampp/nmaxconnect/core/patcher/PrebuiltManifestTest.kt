package com.lampp.nmaxconnect.core.patcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PrebuiltManifestTest {
    private val sha = "a".repeat(64)

    private fun manifest(
        version: String = "1.8.6 https://www.apkmirror.com/apk/waze/example/",
        url: String = "https://dl.example/waze.apk",
        hash: String = sha,
        size: Long = 10,
        minSdk: Int = 32,
    ) = """{"apps":{"WAZE":{"version":"$version","url":"$url","sha256":"$hash","size":$size,"minSdk":$minSdk}},"extra":1}"""

    private fun waze(json: String, sdk: Int = 36) = PrebuiltManifest.parse(json)?.entryFor(PatchTarget.WAZE, sdk)

    @Test
    fun matchingEntryIsUsed() {
        assertEquals(
            PrebuiltApk("1.8.6 https://www.apkmirror.com/apk/waze/example/", "https://dl.example/waze.apk", sha, 10, 32),
            waze(manifest()),
        )
    }

    @Test
    fun encodedManifestReadsBack() {
        val parsed = PrebuiltManifest.parse(manifest())!!
        assertEquals(parsed, PrebuiltManifest.parse(parsed.encode()))
    }

    @Test
    fun anyVersionIsAccepted() {
        assertEquals("2.0.0 newer", waze(manifest(version = "2.0.0 newer"))?.version)
    }

    @Test
    fun olderAndroidIsIgnored() {
        assertNull(waze(manifest(), sdk = 31))
        assertEquals(32, waze(manifest(), sdk = 32)?.minSdk)
    }

    @Test
    fun missingAppIsNull() {
        assertNull(PrebuiltManifest.parse(manifest())?.entryFor(PatchTarget.GMAPS, 36))
    }

    @Test
    fun unsafeEntriesAreNull() {
        assertNull(waze(manifest(url = "http://dl.example/waze.apk")))
        assertNull(waze(manifest(hash = "xyz")))
        assertNull(waze(manifest(size = 0)))
    }

    @Test
    fun malformedJsonIsNull() {
        assertNull(PrebuiltManifest.parse("<html>"))
        assertNull(PrebuiltManifest.parse("""{"apps":{"WAZE":{"version":1}}}"""))
    }

    @Test
    fun mismatchReasonExplainsMissingOrIncompatibleEntry() {
        val valid = PrebuiltManifest.parse(manifest())!!
        assertNull(valid.mismatchReason(PatchTarget.WAZE, 36))
        assertNull(PrebuiltManifest.parse(manifest(version = "2.0.0 newer"))!!.mismatchReason(PatchTarget.WAZE, 36))
        assertEquals("No prebuilt build listed for GMAPS", valid.mismatchReason(PatchTarget.GMAPS, 36))
        assertEquals(
            "Requires Android API 32 (this phone is API 31)",
            valid.mismatchReason(PatchTarget.WAZE, 31),
        )
        assertEquals(
            "Invalid prebuilt entry for WAZE",
            PrebuiltManifest.parse(manifest(url = "http://dl.example/waze.apk"))!!.mismatchReason(PatchTarget.WAZE, 36),
        )
    }

    @Test
    fun prebuiltUnavailableReasonChecksBaseUrlAndArm64() {
        assertNull(PatchRepository.prebuiltUnavailableReason("https://dl.example", arrayOf("arm64-v8a", "armeabi-v7a")))
        assertEquals(
            "No prebuilt download URL configured",
            PatchRepository.prebuiltUnavailableReason("", arrayOf("arm64-v8a")),
        )
        assertEquals(
            "Only arm64-v8a devices are supported",
            PatchRepository.prebuiltUnavailableReason("https://dl.example", arrayOf("x86_64")),
        )
    }
}
