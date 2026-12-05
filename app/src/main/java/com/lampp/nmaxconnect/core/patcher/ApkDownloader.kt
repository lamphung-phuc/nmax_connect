package com.lampp.nmaxconnect.core.patcher

import android.os.Build
import com.lampp.nmaxconnect.BuildConfig
import com.lampp.nmaxconnect.core.di.IoDispatcher
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Outcome of looking up and downloading a prebuilt APK from the manifest. */
sealed interface PrebuiltDownload {
    data class Ready(val apk: File, val version: String) : PrebuiltDownload

    data class Unavailable(val reason: String) : PrebuiltDownload
}

/** Downloads prebuilt APKs patched on the PC (scripts/publish-prebuilt.sh). */
@Singleton
class ApkDownloader @Inject constructor(
    @IoDispatcher private val io: CoroutineDispatcher,
    private val http: OkHttpClient,
) {
    /**
     * Fetches and parses the manifest (`beta.json` in debug builds, `latest.json` in release) from [baseUrl];
     * returns null when the JSON is invalid, and throws [IOException] on network or HTTP errors.
     */
    suspend fun manifest(baseUrl: String): PrebuiltManifest? =
        PrebuiltManifest.parse(call("${baseUrl.trimEnd('/')}/${BuildConfig.PREBUILT_MANIFEST}") { it.body.string() })

    /**
     * Downloads [url] to [file], reporting progress from 0 to 1, and checks [size] and [sha256] when given.
     * Deletes [file] and throws [IOException] on network, HTTP, or integrity errors.
     */
    suspend fun download(
        url: String,
        file: File,
        sha256: String? = null,
        size: Long? = null,
        onProgress: (Float) -> Unit = {},
    ): File {
        val downloaded = fetch(url, file, onProgress)
        if (size != null && downloaded.length() != size) {
            downloaded.delete()
            throw IOException("APK check failed: ${downloaded.length()} bytes (expected $size)")
        }
        if (sha256 != null) {
            val actual = withContext(io) { downloaded.sha256() }
            if (actual != sha256) {
                downloaded.delete()
                throw IOException("APK check failed: sha256 $actual")
            }
        }
        return downloaded
    }

    /**
     * Downloads [target]'s APK patched on the PC (scripts/publish-prebuilt.sh) from [baseUrl] into [dir], checked
     * against the manifest's size and SHA-256. Returns [PrebuiltDownload.Unavailable] when the manifest is invalid or
     * has no matching APK for this phone; throws [IOException] on network, HTTP, or integrity errors.
     */
    suspend fun downloadPrebuilt(
        target: PatchTarget,
        baseUrl: String,
        dir: File,
        onProgress: (Float) -> Unit,
    ): PrebuiltDownload {
        val manifest = manifest(baseUrl)
        val entry = manifest?.entryFor(target, Build.VERSION.SDK_INT)
        if (entry == null) {
            val reason = manifest?.mismatchReason(target, Build.VERSION.SDK_INT) ?: "Invalid prebuilt manifest"
            return PrebuiltDownload.Unavailable(reason)
        }
        val apk = download(entry.url, File(dir, "${target.name.lowercase()}.apk"), entry.sha256, entry.size, onProgress)
        return PrebuiltDownload.Ready(apk, entry.version)
    }

    private fun File.sha256(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun fetch(url: String, file: File, onProgress: (Float) -> Unit): File {
        val job = currentCoroutineContext().job
        return call(url) { response -> save(response, file, job, onProgress) }
    }

    private fun save(response: Response, file: File, job: Job, onProgress: (Float) -> Unit): File {
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        val total = response.body.contentLength()
        var done = 0L
        var percent = -1
        response.body.byteStream().use { input ->
            part.outputStream().use { output ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (!job.isActive) throw CancellationException("download cancelled")
                    output.write(buffer, 0, read)
                    done += read
                    val now = if (total > 0) (done * 100 / total).toInt() else 0
                    if (now != percent) onProgress(now / 100f).also { percent = now }
                }
            }
        }
        file.delete()
        if (!part.renameTo(file)) throw IOException("could not save $file")
        return file
    }

    private suspend fun <T : Any> call(url: String, read: (Response) -> T): T = withContext(io) {
        val request = Request.Builder().url(url).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
            read(response)
        }
    }

    private companion object {
        const val BUFFER = 64 * 1024
    }
}
