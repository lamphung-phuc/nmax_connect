package com.lampp.nmaxconnect.core.trips

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.lampp.nmaxconnect.core.location.GeoPoint
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe

@OptIn(ExperimentalCoroutinesApi::class)
class TripRepositoryTest {
    private val ride = Trip(startMs = 1_000, endMs = 600_000, gpsKm = 3.0)
    private val track = listOf(GeoPoint(10.80, 106.70), GeoPoint(10.81, 106.71), GeoPoint(10.82, 106.72))

    @Test
    fun recorderSaveKeepsPhotosAddedMeanwhile() = runTest {
        val repo = repository()
        repo.save(ride.copy(photos = listOf("a.jpg"))) // stored with a photo, as addPhotos leaves it
        repo.save(ride.copy(endMs = 700_000)) // the recorder's copy has no photos

        val saved = repo.trips.first().single()
        assertEquals(700_000, saved.endMs)
        assertEquals(listOf("a.jpg"), saved.photos)
    }

    @Test
    fun deletedRideStaysDeletedUntilRestored() = runTest {
        val repo = repository()
        repo.save(ride)
        repo.delete(ride.startMs)
        repo.save(ride.copy(endMs = 700_000), track) // still recording
        assertTrue(repo.trips.first().isEmpty())
        assertTrue(repo.track(ride.startMs).isEmpty())

        repo.restore(ride)
        assertEquals(listOf(ride), repo.trips.first())
    }

    @Test
    fun pathReturnsRawTrackWithoutWritingMatchedFile() = runTest {
        val dir = createTempDirectory().toFile()
        val repo = repository(dir)
        repo.save(ride, track)
        assertEquals(track, repo.track(ride.startMs))
        assertEquals(track, repo.path(ride))
        assertFalse(File(dir, "trip_tracks/${ride.startMs}.matched.json").exists())
    }

    @Test
    fun purgeDropsTracksOfDeletedRidesOnly() = runTest {
        val dir = createTempDirectory().toFile()
        val repo = repository(dir)
        val other = Trip(startMs = 2_000, endMs = 600_000, gpsKm = 3.0)
        repo.save(ride, track)
        repo.save(other, track)
        File(dir, "trip_tracks/${ride.startMs}.matched.json").writeText("[]") // legacy file
        repo.delete(ride.startMs)

        repo.purgeOrphanFiles()
        assertTrue(repo.track(ride.startMs).isEmpty())
        assertFalse(File(dir, "trip_tracks/${ride.startMs}.matched.json").exists())
        assertEquals(track, repo.track(other.startMs))
    }

    private fun TestScope.repository(dir: File = createTempDirectory().toFile()) =
        TripRepository(MemoryStore(), Json, filesContext(dir), StandardTestDispatcher(testScheduler))

    private class MemoryStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(data.value).also { data.value = it }
    }

    /** Only getFilesDir; built without its constructor, as android.jar's constructors only throw "Stub!". */
    private class FilesContext : ContextWrapper(null) {
        lateinit var dir: File

        override fun getFilesDir(): File = dir
    }

    private fun filesContext(dir: File): Context {
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as Unsafe
        return (unsafe.allocateInstance(FilesContext::class.java) as FilesContext).also { it.dir = dir }
    }
}
