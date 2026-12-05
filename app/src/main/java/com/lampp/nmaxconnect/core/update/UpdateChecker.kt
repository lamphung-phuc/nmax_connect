package com.lampp.nmaxconnect.core.update

import com.lampp.nmaxconnect.BuildConfig
import com.lampp.nmaxconnect.core.di.IoDispatcher
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A published release newer than the installed app. [url] is the APK, or the release page when it has none.
 * [notes] are plain text per language tag ("en", "vi"), from [notesByLanguage].
 * [sha256] is the APK asset's lowercase hex SHA-256 digest when GitHub includes it, and [size] its byte length.
 */
data class AppUpdate(
    val version: String,
    val notes: Map<String, String>,
    val url: String,
    val sha256: String? = null,
    val size: Long = 0L,
) {
    /** The notes in [language], else English, else whatever was published. */
    fun notesIn(language: String): String = notes[language] ?: notes["en"] ?: notes.values.firstOrNull().orEmpty()
}

@Serializable
private data class GitHubRelease(
    @SerialName("tag_name") val tag: String,
    val body: String? = null,
    @SerialName("html_url") val page: String,
    val assets: List<Asset> = emptyList(),
) {
    @Serializable
    data class Asset(
        val name: String,
        @SerialName("browser_download_url") val url: String,
        val size: Long = 0L,
        val digest: String? = null,
    )
}

/**
 * Latest GitHub release of this repo (public API, no key: 60 requests/hour per IP, which a carrier's shared IP can
 * use up), else the copy on the prebuilt R2 bucket (`nmaxconnect.json`, scripts/publish-prebuilt.sh --app).
 */
class UpdateChecker @Inject constructor(
    private val http: OkHttpClient,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    /** The newer release, or null when [current] is the latest (or nothing is published yet). Throws [IOException]. */
    suspend fun check(current: String): AppUpdate? = withContext(ioDispatcher) {
        try {
            fetch(LATEST_URL, current)
        } catch (e: IOException) {
            val base = BuildConfig.PREBUILT_BASE_URL.trimEnd('/').ifEmpty { throw e }
            fetch("$base/$MIRROR_FILE", current)
        }
    }

    private fun fetch(url: String, current: String): AppUpdate? {
        val request = Request.Builder().url(url).header("Accept", "application/vnd.github+json").build()
        return http.newCall(request).execute().use { response ->
            if (response.code == 404) return null // no release yet
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} from $url")
            val body = response.body?.string() ?: throw IOException("Empty body from $url")
            parseRelease(body, current, json)
        }
    }

    private companion object {
        const val LATEST_URL = "https://api.github.com/repos/lamphung-phuc/nmax_connect/releases/latest"
        const val MIRROR_FILE = "nmaxconnect.json" // a GitHub release JSON whose APK asset points at the bucket
    }
}

private val SHA256_HEX = Regex("[0-9a-f]{64}")

/** Parses a GitHub release asset `digest` (`"sha256:<64 hex>"`) into lowercase hex, or null when absent or invalid. */
fun parseSha256Digest(digest: String?): String? {
    val parts = digest?.split(':', limit = 2) ?: return null
    return parts.takeIf { it.size == 2 && it[0].equals("sha256", ignoreCase = true) }
        ?.get(1)
        ?.lowercase()
        ?.takeIf(SHA256_HEX::matches)
}

/** Decodes a GitHub release JSON body and returns an [AppUpdate] when newer than [current], else null. */
internal fun parseRelease(body: String, current: String, json: Json): AppUpdate? {
    val release = try {
        json.decodeFromString<GitHubRelease>(body)
    } catch (e: IllegalArgumentException) { // SerializationException extends it
        throw IOException("GitHub: unexpected response (${e.message})", e)
    }
    val version = release.tag.removePrefix("v")
    if (!isNewer(version, current)) return null
    val apk = release.assets.firstOrNull { it.name.endsWith(".apk") }
    return AppUpdate(
        version = version,
        notes = notesByLanguage(release.body.orEmpty()),
        url = apk?.url ?: release.page,
        sha256 = parseSha256Digest(apk?.digest),
        size = apk?.size ?: 0L,
    )
}

// Release notes start each language with one of these `## ` headings; apps before 1.6.14 just show both.
private val LANGUAGE_HEADINGS = mapOf("english" to "en", "tiếng việt" to "vi")
private val H2 = Regex("^##\\s+(.+?)\\s*$")

/**
 * Splits a release body at its `## English` / `## Tiếng Việt` headings into plain-text notes per language tag.
 * Text before the first one is shared by every language; a body without them counts as English.
 */
fun notesByLanguage(markdown: String): Map<String, String> {
    val shared = StringBuilder()
    val sections = linkedMapOf<String, StringBuilder>()
    var current = shared
    for (line in markdown.lines()) {
        val language = H2.find(line)?.groupValues?.get(1)?.lowercase()?.let(LANGUAGE_HEADINGS::get)
        if (language != null) current = sections.getOrPut(language) { StringBuilder() } else current.appendLine(line)
    }
    if (sections.isEmpty()) return mapOf("en" to plainNotes(markdown))
    return sections.mapValues { (_, body) -> plainNotes("$shared\n$body") }
}

/** GitHub release Markdown → readable plain text: drops heading/quote markers and bold/code marks, `- ` lists become `• `. */
fun plainNotes(markdown: String): String = markdown.lines().joinToString("\n") { line ->
    line.trimEnd()
        .replace(Regex("^#+\\s*"), "")
        .replace(Regex("^>\\s?"), "")
        .replace(Regex("^(\\s*)[-*]\\s+"), "$1• ")
        .replace("**", "").replace("__", "").replace("`", "")
}.replace(Regex("\n{3,}"), "\n\n").trim()

/** Dotted numeric compare ("1.10.0" > "1.9.2"); anything after '-' is ignored, missing parts count as 0. */
fun isNewer(latest: String, current: String): Boolean {
    fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
    val a = parts(latest)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}
