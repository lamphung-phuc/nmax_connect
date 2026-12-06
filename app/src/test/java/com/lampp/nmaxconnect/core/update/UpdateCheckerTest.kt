package com.lampp.nmaxconnect.core.update

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateCheckerTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val validHex = "0123456789abcdef".repeat(4)

    @Test
    fun parseSha256DigestExtractsLowercaseHex() {
        assertEquals(validHex, parseSha256Digest("sha256:$validHex"))
        assertEquals(validHex, parseSha256Digest("SHA256:${validHex.uppercase()}"))
    }

    @Test
    fun parseSha256DigestReturnsNullWhenMissingOrMalformed() {
        assertNull(parseSha256Digest(null))
        assertNull(parseSha256Digest(""))
        assertNull(parseSha256Digest(validHex))
        assertNull(parseSha256Digest("sha512:$validHex"))
        assertNull(parseSha256Digest("sha256:${validHex.dropLast(1)}"))
        assertNull(parseSha256Digest("sha256:${validHex}0"))
        assertNull(parseSha256Digest("sha256:${"g".repeat(64)}"))
    }

    @Test
    fun parseReleaseReadsApkDigestAndSize() {
        val body = """
            {
              "tag_name": "v1.8.0",
              "html_url": "https://github.com/lamphung-phuc/nmax_connect/releases/tag/v1.8.0",
              "body": "## English\n- Faster updates",
              "assets": [
                {
                  "name": "checksums.txt",
                  "browser_download_url": "https://example.com/checksums.txt",
                  "size": 128
                },
                {
                  "name": "nmaxconnect-1.8.0.apk",
                  "browser_download_url": "https://example.com/nmaxconnect-1.8.0.apk",
                  "size": 12345678,
                  "digest": "sha256:$validHex"
                }
              ]
            }
        """.trimIndent()

        val update = parseRelease(body, current = "1.7.0", json = json)
        assertNotNull(update)
        assertEquals("1.8.0", update!!.version)
        assertEquals("https://example.com/nmaxconnect-1.8.0.apk", update.url)
        assertEquals(validHex, update.sha256)
        assertEquals(12345678L, update.size)
        assertEquals("• Faster updates", update.notesIn("en"))
    }

    @Test
    fun parseReleaseWithoutDigestLeavesSha256Null() {
        val body = """
            {
              "tag_name": "v1.8.0",
              "html_url": "https://github.com/lamphung-phuc/nmax_connect/releases/tag/v1.8.0",
              "assets": [
                {
                  "name": "nmaxconnect-1.8.0.apk",
                  "browser_download_url": "https://example.com/nmaxconnect-1.8.0.apk",
                  "size": 9876543
                }
              ]
            }
        """.trimIndent()

        val update = parseRelease(body, current = "1.7.0", json = json)
        assertNotNull(update)
        assertNull(update!!.sha256)
        assertEquals(9876543L, update.size)
    }

    @Test
    fun parseReleaseFallsBackToPageWhenNoApkAsset() {
        val body = """
            {
              "tag_name": "v1.8.0",
              "html_url": "https://github.com/lamphung-phuc/nmax_connect/releases/tag/v1.8.0",
              "assets": []
            }
        """.trimIndent()

        val update = parseRelease(body, current = "1.7.0", json = json)
        assertNotNull(update)
        assertEquals("https://github.com/lamphung-phuc/nmax_connect/releases/tag/v1.8.0", update!!.url)
        assertNull(update.sha256)
        assertEquals(0L, update.size)
    }

    @Test
    fun parseReleaseReturnsNullWhenNotNewer() {
        val body = """
            {
              "tag_name": "v1.7.0",
              "html_url": "https://github.com/lamphung-phuc/nmax_connect/releases/tag/v1.7.0",
              "assets": []
            }
        """.trimIndent()

        assertNull(parseRelease(body, current = "1.7.0", json = json))
    }
}
