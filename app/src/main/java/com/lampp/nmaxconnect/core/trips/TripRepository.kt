package com.lampp.nmaxconnect.core.trips

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.lampp.nmaxconnect.core.di.IoDispatcher
import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.navigation.Fix
import com.lampp.nmaxconnect.core.navigation.haversine
import com.lampp.nmaxconnect.core.protocol.ccu.LocalRecord
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One ride: the CCU link from ignition on to off (a link back within the ride gap continues it).
 * Distance comes from the bike's ODO (100 m steps); GPS covers bikes whose CCU doesn't send it.
 */
@Serializable
data class Trip(
    /** Wall clock; also the trip's id. */
    val startMs: Long,
    val endMs: Long = startMs,
    val odoStartKm: Double? = null,
    val odoEndKm: Double? = null,
    val gpsKm: Double = 0.0,
    /** Time the bike reported a speed above 0. */
    val movingMs: Long = 0,
    val maxSpeedKmh: Int = 0,
    /** File names in [TripRepository]'s photo folder, in the order added. */
    val photos: List<String> = emptyList(),
) {
    val odoKm: Double? get() = odoEndKm?.let { end -> odoStartKm?.let { end - it } }?.takeIf { it > 0 }
    val distanceKm: Double get() = odoKm ?: gpsKm
    val durationMs: Long get() = endMs - startMs

    /** Over the moving time, like Y-Connect; over the whole trip when the bike sent no speed. */
    val avgSpeedKmh: Double?
        get() = (if (movingMs > 0) movingMs else durationMs).takeIf { it >= MIN_AVG_MS }?.let { distanceKm / (it / 3_600_000.0) }

    /** Ignition on in the garage isn't a ride. */
    val isRide: Boolean get() = distanceKm >= MIN_RIDE_KM

    /** One CCU push; [movedMs] = time since the previous push if the bike was moving then. */
    fun withBike(record: LocalRecord, nowMs: Long, movedMs: Long) = copy(
        endMs = nowMs,
        odoStartKm = odoStartKm ?: record.odometerKm,
        odoEndKm = record.odometerKm ?: odoEndKm,
        movingMs = movingMs + movedMs,
        maxSpeedKmh = maxOf(maxSpeedKmh, record.speedKmh ?: 0),
    )

    /** Adds the leg from [previous] (the last accepted fix) to [fix]. */
    fun withFix(previous: Fix?, fix: Fix) = copy(
        endMs = maxOf(endMs, fix.timeMs),
        gpsKm = gpsKm + (previous?.let { haversine(it.point, fix.point) / 1_000 } ?: 0.0),
    )

    companion object {
        const val MIN_RIDE_KM = 0.1
        const val MIN_AVG_MS = 60_000L

        /** A link back within this continues the ride (as the dash's service reminders count rides). */
        const val RIDE_GAP_MS = 10 * 60_000L
    }
}

/** What a ride's map preview reads and writes: its path, and the picture of it kept per theme. */
interface RideMapSource {
    suspend fun path(trip: Trip): List<GeoPoint>

    /** The picture kept by [saveMapImage]; null when there is none yet. */
    suspend fun mapImage(trip: Trip, dark: Boolean): ImageBitmap?

    /** Keeps [image] as the ride's map in that theme; false (nothing kept) while the ride may still go on. */
    suspend fun saveMapImage(trip: Trip, dark: Boolean, image: ImageBitmap): Boolean
}

/** In the track folder, so purgeOrphanFiles drops it with the ride. */
private fun File.mapImage(startMs: Long, dark: Boolean) = File(this, "$startMs.map-${if (dark) "night" else "day"}.jpg")

/** Past the ride gap: the ride can't go on. */
private fun Trip.finished() = System.currentTimeMillis() - endMs > Trip.RIDE_GAP_MS

@Singleton
class TripRepository @Inject constructor(
    private val store: DataStore<Preferences>,
    private val json: Json,
    @ApplicationContext private val context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) : RideMapSource {
    /** Newest first. */
    val trips: Flow<List<Trip>> = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { it.trips() }

    private val photoDir get() = File(context.filesDir, "trip_photos")

    /**
     * Per ride: `<startMs>.json`, the GPS track (`[[lng,lat],…]`), and
     * `<startMs>.map-day|night.jpg`, the picture of its map.
     */
    private val trackDir get() = File(context.filesDir, "trip_tracks")

    /** Deleted rides: the recorder may still hold one, and its next save mustn't bring it back. */
    private val deleted = ConcurrentHashMap.newKeySet<Long>()

    /** Keeps a new photo file from being purged before its name is saved. */
    private val photoLock = Mutex()

    suspend fun latest(): Trip? = trips.first().firstOrNull()

    /**
     * Inserts or replaces (same [Trip.startMs]), with its GPS [track] when given; trips that aren't rides yet are
     * skipped. Stored photos are kept.
     */
    suspend fun save(trip: Trip, track: List<GeoPoint>? = null) {
        if (!trip.isRide || trip.startMs in deleted) return
        edit { list ->
            val photos = list.firstOrNull { it.startMs == trip.startMs }?.photos ?: trip.photos
            (list.filter { it.startMs != trip.startMs } + trip.copy(photos = photos)).sortedByDescending(Trip::startMs).take(MAX_TRIPS)
        }
        if (track != null) withContext(io) { write(trackFile(trip.startMs), track) }
    }

    /** The GPS track saved with [save]; empty for rides from before tracks were kept. */
    suspend fun track(startMs: Long): List<GeoPoint> = withContext(io) { read(trackFile(startMs)).orEmpty() }

    /** The raw GPS track of a ride. */
    override suspend fun path(trip: Trip): List<GeoPoint> = track(trip.startMs)

    override suspend fun mapImage(trip: Trip, dark: Boolean): ImageBitmap? = withContext(io) {
        val file = trackDir.mapImage(trip.startMs, dark).takeIf { it.exists() } ?: return@withContext null
        runCatching { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }.getOrNull()
    }

    override suspend fun saveMapImage(trip: Trip, dark: Boolean, image: ImageBitmap): Boolean {
        if (!trip.finished()) return false
        return withContext(io) {
            val file = trackDir.mapImage(trip.startMs, dark).apply { parentFile?.mkdirs() }
            runCatching {
                val bitmap = image.asAndroidBitmap()
                    .let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            }.isSuccess
        }
    }

    /** Its photo and track files stay until [purgeOrphanFiles], so [restore] can undo it. */
    suspend fun delete(startMs: Long) {
        deleted += startMs
        edit { list -> list.filter { it.startMs != startMs } }
    }

    suspend fun restore(trip: Trip) {
        deleted -= trip.startMs
        save(trip)
    }

    /** Copies each picked image, upright and at most [MAX_PHOTO_PX] on its long side; unreadable ones are skipped. */
    suspend fun addPhotos(startMs: Long, uris: List<Uri>) = photoLock.withLock {
        val names = withContext(io) { uris.mapNotNull(::importPhoto) }
        edit { list -> list.map { if (it.startMs == startMs) it.copy(photos = it.photos + names) else it } }
    }

    suspend fun removePhoto(startMs: Long, name: String) {
        edit { list -> list.map { if (it.startMs == startMs) it.copy(photos = it.photos - name) else it } }
        withContext(io) { File(photoDir, name).delete() }
    }

    /** Deletes the photo and track files of rides that are gone (deleted rides past their undo). */
    suspend fun purgeOrphanFiles() = photoLock.withLock {
        val rides = trips.first()
        val photos = rides.flatMapTo(HashSet()) { it.photos }
        val starts = rides.mapTo(HashSet()) { it.startMs.toString() }
        withContext(io) {
            photoDir.listFiles()?.filter { it.name !in photos }?.forEach(File::delete)
            trackDir.listFiles()?.filter { it.name.substringBefore('.') !in starts }?.forEach(File::delete)
        }
    }

    /** Between half and all of [maxPx] on the long side; null if the file is gone. */
    suspend fun loadPhoto(name: String, maxPx: Int): ImageBitmap? = withContext(io) {
        val file = File(photoDir, name)
        runCatching { decode(maxPx) { file.inputStream() }?.asImageBitmap() }.getOrNull()
    }

    private fun importPhoto(uri: Uri): String? = runCatching {
        val resolver = context.contentResolver
        val bitmap = decode(MAX_PHOTO_PX) { resolver.openInputStream(uri) } ?: return null
        val orientation = resolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val upright = if (degrees == 0f) {
            bitmap
        } else {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
        }
        val name = "${UUID.randomUUID()}.jpg"
        photoDir.mkdirs()
        File(photoDir, name).outputStream().use { upright.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        name
    }.getOrNull()

    private fun decode(maxPx: Int, open: () -> InputStream?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxPx) sample *= 2
        return open()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }

    private fun trackFile(startMs: Long) = File(trackDir, "$startMs.json")

    private fun read(file: File): List<GeoPoint>? = file.takeIf { it.exists() }?.let { f ->
        runCatching { json.decodeFromString<List<List<Double>>>(f.readText()).map { GeoPoint(lat = it[1], lng = it[0]) } }.getOrNull()
    }

    private fun write(file: File, points: List<GeoPoint>) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(points.map { listOf(it.lng, it.lat) }))
    }

    private suspend fun edit(change: (List<Trip>) -> List<Trip>) {
        store.edit { p -> p[TRIPS] = json.encodeToString(change(p.trips())) }
    }

    private fun Preferences.trips(): List<Trip> =
        this[TRIPS]?.let { runCatching { json.decodeFromString<List<Trip>>(it) }.getOrNull() }.orEmpty()

    internal companion object {
        private val TRIPS = stringPreferencesKey("trips")

        // ~150 bytes each: a few years of daily rides in one preference.
        const val MAX_TRIPS = 1_000
        const val MAX_PHOTO_PX = 2_048
        const val JPEG_QUALITY = 85
    }
}
