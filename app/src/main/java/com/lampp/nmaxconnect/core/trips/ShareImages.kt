package com.lampp.nmaxconnect.core.trips

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.lampp.nmaxconnect.core.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Where a ride's share card goes: another app (through a content URI) or the phone's gallery. */
@Singleton
class ShareImages @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    /** Writes [bitmap] as the one shared image and returns a content URI other apps can read. */
    suspend fun forSharing(bitmap: Bitmap): Uri = withContext(io) {
        val file = File(context.cacheDir, "shared/ride.jpg").apply { parentFile?.mkdirs() }
        file.outputStream().use { bitmap.readable().compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    /**
     * Adds [bitmap] to the phone's gallery under Pictures/NmaxConnect; false when it can't be written. Before Android 10
     * the caller must hold WRITE_EXTERNAL_STORAGE.
     */
    suspend fun saveToGallery(bitmap: Bitmap): Boolean = withContext(io) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "NmaxConnect_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/NmaxConnect")
                put(MediaStore.Images.Media.IS_PENDING, 1) // hidden from the gallery until written
            }
        }
        val uri = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull()
            ?: return@withContext false
        val written = runCatching {
            resolver.openOutputStream(uri)?.use { bitmap.readable().compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) } == true
        }.getOrDefault(false)
        if (!written) {
            resolver.delete(uri, null, null) // no empty entry left in the gallery
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        }
        written
    }

    // A captured Compose layer may be a hardware bitmap; copy it so compress can read its pixels.
    private fun Bitmap.readable(): Bitmap = if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) else this

    private companion object {
        const val JPEG_QUALITY = 85
    }
}
