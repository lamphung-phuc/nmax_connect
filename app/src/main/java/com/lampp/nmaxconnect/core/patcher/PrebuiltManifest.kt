package com.lampp.nmaxconnect.core.patcher

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** One prebuilt app in `latest.json`: what version it was built as, where it is, the Android it needs. */
@Serializable
data class PrebuiltApk(val version: String, val url: String, val sha256: String, val size: Long, val minSdk: Int = 0)

/**
 * `latest.json` at the root of the prebuilt APK bucket (scripts/publish-prebuilt.sh writes it), keyed by
 * [PatchTarget] name.
 */
@Serializable
data class PrebuiltManifest(val apps: Map<String, PrebuiltApk> = emptyMap()) {
    /**
     * [target]'s APK, or null for an entry that cannot be checked or fetched safely, or that needs a newer Android
     * than [sdkInt] (the stock Waze bundle is Android 12L+).
     */
    fun entryFor(target: PatchTarget, sdkInt: Int): PrebuiltApk? = apps[target.name]?.takeIf {
        it.url.startsWith("https://") && SHA256.matches(it.sha256) && it.size > 0 && it.minSdk <= sdkInt
    }

    /** The JSON [parse] reads back. */
    fun encode(): String = json.encodeToString(serializer(), this)

    /** Why [entryFor] returned null, or null when a valid entry exists. */
    fun mismatchReason(target: PatchTarget, sdkInt: Int): String? {
        val entry = apps[target.name] ?: return "No prebuilt build listed for ${target.name}"
        return when {
            entry.minSdk > sdkInt -> "Requires Android API ${entry.minSdk} (this phone is API $sdkInt)"
            !entry.url.startsWith("https://") || !SHA256.matches(entry.sha256) || entry.size <= 0 ->
                "Invalid prebuilt entry for ${target.name}"
            else -> null
        }
    }

    companion object {
        private val SHA256 = Regex("[0-9a-f]{64}")
        private val json = Json { ignoreUnknownKeys = true }

        /** Null when [text] is not a manifest. */
        fun parse(text: String): PrebuiltManifest? = try {
            json.decodeFromString<PrebuiltManifest>(text)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
